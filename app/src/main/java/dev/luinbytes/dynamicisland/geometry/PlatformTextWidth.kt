package dev.luinbytes.dynamicisland.geometry

import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build

/**
 * Measures a line of text the way the scene will draw it: in the phone's own faces, Google Sans
 * on a Pixel and the system sans anywhere else, at the size in pixels it has on the display and
 * with the same hinting. Where there is nothing to measure with, as in a test that runs without
 * the platform, it answers with the estimate.
 */
internal object PlatformTextWidth {
    private val faces = arrayOfNulls<Typeface>(4)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val usable: Boolean by lazy {
        try {
            paint.textSize = 24f
            paint.measureText("m") > 0f
        } catch (_: Throwable) {
            false
        }
    }

    private fun face(medium: Boolean, display: Boolean): Typeface? {
        val index = (if (medium) 1 else 0) + (if (display) 2 else 0)
        faces[index]?.let { return it }
        // A family the device does not have comes back as the default face, as it does for the scene.
        val family = Typeface.create(if (display) "google-sans" else "google-sans-text", Typeface.NORMAL)
        val face = if (medium && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Typeface.create(family, 500, false) else family
        faces[index] = face
        return face
    }

    @Synchronized
    private fun measure(text: String, sizePx: Float, medium: Boolean, display: Boolean): Float {
        paint.typeface = face(medium, display)
        paint.textSize = sizePx
        paint.hinting = Paint.HINTING_ON
        paint.fontFeatureSettings = "tnum"
        return paint.measureText(text)
    }

    /** A measure for a display of this [density], in pixels per dp. */
    fun at(density: Float): TextWidth {
        if (density <= 0f || !usable) return TextWidth.Estimate
        return TextWidth { text, sizeSp, fontScale, medium, display ->
            measure(text, sizeSp * IslandSizing.fontScale(fontScale) * density, medium, display) / density
        }
    }
}
