package com.nexassist.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executor
import java.util.concurrent.Executors

interface FileWire { fun send(bytes: ByteArray, binary: Boolean): Boolean }

/** A file on this phone. [size] is -1 when the app holding it doesn't say. */
class Outgoing(val name: String, val size: Long, val open: () -> InputStream)

/** Where received files go. */
interface Store { fun create(name: String): Slot }
interface Slot {
    val out: OutputStream
    fun keep(): Uri?
    fun drop()
}

enum class Stage { Asking, Moving, Done, Refused, Stopped, Failed }

data class Transfer(
    val id: Int, val mine: Boolean, val names: List<String>, val total: Long,
    val stage: Stage = Stage.Asking, val moved: Long = 0, val why: String? = null, val saved: List<Uri> = emptyList(),
) {
    val key get() = "$mine$id"
    val open get() = stage == Stage.Asking || stage == Stage.Moving
    val title get() = if (names.size == 1) names[0] else "${names.size} files"
    val hasApp get() = names.any { it.endsWith(".apk", true) || it.endsWith(".apks", true) || it.endsWith(".xapk", true) }
}

/**
 * How much may be on its way at once. A plain upload fills every buffer between the phones and makes
 * the screen and touches late. This watches how long each piece takes and eases off when a queue builds up.
 */
class Pace {
    var window = 4L * CHUNK
        private set
    private var early = true
    private var best = Long.MAX_VALUE
    private var older = Long.MAX_VALUE
    private var bucketAt = 0L
    private var easedAt = -1L

    fun onAck(now: Long, took: Long, bytes: Long) {
        // The route can change to a slower one, so forget old bests after a while.
        if (now - bucketAt > 10_000) { bucketAt = now; older = best; best = Long.MAX_VALUE }
        best = minOf(best, took)
        val base = minOf(best, older)
        if (took - base > QUEUE_MS) {
            early = false
            if (now - easedAt >= took) { easedAt = now; window = (window * 7 / 10).coerceAtLeast(CHUNK.toLong()) }
        } else window = (window + if (early) bytes else bytes * CHUNK / window + 1).coerceAtMost(MAX)
    }

    companion object {
        const val CHUNK = 16 * 1024
        const val QUEUE_MS = 60
        const val MAX = 1024L * 1024
    }
}

/**
 * Sends files between the two phones. The other person accepts first, and both can stop at any time.
 * Everything here runs on [io], one step after the other.
 */
