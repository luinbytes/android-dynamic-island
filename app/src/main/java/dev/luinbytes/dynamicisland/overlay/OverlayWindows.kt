package dev.luinbytes.dynamicisland.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi
import dev.luinbytes.dynamicisland.core.FullscreenMode
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.RectPx
import java.lang.ref.WeakReference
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

    /** Lets go of a view whose [add] failed. Android 13 and older may still hold it, newer ones refuse, which is no news. */
    fun discard(host: WindowHost, view: View) {
        try {
            host.windowManager.removeViewImmediate(view)
        } catch (_: RuntimeException) {
            // It was never added.
        }
    }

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

/**
 * The flags of the Island's window, as one rule with no window behind it, so that every
 * combination can be checked.
 *
 * The window takes the keyboard only while an answer is being typed, and never on a locked
 * phone: a window that takes keys over the lock screen could sit between the user and the PIN
 * field. That is decided here as well as by everything that calls this. At all other times the
 * window cannot take focus, so keys, Back and the keyboard belong to the app underneath.
 *
 * It never sets `FLAG_ALT_FOCUSABLE_IM`, which would keep the keyboard away from a window that
 * can take focus, and it always sets `FLAG_NOT_TOUCH_MODAL`, so a touch outside the Island
 * reaches the app underneath, and the keyboard, whether the window can take focus or not.
 */
internal object WindowFlags {
    /** What the window carries whatever is showing. */
    const val ALWAYS: Int = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    /**
     * @param touches whether anything showing answers a touch
     * @param secure whether the window is kept out of screenshots and recordings
     * @param typing whether a reply field is open in the window
     * @param locked whether the phone is locked
     * @param envelope whether the window limits its touches with a touchable region instead
     * of a flag, see [IslandWindow]
     */
    fun of(touches: Boolean, secure: Boolean, typing: Boolean, locked: Boolean, envelope: Boolean): Int {
        var flags = ALWAYS
        if (secure) flags = flags or WindowManager.LayoutParams.FLAG_SECURE
        if (!takesFocus(typing, locked)) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (!touches && !envelope) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return flags
    }

    /** Whether the window may take the keyboard: only for a reply field, and never on a locked phone. */
    fun takesFocus(typing: Boolean, locked: Boolean): Boolean = typing && !locked

    /** Whether a window with these [flags] can take the keyboard. */
    fun focusable(flags: Int): Boolean = flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0
}

/**
 * Decides whether the keyboard came up for a reply field, from what a window can know. Nothing
 * here has been seen on a phone, so it leans towards leaving a field open: only a window that
 * was never given the phone's attention, or one that has it and still has no text input
 * connection, is called a failure.
 */
internal object KeyboardWatch {
    enum class Verdict {
        /** Too early to say. */
        WAIT,

        /** The keyboard is there, or as good as: the field can be typed into. */
        READY,

        /** The window never became the one the phone sends keys to. */
        NO_FOCUS,

        /** The window has the phone's attention, but no keyboard was connected to its field. */
        NO_KEYBOARD,
    }

    /** A window that has not been given focus after this long is not going to get it. */
    const val FOCUS_MS = 1_000L

    /** A focused window whose field has no keyboard connected after this long is not going to get one. */
    const val KEYBOARD_MS = 2_000L

    /** How often the window looks again while the answer is [Verdict.WAIT]. */
    const val STEP_MS = 250L

    /**
     * @param elapsedMs since the window asked for focus
     * @param windowFocused whether the window is the one the phone sends keys to
     * @param imeVisible whether the keyboard is on screen, or null where that cannot be asked
     * @param accepting whether a text input connection to the field is open
     * @param typed whether anything was typed, which settles it whatever else is reported
     */
    fun verdict(elapsedMs: Long, windowFocused: Boolean, imeVisible: Boolean?, accepting: Boolean, typed: Boolean): Verdict = when {
        typed -> Verdict.READY
        windowFocused && (imeVisible == true || accepting) -> Verdict.READY
        !windowFocused -> if (elapsedMs >= FOCUS_MS) Verdict.NO_FOCUS else Verdict.WAIT
        else -> if (elapsedMs >= KEYBOARD_MS) Verdict.NO_KEYBOARD else Verdict.WAIT
    }

