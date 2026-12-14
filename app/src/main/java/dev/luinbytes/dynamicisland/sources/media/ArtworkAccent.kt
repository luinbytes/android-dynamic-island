package dev.luinbytes.dynamicisland.sources.media

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Picks one vivid colour from a handful of artwork pixels. Pure arithmetic on ARGB ints, so it
 * runs on the JVM without a device.
 */
internal object ArtworkAccent {
    private const val BUCKETS = 12
    private const val MIN_SATURATION = 0.28f
    private const val MIN_VALUE = 0.22f

    /** The island body is black, so the accent has to stay bright enough to read on it. */
    private const val READABLE_VALUE = 0.92f
    private const val MAX_SATURATION = 0.85f
    private const val MIN_OUTPUT_SATURATION = 0.45f

    /** Returns an opaque ARGB accent, or null when the pixels are all grey, dark or transparent. */
    fun pick(pixels: IntArray): Int? {
        val weight = FloatArray(BUCKETS)
        val hueX = FloatArray(BUCKETS)
        val hueY = FloatArray(BUCKETS)
        val saturation = FloatArray(BUCKETS)
        var total = 0f

        for (pixel in pixels) {
            if (pixel ushr 24 < 128) continue
            val r = (pixel shr 16 and 0xFF) / 255f
            val g = (pixel shr 8 and 0xFF) / 255f
            val b = (pixel and 0xFF) / 255f
            val hi = max(r, max(g, b))
            val lo = min(r, min(g, b))
            val s = if (hi <= 0f) 0f else (hi - lo) / hi
            if (s < MIN_SATURATION || hi < MIN_VALUE) continue

            val hue = hueOf(r, g, b, hi, lo)
            val bucket = ((hue / 360f) * BUCKETS).toInt().coerceIn(0, BUCKETS - 1)
            // Saturated, bright pixels say more about the cover's character than muddy ones.
            val w = s * s * hi
            val radians = Math.toRadians(hue.toDouble())
            weight[bucket] += w
            hueX[bucket] += (Math.cos(radians) * w).toFloat()
            hueY[bucket] += (Math.sin(radians) * w).toFloat()
            saturation[bucket] += s * w
            total += w
        }

        // A few stray coloured pixels on a grey cover are noise, not a theme.
        if (total < pixels.size * 0.004f) return null
        val best = weight.indices.maxByOrNull { weight[it] } ?: return null
        if (weight[best] <= 0f) return null

        var hue = Math.toDegrees(Math.atan2(hueY[best].toDouble(), hueX[best].toDouble())).toFloat()
        if (hue < 0f) hue += 360f
        val s = (saturation[best] / weight[best]).coerceIn(MIN_OUTPUT_SATURATION, MAX_SATURATION)
        return hsvToArgb(hue, s, READABLE_VALUE)
    }

    private fun hueOf(r: Float, g: Float, b: Float, hi: Float, lo: Float): Float {
        val delta = hi - lo
        if (delta <= 0f) return 0f
        val raw = when (hi) {
            r -> ((g - b) / delta) % 6f
            g -> (b - r) / delta + 2f
            else -> (r - g) / delta + 4f
        } * 60f
        return if (raw < 0f) raw + 360f else raw
    }

    private fun hsvToArgb(hue: Float, saturation: Float, value: Float): Int {
        val c = value * saturation
        val x = c * (1f - abs((hue / 60f) % 2f - 1f))
        val m = value - c
        val (r, g, b) = when ((hue / 60f).toInt() % 6) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun channel(v: Float) = ((v + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }
}