class Mover(
    private val wire: FileWire,
    private val store: Store,
    private val io: Executor,
    private val clock: () -> Long,
    private val publish: (List<Transfer>) -> Unit,
) {
    private val list = ArrayList<Transfer>()
    private val sources = HashMap<Int, List<Outgoing>>()
    private var nextId = 1

    // Sending: one transfer at a time, in the order they were accepted.
    private val queue = ArrayDeque<Int>()
    private var sending: Send? = null
    private class Send(val id: Int, val files: List<Outgoing>) {
        var index = -1
        var input: InputStream? = null
        var sent = 0L
        var acked = 0L
        var finished = false
        val pace = Pace()
        val marks = ArrayDeque<Pair<Long, Long>>()
    }

    // Receiving
    private var receiving: Receive? = null
    private class Receive(val id: Int) {
        var slot: Slot? = null
        var got = 0L
        var kept = 0
        val saved = ArrayList<Uri>()
    }

    fun offer(files: List<Outgoing>) = go {
        if (files.isEmpty()) return@go
        val some = files.take(MAX_FILES)
        val id = nextId++
        val total = if (some.any { it.size < 0 }) -1 else some.sumOf { it.size }
        sources[id] = some
        put(Transfer(id, true, some.map { it.name }, total))
        val names = JSONArray().apply { some.forEach { put(it.name.take(200)) } }
        if (!say("offer", id) { put("names", names).put("total", total) }) fail(true, id, "The connection isn't ready yet. Try again.")
    }

    fun accept(id: Int) = go {
        val t = find(false, id)?.takeIf { it.stage == Stage.Asking } ?: return@go
        change(t) { copy(stage = Stage.Moving) }
        say("accept", id)
    }

    /** Stops a transfer, or refuses one that hasn't started. */
    fun stop(mine: Boolean, id: Int) = go {
        val t = find(mine, id)?.takeIf { it.open } ?: return@go
        say(if (mine) "cancel" else "refuse", id)
        change(t) { copy(stage = if (stage == Stage.Asking && !mine) Stage.Refused else Stage.Stopped) }
        drop(mine, id)
        pump()
    }

    fun clear() = go { list.removeAll { !it.open }; show() }

    /** The session is over. */
    fun close() = go {
        sending?.input?.let { runCatching { it.close() } }
        sending = null
        queue.clear()
        sources.clear()
        receiving?.slot?.let { runCatching { it.drop() } }
        receiving = null
        list.clear()
        show()
    }

    fun onMessage(bytes: ByteArray, binary: Boolean) = go {
        if (binary) return@go chunk(bytes)
        val m = runCatching { JSONObject(String(bytes)) }.getOrNull() ?: return@go
        val id = m.optInt("id")
        when (m.optString("k")) {
            // From the phone that sends
            "offer" -> offered(id, m)
            "file" -> startFile(id, m.optInt("i"))
            "eof" -> endFile(id)
            "cancel" -> theyStopped(false, id)
            // From the phone that receives
            "accept" -> find(true, id)?.takeIf { it.stage == Stage.Asking }?.let {
                change(it) { copy(stage = Stage.Moving) }
                queue.addLast(id)
                pump()
            }
            "refuse" -> theyStopped(true, id)
            "ack" -> acked(id, m.optLong("n"))
            "saved" -> find(true, id)?.takeIf { it.stage == Stage.Moving }?.let {
                change(it) { copy(stage = Stage.Done, moved = maxOf(moved, total)) }
                drop(true, id)
                pump()
            }
            "fail" -> { fail(true, id, "Their phone couldn't save the file. It may be out of space.", tell = false); pump() }
        }
    }

    private fun offered(id: Int, m: JSONObject) {
        val names = m.optJSONArray("names") ?: return
        if (find(false, id) != null || names.length() !in 1..MAX_FILES) return
        if (list.count { !it.mine && it.stage == Stage.Asking } >= 3) { say("refuse", id); return }
        put(Transfer(id, false, (0 until names.length()).map { cleanName(names.optString(it)) }, m.optLong("total", -1)))
    }

    private fun theyStopped(mine: Boolean, id: Int) {
        val t = find(mine, id)?.takeIf { it.open } ?: return
        change(t) { copy(stage = if (stage == Stage.Asking && mine) Stage.Refused else Stage.Stopped) }
        drop(mine, id)
        pump()
    }

    // Sending

    private fun pump() {
        while (true) {
            val s = sending ?: queue.removeFirstOrNull()?.let { id -> sources[id]?.let { Send(id, it) } }?.also { sending = it } ?: return
            if (s.finished || s.sent - s.acked >= s.pace.window) return
            try {
                val input = s.input ?: run {
                    s.index++
                    if (s.index >= s.files.size) { s.finished = true; return }
                    s.files[s.index].open().also { s.input = it; say("file", s.id) { put("i", s.index) } }
                }
                val b = ByteArray(Pace.CHUNK)
                var n = 0
                while (n < b.size) { val r = input.read(b, n, b.size - n); if (r < 0) break; n += r }
                if (n > 0) {
                    if (!wire.send(if (n == b.size) b else b.copyOf(n), true)) throw IOException("closed")
                    s.sent += n
                    s.marks.addLast(s.sent to clock())
                }
                if (n < b.size) {
                    input.close()
                    s.input = null
                    say("eof", s.id)
                }
            } catch (e: Exception) {
                fail(true, s.id, "This file can't be read any more. Choose it again.")
            }
        }
    }

    private fun acked(id: Int, n: Long) {
        val s = sending?.takeIf { it.id == id && n > it.acked && n <= it.sent } ?: return
        var at = -1L
        while (s.marks.isNotEmpty() && s.marks.first().first <= n) at = s.marks.removeFirst().second
        val now = clock()
        if (at >= 0) s.pace.onAck(now, now - at, n - s.acked)
        s.acked = n
        find(true, id)?.let { change(it) { copy(moved = n) } }
        pump()
    }

    // Receiving

    private fun startFile(id: Int, index: Int) {
        val t = find(false, id)?.takeIf { it.stage == Stage.Moving } ?: return
        val r = receiving?.takeIf { it.id == id } ?: Receive(id).also { receiving = it }
        val name = t.names.getOrNull(index)?.takeIf { index == r.kept && r.slot == null } ?: return
        try { r.slot = store.create(name) } catch (e: Exception) { noSpace(id) }
    }

    private fun chunk(b: ByteArray) {
        val r = receiving ?: return
        val slot = r.slot ?: return
        try { slot.out.write(b) } catch (e: Exception) { return noSpace(r.id) }
        r.got += b.size
        find(false, r.id)?.let { t ->
            if (t.total in 0 until r.got) return noSpace(r.id) // more than was agreed to
            change(t) { copy(moved = r.got) }
        }
        say("ack", r.id) { put("n", r.got) }
    }

    private fun endFile(id: Int) {
        val r = receiving?.takeIf { it.id == id } ?: return
        val slot = r.slot ?: return
        try {
            slot.out.close()
            slot.keep()?.let(r.saved::add)
        } catch (e: Exception) { return noSpace(id) }
        r.slot = null
        r.kept++
        val t = find(false, id) ?: return
        if (r.kept < t.names.size) return
        receiving = null
        change(t) { copy(stage = Stage.Done, moved = r.got, saved = r.saved.toList()) }
        say("saved", id)
    }

    private fun noSpace(id: Int) {
        say("fail", id)
        fail(false, id, "The file couldn't be saved. Check that this phone has free space.", tell = false)
    }

    private fun fail(mine: Boolean, id: Int, why: String, tell: Boolean = true) {
        val t = find(mine, id)?.takeIf { it.open } ?: return
        if (tell && mine) say("cancel", id)
        change(t) { copy(stage = Stage.Failed, why = why) }
        drop(mine, id)
    }

    private fun drop(mine: Boolean, id: Int) {
        if (mine) {
            sources.remove(id)
            queue.remove(id)
            if (sending?.id == id) { sending?.input?.let { runCatching { it.close() } }; sending = null }
        } else if (receiving?.id == id) {
            receiving?.slot?.let { runCatching { it.drop() } }
            receiving = null
        }
    }

    private fun say(k: String, id: Int, more: JSONObject.() -> Unit = {}) =
        wire.send(JSONObject().put("k", k).put("id", id).apply(more).toString().toByteArray(), false)

    private fun find(mine: Boolean, id: Int) = list.firstOrNull { it.mine == mine && it.id == id }
    private fun put(t: Transfer) { list.add(0, t); while (list.size > 30 && !list.last().open) list.removeAt(list.lastIndex); show() }
    private fun change(t: Transfer, f: Transfer.() -> Transfer) {
        val i = list.indexOfFirst { it.key == t.key }
        if (i >= 0) { list[i] = list[i].f(); show() }
    }
    private fun show() = publish(list.toList())
    private fun go(block: () -> Unit) = io.execute(block)

    companion object {
        const val MAX_FILES = 50
        /** Names come from another phone, so nothing in them may point to another folder. */
        fun cleanName(raw: String): String {
            val s = raw.substringAfterLast('/').substringAfterLast('\\')
                .filter { it >= ' ' && it != '\u007f' && it !in ":*?\"<>|" && it.category != CharCategory.FORMAT }.trim().trimStart('.')
            if (s.length <= 120) return s.ifEmpty { "file" }
            val ext = s.substringAfterLast('.', "").take(10)
            return if (ext.isEmpty()) s.take(120) else s.take(119 - ext.length) + "." + ext
        }
    }
}