    /** After this many failures in a row on one layer, Reply opens the app there without trying. */
    const val STRIKES = 2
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
 *   hidden, so something else has to notice the bars coming back. See [ProbeRule] for how the
 *   answer is put together.
 * - Where is the cutout on API 28? There it is only reachable through a window's insets, and
 *   only a window at the display origin reports it in display coordinates.
 *
 * Two signals feed the fullscreen answer, and neither reads what is on the screen:
 * - The display's own insets, `WindowManager.currentWindowMetrics.windowInsets`, on API 31 and
 *   newer. They are the same for every window type, so they are the first word. They are asked
 *   for, never pushed, so something has to say when to ask.
 * - This window's insets. They arrive by themselves whenever they change, which makes them the
 *   trigger for asking the display, and the only signal before API 31. A window only hears about
 *   bars that sit above it, and the accessibility layer sits above the status bar, so a probe
 *   there can be blind. That is why the probe goes on the "display over other apps" layer
 *   whenever the app may use it ([ProbeRule.probeLayer]), whatever layer the Island is on.
 *
 * A probe that is blind anyway (accessibility layer only, no overlay permission) has nothing to
 * wake it, so while that lasts the display is asked on a slow timer ([ProbeRule.polls]).
 *
 * Alpha 0 plus FLAG_NOT_TOUCHABLE makes Android 12+ treat it as invisible for touch-occlusion
 * purposes, so it never interferes with the pixel under it.
 */
internal class ProbeWindow(
    val host: WindowHost,
    private val memory: ProbeMemory<WindowHost> = ProbeMemory(),
    private val onChange: () -> Unit,
) {
    private val view = View(host.context)
    private val handler = Handler(Looper.getMainLooper())
    private var added = false
    private var insetsSeen = false

    /** Carried over from the probe before this one on the same host: see [ProbeMemory]. */
    private var seenVisible = memory.seenVisibleOn(host)
    private var lastState = ""

    /** What this window's last inset pass said, or null before the first one. */
    private var window: ProbeRule.Bar? = null

    /** The display's last answer and the window reading it was asked for. */
    private var display: ProbeRule.Bar? = null
    private var askedFor: ProbeRule.Bar? = null
    private var asked = false
    private var polling = false
    private var displayFailure = ""
    private val poll = Runnable {
        polling = false
        recheck("timer")
    }

    var statusBarHidden = false
        private set

    /** The view once it can answer inset queries, for `DisplayProbe`. */
    val attachedView: View?
        get() = view.takeIf { added && it.isAttachedToWindow }

    fun add(): Boolean {
        if (added) return true
        view.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window = read(insets)
                evaluate("insets", askAgain = false)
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
        view.addOnLayoutChangeListener(layoutListener)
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
        handler.removeCallbacks(poll)
        polling = false
        view.removeOnLayoutChangeListener(layoutListener)
        view.setOnApplyWindowInsetsListener(null)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            view.setOnSystemUiVisibilityChangeListener(null)
        }
        WindowOps.remove(host, view)
    }

    /**
     * Something outside this window's insets says the bars may have changed: the display, the
     * configuration, this window's own layout, or the slow timer of a blind probe. The display
     * is asked again even when this window reads as it did. Nothing happens before the first
     * inset pass, or before API 30.
     */
    fun recheck(why: String) {
        if (!added || Build.VERSION.SDK_INT < Build.VERSION_CODES.R || window == null) return
        evaluate(why, askAgain = true)
    }

