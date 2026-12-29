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
    const val START_BPS = 3_000_000 // sharp from the first second instead of slowly improving

    fun size(w: Int, h: Int, fits: (Int, Int) -> Boolean): Pair<Int, Int> {
        val sizes = steps.map { side ->
            val scale = min(1f, side.toFloat() / min(w, h))
            // Hardware encoders need sizes in steps of 16.
            fun step(v: Int) = ((v * scale / 16).roundToInt() * 16).coerceAtLeast(16)
            step(w) to step(h)
        }
        return sizes.firstOrNull { fits(it.first, it.second) } ?: sizes.last()
    }

    private val encoder by lazy { chip(true) }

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