/** File sending as the rest of the app sees it. */
object Share {
    val list = MutableStateFlow<List<Transfer>>(emptyList())
    /** The other phone's version can send and receive files. */
    val possible = MutableStateFlow(false)
    private val io = Executors.newSingleThreadExecutor { Thread(it, "files") }
    @Volatile private var mover: Mover? = null

    fun attach(c: Context, wire: FileWire) {
        detach()
        mover = Mover(wire, Downloads(c.applicationContext), io, android.os.SystemClock::elapsedRealtime) { list.value = it }
    }

    fun detach() {
        possible.value = false
        mover?.close()
        mover = null
        list.value = emptyList()
    }

    fun onMessage(bytes: ByteArray, binary: Boolean) { mover?.onMessage(bytes, binary) }
    fun accept(t: Transfer) { mover?.accept(t.id) }
    fun stop(t: Transfer) { mover?.stop(t.mine, t.id) }
    fun clear() { mover?.clear() }

    fun send(c: Context, uris: List<Uri>) {
        val app = c.applicationContext
        val m = mover ?: return
        io.execute { m.offer(uris.map { describe(app, it) }) }
    }

    private fun describe(c: Context, uri: Uri): Outgoing {
        var name = ""
        var size = -1L
        runCatching {
            c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getString(0).orEmpty()
                    if (!it.isNull(1)) size = it.getLong(1)
                }
            }
        }
        // The declared size can be wrong. Only trust one that matches the opened file.
        val real = runCatching { c.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
        if (real != size) size = -1
        return Outgoing(Mover.cleanName(name), size) { c.contentResolver.openInputStream(uri) ?: throw IOException("gone") }
    }

    /** Shows a received file in the app that handles it. */
    fun open(c: Context, uri: Uri): Boolean {
        val type = c.contentResolver.getType(uri) ?: "*/*"
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { c.startActivity(view) }.isSuccess
    }
}