    private val layoutListener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) recheck("layout")
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun read(insets: WindowInsets): ProbeRule.Bar = ProbeRule.Bar(
        visible = insets.isVisible(WindowInsets.Type.statusBars()),
        height = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top,
    )

    private fun evaluate(why: String, askAgain: Boolean) {
        val window = window ?: return
        val canAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        // A call to the system, so it is made only when the answer can matter, and then once
        // for each reading of this window unless something else says the bars may have moved.
        val wanted = ProbeRule.asksDisplay(canAsk, window)
        if (!wanted) {
            display = null
            asked = false
            askedFor = null
        } else if (askAgain || !asked || askedFor != window) {
            display = displayBar()
            asked = true
            askedFor = window
        }
        val verdict = ProbeRule.judge(window.visible, window.height, seenVisible, display?.visible, display?.height ?: 0)
        val keepAsking = ProbeRule.polls(canAsk, window, seenVisible, display)
        seenVisible = verdict.seenVisible
        memory.remember(host, seenVisible)
        val state = "window statusBarVisible=${window.visible} barHeight=${window.height} seenVisible=$seenVisible " +
            "display=${display?.let { "statusBarVisible=${it.visible} barHeight=${it.height}" } ?: if (wanted) "no answer" else "not asked"} " +
            "hidden=${verdict.hidden} verdict=${verdict.reason} polling=$keepAsking api=${Build.VERSION.SDK_INT} layer=${host.layer}"
        if (state != lastState) {
            lastState = state
            IslandLog.log("probe", "$state on=$why")
        }
        if (keepAsking && !polling) {
            polling = true
            handler.postDelayed(poll, ProbeRule.POLL_MS)
        } else if (!keepAsking && polling) {
            polling = false
            handler.removeCallbacks(poll)
        }
        report(verdict.hidden)
    }

    /**
     * The status bar as the display itself has it, asked through the window manager and not
     * through this window's own insets. Null where it cannot be asked: before API 31, where the
     * answer was put together differently, or when the call fails.
     */
    private fun displayBar(): ProbeRule.Bar? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            read(host.windowManager.currentWindowMetrics.windowInsets).also { displayFailure = "" }
        } catch (error: RuntimeException) {
            // Said once for each different failure: a blind probe asks again every second.
            val failure = IslandLog.failure(error)
            if (failure != displayFailure) {
                displayFailure = failure
                IslandLog.log("probe", "display could not be asked: $failure")
            }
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
 * What outlives one probe window. The overlay removes the probe when the screen goes off and
 * adds a new one when it comes back on, and where the display cannot be asked (API 30) a new
 * window is not believed until it has watched the bar being visible. Screen on over a
 * fullscreen app would then leave the Island up until the bar had been shown once. So what the
 * last probe learned is kept here, for as long as the probe stays on the same host.
 *
 * It also remembers a host that refused the probe, so the overlay does not ask it again on
 * every pass. That is forgotten when the overlay permission changes or a host is rebuilt: both
 * are reasons for the same host, or its replacement, to answer differently.
 *
 * Hosts are compared by identity and held weakly: a host that went away, such as a dead
 * accessibility service, must not be kept alive from here.
 *
 * @param H the host type; a plain class in tests
 */
internal class ProbeMemory<H : Any> {
    private var seenOn: WeakReference<H>? = null
    private var seen = false
    private var refused: WeakReference<H>? = null
    private var permission: Boolean? = null

    /** Whether a probe on [host] has watched the status bar being visible. A different host starts from nothing. */
    fun seenVisibleOn(host: H): Boolean = seen && seenOn?.get() === host

    /** A probe on [host] gave a verdict; [seenVisible] is what it returned. */
    fun remember(host: H, seenVisible: Boolean) {
        if (seenOn?.get() !== host) seenOn = WeakReference(host)
        seen = seenVisible
    }

    /** The probe is going on [host], or on nothing: what was seen on another host no longer counts. */
    fun probeOn(host: H?) {
        if (seenOn?.get() !== host) {
            seenOn = null
            seen = false
        }
    }

    /** [host] would not take the probe. */
    fun refusedBy(host: H) {
        refused = WeakReference(host)
    }

    /** True while [host] is the one that refused the probe and nothing has changed since. */
    fun hasRefused(host: H): Boolean = refused?.get() === host

    /** Called every pass with the overlay permission as it is now. A change forgets the refusal. */
    fun permissionIs(granted: Boolean) {
        if (permission != null && permission != granted) refused = null
        permission = granted
    }

    /** A host was built anew or went away: the refusal is forgotten. */
    fun hostRebuilt() {
        refused = null
    }
}

/**
 * Decides whether the status bar is hidden, from what the probe window and the display say.
 * Kept apart from the window so it can be checked without one.
 *
 * Calling a visible bar hidden takes the Island off the screen, perhaps for good, and is the
 * worse mistake by far: missing a fullscreen app only leaves the Island over a video.
 *
 * Where the display can be asked (API 31 and newer) its answer comes first:
 * - The display says visible: not hidden, whatever this window says. A window whose own view of
 *   the bar went stale is caught here.
 * - The display says not visible: hidden, as long as somebody knows there is a status bar at
 *   all (a bar height above zero from the display or from this window) and this window does not
 *   itself see the bar, visible and with a height, in the same moment. This holds for a window
 *   that has never seen the bar, so a probe added while a fullscreen app is already up, and one
 *   on a layer that is never told about the bar, both work.
 *
 * Where the display cannot be asked, or gives no answer, this window decides alone, and then
 * only when everything agrees:
 * - It says the bar is not visible.
 * - It is told about the status bar at all (a bar height above zero). Some windows are not, and
 *   to them every bar reads as not visible.
 * - It, or the probe before it on the same host ([ProbeMemory]), has watched the bar being
 *   visible, with a height, before. One that reads hidden from its first real pass with nothing
 *   remembered was never shown the bar's state. The pass a new window gets before the
 *   system has told it anything reads "visible" with no height, and does not count.
 */
internal object ProbeRule {
    /** One reading of the status bar: whether it shows, and its height whether it shows or not. */
    data class Bar(val visible: Boolean, val height: Int)

    data class Verdict(val hidden: Boolean, val seenVisible: Boolean, val reason: String)

    /** How often a probe that nothing wakes asks the display. */
    const val POLL_MS = 1_000L

    /**
     * @param visible whether this window's pass says the status bar is visible
     * @param barHeight the bar's height in this pass whatever its visibility, zero when the
     * window is not told about the bar
     * @param seenVisible what the last verdict returned, false for the first pass
     * @param displaySaysVisible the display's own answer, or null when it was not or could not be asked
     * @param displayBarHeight the bar's height as the display has it, zero when unknown
     */
    fun judge(
        visible: Boolean,
        barHeight: Int,
        seenVisible: Boolean,
        displaySaysVisible: Boolean?,
        displayBarHeight: Int = 0,
    ): Verdict {
        val told = barHeight > 0
        val seen = seenVisible || (visible && told)
        return when (displaySaysVisible) {
            true -> Verdict(
                false,
                seen,
                if (visible) "visible, the display says so" else "not hidden: the display says the bar is visible",
            )
            false -> when {
                visible && told -> Verdict(false, seen, "not hidden: this window sees the bar, though the display says it is gone")
                !told && displayBarHeight <= 0 -> Verdict(false, seen, "not hidden: nobody is told about a status bar")
                !visible && told -> Verdict(true, seen, "hidden, the display and this window agree")
                else -> Verdict(true, seen, "hidden, the display says so and this window is not told about the bar")
            }
            null -> when {
                visible -> Verdict(false, seen, if (told) "visible" else "visible, but this window is not told about the bar")
                !told -> Verdict(false, seen, "not hidden: this window is not told about the bar")
                !seen -> Verdict(false, seen, "not hidden: this window never saw the bar visible")
                else -> Verdict(true, seen, "hidden, display not asked")
            }
        }
    }

    /**
     * Whether the display's answer can change the verdict for this reading of the [window]. A
     * window that sees the bar, visible and with a height, has settled it already.
     */
    fun asksDisplay(canAsk: Boolean, window: Bar): Boolean = canAsk && !(window.visible && window.height > 0)

    /**
     * Whether to keep asking the display on a timer, because nothing else will say when the
     * bars change. True while this window has never seen the bar (it may be blind, so its insets
     * may never change), and while it says hidden and the display says visible (one of them is
     * behind). False as soon as the window is a witness that reports changes by itself.
     *
     * @param seenVisible as it was before this reading
     * @param display the display's answer for this reading, null when not asked or no answer
     */
    fun polls(canAsk: Boolean, window: Bar, seenVisible: Boolean, display: Bar?): Boolean {
        if (!asksDisplay(canAsk, window)) return false
        if (!seenVisible) return true
        return display?.visible == true
    }

    /**
     * The layer the probe goes on. "Display over other apps" windows sit under the status bar
     * and are told about it; accessibility windows sit above it and may not be. So the overlay
     * layer is used whenever the app may, whatever layer the Island itself is on.
     */
    fun probeLayer(islandLayer: IslandLayer, canDrawOverlays: Boolean): IslandLayer =
        if (canDrawOverlays) IslandLayer.OVERLAY else islandLayer

    /**
     * What the "Fullscreen apps" setting asks for right now.
     *
     * @property blocked nothing may be drawn at all
     * @property floor the lowest priority that may show, for `IslandStateEngine.setFloor`. Zero lets everything show.
     */
    data class FullscreenPlan(val blocked: Boolean, val floor: Int)

    /**
     * Hide takes the Island away while the status bar is hidden. Important only keeps it, for
     * calls, a finished timer and directions: everything from [IslandPriority.NAVIGATION] up.
     * Show changes nothing. With the status bar showing no mode changes anything.
     */
    fun fullscreenPlan(mode: FullscreenMode, statusBarHidden: Boolean): FullscreenPlan = when {
        !statusBarHidden -> FullscreenPlan(blocked = false, floor = 0)
        mode == FullscreenMode.HIDE -> FullscreenPlan(blocked = true, floor = 0)
        mode == FullscreenMode.IMPORTANT -> FullscreenPlan(blocked = false, floor = IslandPriority.NAVIGATION)
        else -> FullscreenPlan(blocked = false, floor = 0)
    }

    /**
     * Whether the probe window is wanted at all. Only Show has no use for the status bar. API 28
     * has no other way to read the cutout than through a window at the display origin.
     */
    fun needsProbe(mode: FullscreenMode, sdk: Int): Boolean = mode != FullscreenMode.SHOW || sdk == Build.VERSION_CODES.P
}
