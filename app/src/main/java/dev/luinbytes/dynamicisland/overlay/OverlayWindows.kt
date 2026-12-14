package dev.luinbytes.dynamicisland.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal const val TAG = "Island"

/**
 * One place windows can be added: the app itself (display over other apps) or the connected
 * accessibility service. Compared by identity, so a reconnected service is a different host.
 */
internal class WindowHost(val layer: IslandLayer, val context: Context, val windowManager: WindowManager) {
    val windowType: Int
        get() = if (layer == IslandLayer.ACCESSIBILITY) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
}

/**
 * Every WindowManager call goes through here. Another app, a revoked permission or a dead
 * accessibility service can make any of them throw (BadTokenException, IllegalArgumentException,
 * IllegalStateException, SecurityException, InvalidDisplayException), and none of that may take
 * the process down.
 */
internal object WindowOps {
    fun add(host: WindowHost, view: View, params: WindowManager.LayoutParams): Boolean =
        guarded("add", host) { host.windowManager.addView(view, params) }

    fun update(host: WindowHost, view: View, params: WindowManager.LayoutParams): Boolean =
        guarded("update", host) { host.windowManager.updateViewLayout(view, params) }

    fun remove(host: WindowHost, view: View): Boolean =
        guarded("remove", host) { host.windowManager.removeViewImmediate(view) }

    private inline fun guarded(what: String, host: WindowHost, block: () -> Unit): Boolean = try {
        block()
        true
    } catch (error: RuntimeException) {
        Log.w(TAG, "Window $what failed", error)
        // The system's own words about a window, such as a missing permission or a dead token.
        IslandLog.log("window", "$what FAILED on ${host.layer}: ${IslandLog.failure(error)}")
        false
    }

    /** Shared by both windows: sit anywhere on the display, including over the cutout and bars. */
    fun baseParams(host: WindowHost, rect: Rect, flags: Int): WindowManager.LayoutParams {
        val params = WindowManager.LayoutParams(
            rect.width(),
            rect.height(),
            host.windowType,
            flags or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        // Positions are display pixels measured from the physical left edge, in every locale.
        @SuppressLint("RtlHardcoded")
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.x = rect.left
        params.y = rect.top
        params.windowAnimations = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            // Without this the system pushes the window out from under the status bar.
            params.fitInsetsTypes = 0
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        disableMoveAnimation(params)
        return params
    }

    /**
     * The system slides a window to its new position by default, while the scene has already
     * redrawn for the new origin, which shows as a wobble. API 34 has a switch for it. Before
     * that the same switch is a private flag with a value that has not changed since API 26;
     * if a device refuses the reflection the only cost is the wobble.
     */
    private fun disableMoveAnimation(params: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            params.setCanPlayMoveAnimation(false)
            return
        }
        try {
            val field = WindowManager.LayoutParams::class.java.getField("privateFlags")
            field.setInt(params, field.getInt(params) or PRIVATE_FLAG_NO_MOVE_ANIMATION)
        } catch (_: ReflectiveOperationException) {
        } catch (_: RuntimeException) {
        }
    }

    private const val PRIVATE_FLAG_NO_MOVE_ANIMATION = 0x00000040
}

/** Grows by [marginPx], snaps outward to whole pixels and clips to the display. Never empty. */
internal fun RectPx.toWindowRect(marginPx: Float, display: DisplaySpec): Rect {
    val left = max(0, floor(left - marginPx).toInt())
    val top = max(0, floor(top - marginPx).toInt())
    val right = min(display.widthPx, ceil(right + marginPx).toInt())
    val bottom = min(display.heightPx, ceil(bottom + marginPx).toInt())
    return Rect(left, top, max(right, left + 1), max(bottom, top + 1))
}

/**
 * A 1 x 1 px, fully transparent, untouchable window at the display origin.
 *
 * It answers two questions the Island window cannot answer for itself:
 * - Is the status bar hidden (immersive video, games)? The Island window is removed while it is
 *   hidden, so something else has to notice the bars coming back. Any window receives the
 *   display's inset state: API 30+ reports it as `WindowInsets.isVisible(statusBars())`, older
 *   versions through the system UI visibility flags.
 * - Where is the cutout on API 28? There it is only reachable through a window's insets, and
 *   only a window at the display origin reports it in display coordinates.
 *
 * Alpha 0 plus FLAG_NOT_TOUCHABLE makes Android 12+ treat it as invisible for touch-occlusion
 * purposes, so it never interferes with the pixel under it.
 */
internal class ProbeWindow(val host: WindowHost, private val onChange: () -> Unit) {
    private val view = View(host.context)
    private var added = false
    private var insetsSeen = false
    private var seenVisible = false
    private var lastState = ""

    var statusBarHidden = false
        private set