/** Saves into Download/NexAssist, where every file app can find it. */
private class Downloads(private val c: Context) : Store {
    override fun create(name: String): Slot {
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        return if (Build.VERSION.SDK_INT >= 29) Shared(name, type) else Private(name)
    }

    @androidx.annotation.RequiresApi(29)
    private inner class Shared(name: String, type: String) : Slot {
        private val cr = c.contentResolver
        private val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, type)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/NexAssist")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }) ?: throw IOException("no slot")
        override val out: OutputStream = cr.openOutputStream(uri) ?: throw IOException("no stream")
        override fun keep(): Uri { cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null); return uri }
        override fun drop() { runCatching { out.close() }; cr.delete(uri, null, null) }
    }

    /** Android 8 and 9 would need access to all storage for the shared folder, so the app's own folder is used. */
    private inner class Private(name: String) : Slot {
        private val file = File(c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("no storage"), name).let { f ->
            var n = 1
            generateSequence(f) { File(f.parentFile, "${f.nameWithoutExtension} (${n++})" + if (f.extension.isEmpty()) "" else ".${f.extension}") }.first { !it.exists() }
        }
        override val out: OutputStream = file.outputStream()
        override fun keep(): Uri = FileProvider.getUriForFile(c, c.packageName + ".files", file)
        override fun drop() { runCatching { out.close() }; file.delete() }
    }
}

fun sizeText(bytes: Long): String = when {
    bytes < 0 -> ""
    bytes < 1000 -> "$bytes B"
    bytes < 1_000_000 -> "${bytes / 1000} KB"
    bytes < 1_000_000_000 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1e6)
    else -> String.format(java.util.Locale.US, "%.2f GB", bytes / 1e9)
}
