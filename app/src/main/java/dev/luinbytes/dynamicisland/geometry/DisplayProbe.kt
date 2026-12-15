package dev.luinbytes.dynamicisland.geometry

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.DisplayCutout
import android.view.RoundedCorner
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi

/** Reads the live display into a [DisplaySpec]. Works from API 26; newer APIs add precision. */
object DisplayProbe {

    /**
     * @param context any context; the default display is used.
     * @param attachedView optional attached view. On API 28 the cutout is only reachable through
     * a window's insets, so passing the overlay view there enables cutout wrapping.
     */
    fun read(context: Context, attachedView: View? = null): DisplaySpec {
        val windowManager = context.getSystemService(WindowManager::class.java)
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
        val density = context.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f

        var width: Int
        var height: Int
        var statusBar = statusBarFromResources(context)
        var cutout: DisplayCutout? = null
        var cornerRadius: Float? = null
        var indicator: RectPx? = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
            val metrics = windowManager.maximumWindowMetrics
            width = metrics.bounds.width()
            height = metrics.bounds.height()
            val insets = metrics.windowInsets
            val top = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
            if (top > 0) statusBar = top
            cutout = insets.displayCutout
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                cornerRadius = topCornerRadius(insets)
                indicator = privacyIndicator(insets, 0, 0) ?: attachedView?.let(::privacyIndicatorOf)
            }
        } else {
            val size = Point()
            @Suppress("DEPRECATION")
            display?.getRealSize(size)
            width = size.x
            height = size.y
        }
        if (width <= 0 || height <= 0) {
            val metrics = context.resources.displayMetrics
            width = metrics.widthPixels
            height = metrics.heightPixels
        }
        if (cutout == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            cutout = try {
                display?.cutout
            } catch (_: RuntimeException) {
                null
            }
        }
        if (cutout == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            cutout = attachedView?.rootWindowInsets?.displayCutout
        }

        val rects = if (cutout != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            cutout.boundingRects.filterNot(Rect::isEmpty).map { it.toRectPx() }
        } else {
            emptyList()
        }

        return DisplaySpec(
            widthPx = width,
            heightPx = height,
            density = density,
            rotation = display?.rotation ?: 0,
            statusBarHeightPx = statusBar,
            cutouts = rects,
            cutoutPathBounds = cutout?.let(::pathBounds),
            name = Build.MODEL.orEmpty(),
            cornerRadiusPx = cornerRadius,
            fontScale = context.resources.configuration.fontScale,
            privacyIndicator = indicator,
            sensorsInUse = sensorsInUse && indicator != null,
        )
    }

    /**
     * Whether a camera or the microphone is in use right now, as far as the layout should know.
     * Set by the phone's own signals (`DeviceSource`), which also ask for a new pass when it
     * changes. Only ever a yes or a no: never which app, which camera or what was recorded.
     */
    @Volatile
    var sensorsInUse: Boolean = false

    /**
     * Where Android says its camera and microphone indicator goes, moved by ([dx], [dy]) into
     * display coordinates. Null before Android has worked it out, and on a build that fails here.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun privacyIndicator(insets: WindowInsets, dx: Int, dy: Int): RectPx? = try {
        insets.privacyIndicatorBounds?.takeUnless(Rect::isEmpty)?.let {
            RectPx((it.left + dx).toFloat(), (it.top + dy).toFloat(), (it.right + dx).toFloat(), (it.bottom + dy).toFloat())
        }
    } catch (_: RuntimeException) {
        null
    }

    /** The same from a window's own insets, which are relative to that window. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun privacyIndicatorOf(view: View): RectPx? {
        val insets = view.rootWindowInsets ?: return null
        val at = IntArray(2)
        view.rootView.getLocationOnScreen(at)
        return privacyIndicator(insets, at[0], at[1])
    }

    /** The smaller of the two top corners, so a card is never rounder than either. Null for square. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun topCornerRadius(insets: WindowInsets): Float? {
        val radii = listOf(RoundedCorner.POSITION_TOP_LEFT, RoundedCorner.POSITION_TOP_RIGHT)
            .mapNotNull { insets.getRoundedCorner(it)?.radius }
            .filter { it > 0 }
        return radii.minOrNull()?.toFloat()
    }

    private fun pathBounds(cutout: DisplayCutout): RectPx? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            val path = cutout.cutoutPath ?: return null
            val bounds = RectF()
            @Suppress("DEPRECATION")
            path.computeBounds(bounds, true)
            if (bounds.isEmpty) null else RectPx(bounds.left, bounds.top, bounds.right, bounds.bottom)
        } catch (_: RuntimeException) {
            null
        }
    }

    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun statusBarFromResources(context: Context): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id != 0) context.resources.getDimensionPixelSize(id) else 0
    }

    private fun Rect.toRectPx() = RectPx(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}