    /** The view once it can answer inset queries, for `DisplayProbe`. */
    val attachedView: View?
        get() = view.takeIf { added && it.isAttachedToWindow }

    fun add(): Boolean {
        if (added) return true
        view.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val visible = insets.isVisible(WindowInsets.Type.statusBars())
                val barHeight = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
                // Asked only when this window says hidden, which is rare: it is a call to the system.
                val display = if (visible) null else displaySaysVisible()
                val verdict = ProbeRule.judge(visible, barHeight, seenVisible, display)
                seenVisible = verdict.seenVisible
                val state = "statusBarVisible=$visible barHeight=$barHeight seenVisible=$seenVisible " +
                    "displaySaysVisible=${display ?: "not asked"} verdict=${verdict.reason} layer=${host.layer}"
                if (state != lastState) {
                    lastState = state
                    IslandLog.log("probe", state)
                }
                report(verdict.hidden)
            } else {
                report(statusBarHidden)
            }
            v.onApplyWindowInsets(insets)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            view.setOnSystemUiVisibilityChangeListener { visibility ->
                report(visibility and View.SYSTEM_UI_FLAG_FULLSCREEN != 0)
            }
        }
        val params = WindowOps.baseParams(
            host,
            Rect(0, 0, 1, 1),
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        )
        params.alpha = 0f
        params.title = "Island probe"
        added = WindowOps.add(host, view, params)
        IslandLog.log("probe", "added=$added on ${host.layer}")
        return added
    }

    fun remove() {
        if (!added) return
        added = false
        IslandLog.log("probe", "removed from ${host.layer}")
        view.setOnApplyWindowInsetsListener(null)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            view.setOnSystemUiVisibilityChangeListener(null)
        }
        WindowOps.remove(host, view)
    }

    /**
     * The status bar's visibility as the display itself has it, asked through the window manager
     * and not through this window's own insets. Null where it cannot be asked: before API 31,
     * where the answer was put together differently, or when the call fails.
     */
    private fun displaySaysVisible(): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            host.windowManager.currentWindowMetrics.windowInsets.isVisible(WindowInsets.Type.statusBars())
        } catch (error: RuntimeException) {
            IslandLog.log("probe", "display could not be asked: ${IslandLog.failure(error)}")
            null
        }
    }

    private fun report(hidden: Boolean) {
        // The first inset pass also matters when nothing changed: it is when the API 28 cutout
        // becomes readable.
        val first = !insetsSeen
        insetsSeen = true
        if (hidden == statusBarHidden && !first) return
        IslandLog.log("probe", "status bar hidden=$hidden first=$first")
        statusBarHidden = hidden
        onChange()
    }
}

/**
 * Decides, from one inset pass of the probe window, whether the status bar is hidden. Kept apart
 * from the window so it can be checked without one.
 *
 * Calling a visible bar hidden takes the Island off the screen, perhaps for good, and is the
 * worse mistake by far: missing a fullscreen app only leaves the Island over a video. So the bar
 * counts as hidden only when everything agrees:
 * - This window says it is not visible.
 * - This window is told about the status bar at all (a bar height above zero). Some windows are
 *   not, and to them every bar reads as not visible.
 * - This window has watched the bar being visible, with a height, before. One that reads hidden
 *   from its first real pass was never shown the bar's state (seen on Android 17 through the
 *   accessibility layer). The pass a new window gets before the system has told it anything
 *   reads "visible" with no height, and does not count as having watched.
 * - The display, where it can be asked, does not say the bar is visible. A window whose own
 *   view of the bar went stale after one good pass is caught here.
 */
internal object ProbeRule {
    data class Verdict(val hidden: Boolean, val seenVisible: Boolean, val reason: String)

    /**
     * @param visible whether this pass says the status bar is visible
     * @param barHeight the bar's height in this pass whatever its visibility, zero when the
     * window is not told about the bar
     * @param seenVisible what the last verdict returned, false for the first pass
     * @param displaySaysVisible the display's own answer, or null when it was not or could not be asked
     */
    fun judge(visible: Boolean, barHeight: Int, seenVisible: Boolean, displaySaysVisible: Boolean?): Verdict {
        val told = barHeight > 0
        val seen = seenVisible || (visible && told)
        return when {
            visible -> Verdict(false, seen, if (told) "visible" else "visible, but this window is not told about the bar")
            !told -> Verdict(false, seen, "not hidden: this window is not told about the bar")
            !seen -> Verdict(false, seen, "not hidden: this window never saw the bar visible")
            displaySaysVisible == true -> Verdict(false, seen, "not hidden: the display says the bar is visible")
            else -> Verdict(true, seen, if (displaySaysVisible == null) "hidden, display not asked" else "hidden, display agrees")
        }
    }
}
