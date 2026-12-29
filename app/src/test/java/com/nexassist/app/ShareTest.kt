package com.nexassist.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.PriorityQueue
import java.util.concurrent.Executor
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareTest {
    /** Two phones on a simulated link with a limited upload speed and a delay each way. */
    private class Link(val bytesPerMs: Long, val delay: Long) {
        var now = 0L
        private var order = 0L
        private class Ev(val at: Long, val n: Long, val run: () -> Unit)
        private val events = PriorityQueue<Ev>(compareBy<Ev> { it.at }.thenBy { it.n })
        private var free = 0L
        var worstQueue = 0L
        var measure = false
        fun later(at: Long, run: () -> Unit) { events.add(Ev(at, order++, run)) }
        fun run(until: () -> Boolean = { false }) { while (events.isNotEmpty() && !until()) { val e = events.poll()!!; now = maxOf(now, e.at); e.run() } }
        fun up(size: Int, arrive: () -> Unit) {
            free = maxOf(free, now) + (size + bytesPerMs - 1) / bytesPerMs
            if (measure) worstQueue = maxOf(worstQueue, free - now)
            later(free + delay, arrive)
        }
    }

    private class Memory(var room: Int = Int.MAX_VALUE) : Store {
        val kept = LinkedHashMap<String, ByteArray>()
        var dropped = 0
        override fun create(name: String) = object : Slot {
            override val out = object : ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) { room -= len; if (room < 0) throw IOException("full"); super.write(b, off, len) }
                override fun write(b: ByteArray) = write(b, 0, b.size)
            }
            override fun keep(): android.net.Uri? { kept[name] = out.toByteArray(); return null }
            override fun drop() { dropped++ }
        }
    }

    private class Pair(val link: Link, room: Int = Int.MAX_VALUE) {
        val store = Memory(room)
        var mine = emptyList<Transfer>()
        var theirs = emptyList<Transfer>()
        private val direct = Executor { it.run() }
        lateinit var b: Mover
        val a: Mover = Mover(object : FileWire {
            override fun send(bytes: ByteArray, binary: Boolean): Boolean { link.up(bytes.size + 60) { b.onMessage(bytes, binary) }; return true }
        }, Memory(), direct, { link.now }) { mine = it }
        init {
            b = Mover(object : FileWire {
                override fun send(bytes: ByteArray, binary: Boolean): Boolean { link.later(link.now + link.delay) { a.onMessage(bytes, binary) }; return true }
            }, store, direct, { link.now }) { theirs = it }
        }
    }

    private fun file(name: String, size: Int, declared: Long = size.toLong()): kotlin.Pair<Outgoing, ByteArray> {
        val data = Random(size).nextBytes(size)
        return Outgoing(name, declared) { ByteArrayInputStream(data) } to data
    }

    @Test fun `several files arrive whole, after the other person accepts`() {
        val p = Pair(Link(2000, 30))
        val files = listOf(file("a.jpg", 300_001), file("empty.txt", 0), file("exact.bin", Pace.CHUNK * 2), file("unknown.pdf", 50_000, -1))
        p.a.offer(files.map { it.first })
        p.link.run()
        assertEquals(Stage.Asking, p.theirs.single().stage)
        assertTrue(p.store.kept.isEmpty())
        p.b.accept(p.theirs.single().id)
        p.link.run()
        assertEquals(Stage.Done, p.mine.single().stage)
        assertEquals(Stage.Done, p.theirs.single().stage)
        for ((f, data) in files) assertArrayEquals(data, p.store.kept[f.name])
    }

    @Test fun `declining sends nothing`() {
        val p = Pair(Link(2000, 30))
        p.a.offer(listOf(file("a.jpg", 100_000).first))
        p.link.run()
        p.b.stop(false, p.theirs.single().id)
        p.link.run()
        assertEquals(Stage.Refused, p.mine.single().stage)
        assertTrue(p.store.kept.isEmpty())
    }

    @Test fun `stopping halfway leaves no broken file, and the next one still works`() {
        for (byReceiver in listOf(true, false)) {
            val p = Pair(Link(500, 40))
            p.a.offer(listOf(file("big.mp4", 3_000_000).first))
            val (next, data) = file("next.jpg", 200_000)
            p.a.offer(listOf(next))
            p.link.run()
            p.theirs.forEach { p.b.accept(it.id) }
            p.link.run { (p.theirs.last().moved) > 500_000 }
            if (byReceiver) p.b.stop(false, p.theirs.last().id) else p.a.stop(true, p.mine.last().id)
            p.link.run()
            assertEquals(Stage.Stopped, p.mine.last().stage)
            assertEquals(Stage.Stopped, p.theirs.last().stage)
            assertEquals(1, p.store.dropped)
            assertFalse("big.mp4" in p.store.kept)
            assertArrayEquals(data, p.store.kept["next.jpg"])
        }
    }

    @Test fun `a full phone says so on both sides`() {
        val p = Pair(Link(2000, 30), room = 100_000)
        p.a.offer(listOf(file("a.jpg", 400_000).first))
        p.link.run()
        p.b.accept(1)
        p.link.run()
        assertEquals(Stage.Failed, p.mine.single().stage)
        assertEquals(Stage.Failed, p.theirs.single().stage)
        assertEquals(1, p.store.dropped)
    }

    @Test fun `more data than agreed is refused`() {
        val p = Pair(Link(2000, 30))
        p.a.offer(listOf(file("small.txt", 200_000, declared = 1000).first))
        p.link.run()
        p.b.accept(1)
        p.link.run()
        assertEquals(Stage.Failed, p.theirs.single().stage)
        assertTrue(p.store.kept.isEmpty())
    }

    @Test fun `sending uses the link well without making touches late`() {
        for ((speed, delay) in listOf(125L to 40L, 500L to 60L, 2500L to 20L)) { // 1, 4 and 20 Mbps
            val size = (speed * 20_000).toInt()
            val link = Link(speed, delay)
            val p = Pair(link)
            p.a.offer(listOf(file("a.bin", size).first))
            link.run()
            val start = link.now
            p.b.accept(1)
            link.run { p.theirs.single().moved > size / 4 }
            link.measure = true
            link.run()
            assertEquals(Stage.Done, p.mine.single().stage)
            val used = size * 100L / speed / (link.now - start)
            assertTrue("${speed * 8} kbps: only $used% used", used >= 60)
            assertTrue("${speed * 8} kbps: queue ${link.worstQueue} ms", link.worstQueue <= 330)
        }
    }

    @Test fun `names from the other phone can't leave the folder`() {
        assertEquals("evil.sh", Mover.cleanName("../../data/evil.sh"))
        assertEquals("evil.sh", Mover.cleanName("..\\evil.sh"))
        assertEquals("hidden", Mover.cleanName(".hidden"))
        assertEquals("file", Mover.cleanName("../.."))
        assertEquals("photogpj.apk", Mover.cleanName("photo\u202Egpj.apk")) // a trick that shows apk as jpg
        assertEquals("ছবি ১.jpg", Mover.cleanName("ছবি ১.jpg"))
        assertEquals(120, Mover.cleanName("a".repeat(400) + ".jpeg").length)
        assertTrue(Mover.cleanName("a".repeat(400) + ".jpeg").endsWith(".jpeg"))
    }

    @Test fun sizes() {
        assertEquals("", sizeText(-1))
        assertEquals("850 KB", sizeText(850_999))
        assertEquals("12.5 MB", sizeText(12_500_000))
    }
}
