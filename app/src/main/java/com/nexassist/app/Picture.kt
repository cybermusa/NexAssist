package com.nexassist.app

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import kotlin.math.min
import kotlin.math.roundToInt

/** Decides how large the shared picture is: always the sharpest size both phones can handle. */
object Picture {
    /** Short side in pixels, best first. Anything after the first is only for phones whose video chip can't do better. */
    private val steps = listOf(1080, 900, 720, 540)
    const val MAX_BPS = 8_000_000
    const val START_BPS = 1_500_000 // more than this at the start clogs mobile links and delays everything

    fun size(w: Int, h: Int, fits: (Int, Int) -> Boolean): Pair<Int, Int> {
        val sizes = steps.map { side ->
            val scale = min(1f, side.toFloat() / min(w, h))
            // Hardware encoders need sizes in steps of 16.
            fun step(v: Int) = ((v * scale / 16).roundToInt() * 16).coerceAtLeast(16)
            step(w) to step(h)
        }
        return sizes.firstOrNull { fits(it.first, it.second) } ?: sizes.last()
    }

    /** Pictures per second while something moves. [heat] is Android's thermal status, [weak] a slow connection. */
    fun fps(heat: Int, weak: Boolean, limit: Int): Int {
        val best = when { heat >= 4 -> 8; heat == 3 -> 15; heat == 2 -> 30; else -> 60 }
        return minOf(best, limit, if (weak) 30 else 60)
    }

    /** Whether the connection is too slow for 60 pictures a second. The gap between the limits stops it flipping back and forth. */
    fun weak(before: Boolean, bps: Int): Boolean = if (bps <= 0) before else if (before) bps < 2_200_000 else bps < 1_700_000

    private val encoder by lazy { chip(true) }

    fun encodeFps(w: Int, h: Int): Int = rate(encoder, w, h)

    /** How many full HD pictures a second this phone can play back. */
    fun decodeFps(): Int = rate(chip(false), 1088, 2400)

    // Chips that can't answer for a size still manage 30.
    private fun rate(c: MediaCodecInfo.VideoCapabilities?, w: Int, h: Int): Int =
        runCatching { c!!.getSupportedFrameRatesFor(w, h).upper.toInt() }.getOrDefault(30).coerceIn(30, 60)

    fun canEncode(w: Int, h: Int): Boolean = encoder?.isSizeSupported(w, h) ?: (min(w, h) <= 720)

    /** The largest width and height this phone can play back in hardware. */
    fun decodeLimit(): Pair<Int, Int>? = chip(false)?.let { it.supportedWidths.upper to it.supportedHeights.upper }

    private fun chip(encode: Boolean): MediaCodecInfo.VideoCapabilities? = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { c ->
            c.isEncoder == encode && c.supportedTypes.any { it.equals("video/avc", true) } && when {
                Build.VERSION.SDK_INT >= 29 -> c.isHardwareAccelerated
                // WebRTC only trusts these makers' encoders on older versions.
                encode -> c.name.startsWith("OMX.qcom.") || c.name.startsWith("OMX.Exynos.")
                else -> !c.name.startsWith("OMX.google.")
            }
        }?.getCapabilitiesForType("video/avc")?.videoCapabilities
    }.getOrNull()
}
