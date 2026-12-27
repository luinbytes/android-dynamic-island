package dev.luinbytes.dynamicisland.overlay

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.IslandInteractor
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.GeometryTuning
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.IslandReach
import dev.luinbytes.dynamicisland.geometry.LayoutRequest
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.ui.scene.GestureRules
import dev.luinbytes.dynamicisland.ui.scene.IslandScene
import dev.luinbytes.dynamicisland.ui.scene.IslandSceneActions
import dev.luinbytes.dynamicisland.ui.scene.resolveStage
import dev.luinbytes.dynamicisland.ui.scene.slimHitSlop
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** Everything one render of the scene needs, captured in a single pass so it is consistent. */
internal data class IslandFrame(
    val snapshot: IslandSnapshot,
    val settings: IslandSettings,
    val display: DisplaySpec,
    val target: IslandLayout,
    val home: IslandLayout,
    val locked: Boolean,
    /** Where a drag can take the Island from [target]. */
    val reach: IslandReach = IslandReach.None,
    /** What the ends of the pill say where [target] carries the phone's status bar. */
    val status: BarFacts? = null,
)

internal enum class RenderResult {
    /** A window call failed; the window must be thrown away. */
    FAILED,

    /** The scene is at rest. */
    STEADY,

    /** The scene is animating towards a new target and will report when it settles. */
    MOVING,
}

/**
 * One Island window, from add to remove. Single use: a new instance is made for every add, so a
 * disposed composition or destroyed lifecycle is never revived.
 *
 * Transparent pixels inside a window still take touches, so the window has to hug the Island.
 * Two strategies, chosen once per window:
 *
 * - **Envelope** (accessibility layer, API 33+). The window covers everything the Island can
 *   occupy on this display and never moves; `setTouchableRegion` limits input to the body and
 *   bubbles. No window resize ever happens during an animation.
 * - **Tight** (everything else). The window grows to the union of where the Island is and where
 *   it is going, plus room for spring overshoot, and shrinks back to the target once the scene
 *   reports it has settled. The scene's origin is updated in the same pass as every move.
 *
 * The envelope is deliberately not used for the display-over-other-apps layer even on API 33+.
 * Android 12+ blocks touches from reaching any window that sits under an opaque, untrusted
 * overlay's frame, whatever that overlay's touchable region is, so an envelope there would turn
 * the top of the screen into a dead zone. Accessibility overlays are trusted and exempt.
 *
 * The resting pill and an Island that is on its way out answer no gesture, so while one of them
 * is all there is the window takes no touches at all: an empty region on the envelope, and
 * `FLAG_NOT_TOUCHABLE` on a tight window. On the accessibility layer the touch then reaches the
 * status bar underneath. On the display-over-other-apps layer Android 12+ still withholds it
 * from whatever is under the opaque pill, which is the same occlusion rule as above.
 *
 * ## Touch target
 *
 * A pill answers touches [GestureRules.HIT_SLOP_DP] past its edge. A tight window at rest is the
 * Island plus [REST_MARGIN_DP], the same distance, so around a pill the whole window is touch
 * target. A card and a bubble answer only inside their own shape, which leaves that margin, and
 * the gaps between bubbles, inside the window with nothing under them. The scene reports a touch
 * there as outside ([IslandSceneActions.onOutside]) and it closes an open card exactly as a touch
 * past the window does. It still cannot reach the app underneath; that is the price of a window
 * with room for the glow. The envelope's region is the pill grown by the same slop, or the card
 * with no margin at all. Either way a touch that starts further out never reaches this window,
 * and a drag from the status bar beside the Island still opens the notification shade.
 *
 * ## On its side
 *
 * With "Phone turned sideways" set to Slim the Island is an upright capsule around a punch hole on the
 * left or right edge ([IslandLayout.isVertical]). Nothing here assumes the top of the screen:
 * both strategies size the window from the layout's own rectangle, and every layout the
 * geometry hands out on such a display is that one capsule, so the envelope is the capsule
 * plus the margin for overshoot. The window may lie in the cutout area on every Android
 * version that reports cutouts (`WindowOps.baseParams`). The capsule answers a tap only. It
 * sits in the strip where the phone reads its own Back gesture, and whether a tap there
 * reaches this window on every phone has not been seen on one: the debug report shows the
 * window, its touch region and each gesture that arrives.
 *
 * ## Dragging
 *
 * The body follows the finger, up to a full card's height below a pill, so a window that hugs
 * the Island is too small for the gesture it has just received. Making every resting window big
 * enough in advance would put a card sized dead zone under every pill. Instead the room is made
 * when it is needed, and only then:
 *
 * 1. The finger lands. Android binds the whole touch to this window; from here it is delivered
 *    here wherever the finger goes and however the window changes.
 * 2. In that same dispatch the scene calls [reach] with everything the drag can cover: the card
 *    a pull opens, the pill a push closes to, the sideways travel of a pop up, plus the rubber
 *    band. A tight window grows to cover it at once. The finger has not moved yet, and the body
 *    only starts to follow after [GestureRules.SLOP_DP] of travel, several frames later, so the
 *    window is in place before anything is drawn outside the old one.
 * 3. While the finger is down the window stays that size: [render] only ever grows it and
 *    [settle] is refused.
 * 4. The finger lifts, [reach] is called with null, and the usual transition takes over: the
 *    scene springs to its target and the window shrinks to it on settle.
 *
 * The cost is that the grown window covers apps for as long as the finger is down, which is
 * exactly when no other touch is wanted. A grown window has moved, and a moved window changes
 * what "x" means for every later event of the same touch, a frame before or after the scene
 * learns its new origin. [Root] therefore hands the scene the true window position of each
 * event as it is dispatched, and the scene measures the drag on the display.
 *
 * The envelope never resizes for a drag: it already covers every layout, and it grows once in
 * the rare case a reach exceeds it. Its touchable region is what follows the body. For the
 * length of the drag the region is the reach, the union of everywhere the body can be, so a
 * second finger on the dragged body lands on the Island and not on the app under it; when the
 * finger lifts the region returns to the target. Setting it once per drag rather than once per
 * frame is deliberate: each change is a call to the system server, and the first finger is
 * already bound to the window whatever the region says.
 *
 * The same goes for a transition. From a new target until [settle] the region is the body the
 * Island is leaving together with the one it is going to, so a card that is still closing does
 * not let touches through to the app under it. One extra call per transition.
 *
 * ## Typing
 *
 * The window cannot take focus, so keys, Back and the keyboard belong to the app underneath.
 * The one exception is an open reply field ([IslandSnapshot.composing]): for as long as it is
 * open, and never on a locked phone, `FLAG_NOT_FOCUSABLE` is cleared ([WindowFlags]). The scene
 * then asks for the keyboard itself, once the window reports focus. While it is open:
 *
 * - Back closes the field: through an `OnBackInvokedCallback` from Android 13 on, where a
 *   window is no longer sent the key, and through the key before that.
 * - [KeyboardWatch] decides whether the keyboard really came. If it did not, the host is told
 *   ([onKeyboard]), which closes the field and opens the app instead.
 * - Where the phone says whether the keyboard is on screen (Android 11 on), putting it away
 *   with nothing typed closes the field.
 *
 * The moment the field closes the flag is set again in the same pass, the keyboard is sent
 * away, and focus is back with the app underneath. A window that is removed gives it back by
 * going. Nothing about this has been seen on a phone yet; every step writes a line to the
 * debug report.
 */
internal class IslandWindow(
    val host: WindowHost,
    private val onSceneSettled: (IslandLayout) -> Unit,
    private val onConfigurationChanged: () -> Unit,
    /** The scene's finger landed on, or lifted from, the body of this window. Answered with [reach]. */
    private val onReach: (IslandWindow, RectPx?) -> Unit,
    /** Whether the keyboard came up for the reply field of this window: once per field, see [KeyboardWatch]. */
    private val onKeyboard: (IslandWindow, KeyboardWatch.Verdict) -> Unit = { _, _ -> },
) {
    private val owner = WindowOwner()
    private val root = Root(host.context)
    private val composeView = ComposeView(host.context)
    private var scene by mutableStateOf<Scene?>(null)

    private var envelope =
        host.layer == IslandLayer.ACCESSIBILITY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private var params: WindowManager.LayoutParams? = null
    private var rect = Rect()
    private var touchRegion: Region? = null
    private var touchable = true
    private var removed = false

    /** True while the window may take the keyboard for an open reply field. See "Typing". */
    private var typing = false

    /** When [typing] began, on the uptime clock. */
    private var typingSince = 0L

    /** Whether the phone sends its keys to this window right now. */
    private var windowFocused = false

    /** Whether the keyboard is on screen: null until the phone has said so one way or the other. */
    private var imeVisible: Boolean? = null

    /** True once the keyboard was seen on screen for the reply field that is open. */
    private var imeWasVisible = false

    /** What [KeyboardWatch] said about the reply field that is open, once it has said it. */
    private var keyboardVerdict: KeyboardWatch.Verdict? = null

    /** The Back callback registered for the open reply field, on Android 13 and later. */
    private var backCallback: Any? = null

    private val keyboardCheck = Runnable { checkKeyboard() }

    /** The target the body is still on its way from, until [settle]. Part of the envelope's touchable region. */
    private var leaving: IslandLayout? = null

    /** Everything the finger that is down can drag the body over, in display pixels. See [reach]. */
    private var reachBounds: RectPx? = null

    /** The display position of this window for the touch event being dispatched right now. */
    private var liveOrigin = Offset.Zero

    /** True while a finger is down on the body. The window keeps its size until it lifts. */
    val reaching: Boolean get() = reachBounds != null

    /**
     * The earliest `SystemClock.uptimeMillis` at which [settle] may shrink the window. The scene
     * reports the body at rest, but a bubble that just lost its place is still shrinking away
     * outside the new target, and a tight window cut down to the target would clip it.
     */
    var settleNotBefore = 0L
        private set

    var frame: IslandFrame? = null
        private set

    /** False from the moment a new target is rendered until [settle]. */
    var settled = true
        private set

    private data class Scene(val frame: IslandFrame, val origin: Offset)

    init {
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeViewModelStoreOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)
        // What is typed into the reply field is an answer to someone, not a form to fill in.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            composeView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        root.addView(
            composeView,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        // The surface control that takes the touchable region only exists once attached.
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = applyTouchRegion()
            override fun onViewDetachedFromWindow(v: View) = Unit
        })
        composeView.setContent {
            val current = scene ?: return@setContent
            IslandScene(
                snapshot = current.frame.snapshot,
                target = current.frame.target,
                home = current.frame.home,
                settings = current.frame.settings,
                origin = current.origin,
                locked = current.frame.locked,
                actions = sceneActions,
                modifier = Modifier.fillMaxSize(),
                reach = current.frame.reach,
                touchOrigin = { liveOrigin },
                onSettled = onSceneSettled,
                status = current.frame.status,
            )
        }
    }

    /** Adds the window on first use, then moves it and the scene to [next] in one pass. */
    fun render(next: IslandFrame): RenderResult {
        if (removed) return RenderResult.FAILED
        val previous = frame
        // A camera or the microphone coming into use changes where a value in a card may end,
        // which arrives as a new target. It is not a new display: nothing starts over for it.
        val displayChanged = previous != null &&
            previous.display.copy(sensorsInUse = next.display.sensorsInUse) != next.display
        val targetChanged = previous == null || displayChanged || previous.target != next.target
        val secure = next.settings.hideFromCapture
        // Only something with a stage answers gestures, and the Island at rest while it still
        // answers: the resting pill that stands in for what the user hid, or the camera with a
        // glance to pull open. See the scene, which attaches none otherwise.
        val stage = resolveStage(next.snapshot, next.target, next.locked)
        val touches = stage != null || IslandLayouts.restsAnswering(next.snapshot, next.target, next.reach)
        // Only for a reply field that is really drawn, and never on a locked phone.
        val types = WindowFlags.takesFocus(typing = stage?.composing == true, locked = next.locked)

        val nextRect = when {
            envelope -> envelopeRect(next)
            // Entrances grow out of the home rectangle. After a rotation the old window rectangle
            // means nothing, so start over the same way.
            previous == null || displayChanged -> spanRect(next)
            targetChanged -> Rect(rect).apply { union(next.target.bounds.toWindowRect(overshootPx(next), next.display)) }
            else -> rect
        }.let { planned ->
            // A rotation or a new envelope starts the rectangle over; the finger's room stays in it.
            val held = reachBounds ?: return@let planned
            Rect(planned).apply { union(held.toWindowRect(overshootPx(next), next.display)) }
        }

        val current = params
        val ok = when {
            current == null -> {
                val created = buildParams(nextRect, secure).apply { place(nextRect, secure, touches, types, next.locked) }
                params = created
                WindowOps.add(host, root, created).also {
                    if (it) owner.resume()
                    IslandLog.log(
                        "window",
                        "add ok=$it on ${host.layer} strategy=${strategy()} rect=${nextRect.toShortString()} " +
                            "touches=$touches secure=$secure target=${next.target.mode}",
                    )
                }
            }
            nextRect != rect || secure != current.isSecure || (!envelope && touches != current.takesTouches) ||
                types != current.takesFocus -> {
                // The keyboard goes before the window stops being the one it belongs to.
                if (!types && typing) hideKeyboard()
                current.place(nextRect, secure, touches, types, next.locked)
                WindowOps.update(host, root, current).also {
                    IslandLog.log(
                        "window",
                        "update ok=$it ${if (nextRect != rect) "resize ${rect.toShortString()} to ${nextRect.toShortString()}" else "same rect"} " +
                            "touches=$touches secure=$secure takesKeys=$types target=${next.target.mode} displayChanged=$displayChanged",
                    )
                }
            }
            else -> true
        }
        if (!ok) {
            // The window is about to be thrown away, and with it whatever focus it held.
            setTyping(false)
            return RenderResult.FAILED
        }
        setTyping(types)

        val moved = nextRect != rect
        val touchesChanged = touches != touchable
        val wasTouchable = touchable
        touchable = touches
        rect = nextRect
        frame = next
        scene = Scene(next, Offset(rect.left.toFloat(), rect.top.toFloat()))
        if (targetChanged) {
            settled = false
            // A body that took no touches where it was has nothing to keep covered on its way out.
            leaving = previous?.target?.takeIf { !displayChanged && wasTouchable && it.visible }
            if (previous != null && !displayChanged && next.target.detached < previous.target.detached) {
                settleNotBefore = SystemClock.uptimeMillis() + BUBBLE_EXIT_MS
            }
        }
        // The region is in window coordinates, so a moved envelope needs it again too.
        if (envelope && (targetChanged || moved || touchesChanged)) setTouchRegion(next)
        return if (settled) RenderResult.STEADY else RenderResult.MOVING
    }

    /**
     * A finger landed on the body and may drag it anywhere inside [bounds] (display pixels), or
     * it has lifted (null). Makes the room now, in the middle of the touch; see "Dragging" in the
     * class description. Returns false when the window call failed and the window must go.
     */
    fun reach(bounds: RectPx?): Boolean {
        val current = frame
        val layoutParams = params
        // A window on its way out still hears its last finger lift; there is nothing left to give back.
        if (removed) return bounds == null
        if (current == null || layoutParams == null) return true
        reachBounds = bounds
        // Lifted: the window is larger than its target again and shrinks on the next settle.
        settled = false
        if (bounds == null) {
            IslandLog.log("window", "drag room given back, rect=${rect.toShortString()} shrinks on settle")
            if (envelope) setTouchRegion(current)
            return true
        }
        val grown = Rect(rect).apply { union(bounds.toWindowRect(overshootPx(current), current.display)) }
        IslandLog.log(
            "window",
            "drag room asked: ${if (grown != rect) "resize ${rect.toShortString()} to ${grown.toShortString()}" else "already covered by ${rect.toShortString()}"}",
        )
        if (grown != rect) {
            layoutParams.place(grown, layoutParams.isSecure, touchable, layoutParams.takesFocus, current.locked)
            if (!WindowOps.update(host, root, layoutParams)) return false
            rect = grown
            scene = Scene(current, Offset(rect.left.toFloat(), rect.top.toFloat()))
        }
        if (envelope) setTouchRegion(current)
        return true
    }

    /** The scene has stopped at the target: stop covering anything it no longer occupies. */
    fun settle(): Boolean {
        val current = frame ?: return true
        val layoutParams = params ?: return true
        if (removed) return false
        // Never under a finger. Lifting it starts a settle of its own.
        if (reaching) return true
        settled = true
        leaving = null
        if (envelope) {
            setTouchRegion(current)
            return true
        }
        val resting = current.target.bounds.toWindowRect(REST_MARGIN_DP * current.display.density, current.display)
        // After the envelope gave way to hugging, the flag has never been set: go by what the
        // last render decided, not by what the window happens to carry.
        if (resting == rect && touchable == layoutParams.takesTouches) return true
        IslandLog.log("window", "settle: resize ${rect.toShortString()} to ${resting.toShortString()} touches=$touchable")
        layoutParams.place(resting, layoutParams.isSecure, touchable, layoutParams.takesFocus, current.locked)
        if (!WindowOps.update(host, root, layoutParams)) return false
        rect = resting
        scene = Scene(current, Offset(rect.left.toFloat(), rect.top.toFloat()))
        return true
    }

    /** Safe to call more than once, and when the host has already died and taken the window with it. */
    fun remove() {
        if (removed) return
        removed = true
        IslandLog.log("window", "remove from ${host.layer} added=${params != null} rect=${rect.toShortString()} settled=$settled")
        // A window that goes while a reply field is open sends the keyboard away first.
        if (typing) hideKeyboard()
        setTyping(false)
        if (params != null) WindowOps.remove(host, root)
        try {
            composeView.disposeComposition()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Composition did not dispose cleanly", error)
        }
        owner.destroy()
    }

    // region Bounds

    private fun overshootPx(frame: IslandFrame) = OVERSHOOT_MARGIN_DP * frame.display.density

    private fun spanRect(frame: IslandFrame): Rect =
        frame.home.bounds.union(frame.target.bounds).toWindowRect(overshootPx(frame), frame.display)

    /**
     * The union of the largest layout of each kind. The widths and heights are the upper ends of
     * what `IslandSizing` hands out; the live target is included as well, so a layout that ever
     * exceeds them still fits and merely costs one resize.
     */
    private fun envelopeRect(frame: IslandFrame): Rect {
        val tuning = GeometryTuning.from(frame.settings)
        val extremes = listOf(
            LayoutRequest(IslandPresentation.MULTIPLE, trailingDp = 72f, bubbleCount = 2),
            // The tallest body there is: a message pulled open with its ready answers and buttons.
            LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = IslandCards.MAX_BODY_DP),
            LayoutRequest(IslandPresentation.ALERT, bodyHeightDp = 58f),
        )
        val union = extremes.fold(frame.home.bounds.union(frame.target.bounds)) { acc, request ->
            acc.union(IslandGeometry.layout(frame.display, tuning, request).bounds)
        }
        return union.toWindowRect(overshootPx(frame), frame.display)
    }

    private fun buildParams(rect: Rect, secure: Boolean): WindowManager.LayoutParams {
        val params = WindowOps.baseParams(
            host,
            rect,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                if (secure) WindowManager.LayoutParams.FLAG_SECURE else 0,
        )
        params.title = "Island"
        // The keyboard never moves or resizes the Island; it is asked for by the reply field
        // itself and by nothing the window says here.
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        return params
    }

    private val WindowManager.LayoutParams.takesFocus: Boolean
        get() = WindowFlags.focusable(flags)

    private val WindowManager.LayoutParams.isSecure: Boolean
        get() = flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private val WindowManager.LayoutParams.takesTouches: Boolean
        get() = flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0

    private fun WindowManager.LayoutParams.place(rect: Rect, secure: Boolean, touches: Boolean, types: Boolean, locked: Boolean) {
        x = rect.left
        y = rect.top
        width = rect.width()
        height = rect.height()
        // The envelope limits input with its touchable region instead, and keeps the flag off so
        // the region is all that decides. Whether the window may take the keyboard is decided
        // in one place, see WindowFlags.
        flags = WindowFlags.of(touches = touches, secure = secure, typing = types, locked = locked, envelope = envelope)
    }

    // endregion

    // region Typing

    /** The window started or stopped taking the keyboard for a reply field. See "Typing" in the class description. */
    private fun setTyping(next: Boolean) {
        if (next == typing) return
        typing = next
        root.removeCallbacks(keyboardCheck)
        root.removeCallbacks(keyboardGone)
        keyboardVerdict = null
        imeWasVisible = false
        if (next) {
            typingSince = SystemClock.uptimeMillis()
            imeVisible = readImeVisible()
            IslandLog.log(
                "reply",
                "window on ${host.layer} may take the keyboard, sdk=${Build.VERSION.SDK_INT} strategy=${strategy()} " +
                    "focused=$windowFocused imeVisible=${imeVisible ?: "unknown"}",
            )
            registerBack()
            root.postDelayed(keyboardCheck, KeyboardWatch.STEP_MS)
        } else {
            IslandLog.log(
                "reply",
                "window on ${host.layer} gave the keyboard back after ${SystemClock.uptimeMillis() - typingSince}ms, " +
                    "focused=$windowFocused removed=$removed",
            )
            unregisterBack()
            IslandRuntime.noteReplyKeyboard(null)
        }
    }

    /** Looks whether the keyboard came, until [KeyboardWatch] has an answer, and tells the host once. */
    private fun checkKeyboard() {
        if (!typing || removed || keyboardVerdict != null) return
        registerBack(quiet = true)
        val elapsed = SystemClock.uptimeMillis() - typingSince
        noteIme(readImeVisible())
        val accepting = isAcceptingText()
        val typed = IslandRuntime.replyHasText
        val verdict = KeyboardWatch.verdict(elapsed, windowFocused, imeVisible, accepting, typed)
        if (verdict == KeyboardWatch.Verdict.WAIT) {
            root.postDelayed(keyboardCheck, KeyboardWatch.STEP_MS)
            return
        }
        keyboardVerdict = verdict
        IslandLog.log(
            "reply",
            "keyboard check $verdict after ${elapsed}ms on ${host.layer}: focused=$windowFocused " +
                "imeVisible=${imeVisible ?: "unknown"} accepting=$accepting typed=$typed sdk=${Build.VERSION.SDK_INT}",
        )
        onKeyboard(this, verdict)
    }

    /** Whether the keyboard is on screen, where the phone says (Android 11 on). Null where it does not. */
    private fun readImeVisible(): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !root.isAttachedToWindow) return null
        return try {
            root.rootWindowInsets?.isVisible(WindowInsets.Type.ime())
        } catch (_: RuntimeException) {
            null
        }
    }

    /**
     * The phone said whether the keyboard is on screen. Only a keyboard that was seen while
     * this window had focus and then went away counts as put away: insets that never reach
     * this window must not close a field the user is typing into, and a keyboard that was up
     * for the app underneath is not this field's. The keyboard may also blink as it moves from
     * one window to another, so "put away" is only believed once it has lasted a moment.
     */
    private fun noteIme(visible: Boolean?) {
        if (visible == null) return
        imeVisible = visible
        if (!typing) return
        if (visible) {
            root.removeCallbacks(keyboardGone)
            if (windowFocused) {
                imeWasVisible = true
                IslandRuntime.noteReplyKeyboard(true)
            }
        } else if (imeWasVisible) {
            root.removeCallbacks(keyboardGone)
            root.postDelayed(keyboardGone, KEYBOARD_GONE_MS)
        }
    }

    private val keyboardGone = Runnable {
        if (!typing || removed || imeVisible != false || readImeVisible() == true) return@Runnable
        IslandRuntime.noteReplyKeyboard(false)
        if (!IslandRuntime.replyHasText) IslandInteractor.endReply("the keyboard was put away with nothing typed")
    }

    private fun inputMethods(): InputMethodManager? = try {
        host.context.getSystemService(InputMethodManager::class.java)
    } catch (_: RuntimeException) {
        null
    }

    /** Whether a text field of this process has a keyboard connected to it. Only asked while this window has focus. */
    private fun isAcceptingText(): Boolean = try {
        inputMethods()?.let { it.isActive && it.isAcceptingText } == true
    } catch (_: RuntimeException) {
        false
    }

    private fun hideKeyboard() {
        try {
            val token = root.windowToken ?: return
            val asked = inputMethods()?.hideSoftInputFromWindow(token, 0)
            IslandLog.log("reply", "keyboard sent away asked=$asked")
        } catch (error: RuntimeException) {
            IslandLog.log("reply", "keyboard could not be sent away: ${error.javaClass.simpleName}")
        }
    }

    /**
     * From Android 13 a window is told about Back through a callback, and from Android 16 an
     * app that targets it is no longer sent the key at all. Registered only while the reply
     * field is open, so Back belongs to the app underneath at every other moment.
     */
    private fun registerBack(quiet: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || backCallback != null) return
        try {
            val dispatcher = root.findOnBackInvokedDispatcher()
            if (dispatcher == null) {
                // A window that was only just added has none yet; the keyboard check asks again.
                if (!quiet) IslandLog.log("reply", "no Back dispatcher on this window yet, asking again shortly")
                return
            }
            val callback = OnBackInvokedCallback { IslandInteractor.endReply("back") }
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
            IslandLog.log("reply", "Back closes the reply field through the callback")
        } catch (error: RuntimeException) {
            IslandLog.log("reply", "Back callback refused: ${error.javaClass.simpleName}")
        }
    }

    private fun unregisterBack() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val callback = backCallback as? OnBackInvokedCallback ?: return
        backCallback = null
        try {
            root.findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(callback)
        } catch (error: RuntimeException) {
            IslandLog.log("reply", "Back callback could not be taken back: ${error.javaClass.simpleName}")
        }
    }

    // endregion

    // region Touchable region (envelope only)

    private fun setTouchRegion(frame: IslandFrame) {
        val region = Region()
        // Touchable implies something answers there, drawn or not: see render.
        if (touchable) {
            val target = frame.target
            val density = frame.display.density
            region.union(target.touchBody(density).toLocalRect())
            target.bubbles.forEach { region.union(it.toLocalRect()) }
            // The status bar's capsules beside an activity answer taps of their own.
            target.status?.capsules.orEmpty().forEach { region.union(it.toLocalRect()) }
            // Until the body has arrived, where it is coming from is still on screen.
            leaving?.let { region.union(it.touchBody(density).toLocalRect()) }
            // Wherever the finger that is down can take the body.
            reachBounds?.let { region.union(it.toLocalRect()) }
        }
        touchRegion = region
        IslandLog.log(
            "window",
            "touch region ${if (region.isEmpty) "empty" else region.bounds.toShortString()} in window, " +
                "leaving=${leaving != null} dragRoom=${reachBounds != null} touchable=$touchable",
        )
        applyTouchRegion()
    }

    private fun strategy() = if (envelope) "envelope" else "tight"

    /** Where the window is and what it answers, for the debug report. */
    fun debugLine(): String =
        "window on ${host.layer} strategy=${strategy()} rect=${rect.toShortString()} settled=$settled " +
            "touchable=$touchable dragRoom=${reachBounds != null} removed=$removed " +
            "takesKeys=$typing focused=$windowFocused imeVisible=${imeVisible ?: "unknown"} keyboardCheck=${keyboardVerdict ?: "none"} " +
            "touchRegion=${touchRegion?.let { if (it.isEmpty) "empty" else it.bounds.toShortString() } ?: "not used"}"

    /** The body with its touch slop: a pill, a wing and the resting pill answer a little past their edge; a card does not. */
    private fun IslandLayout.touchBody(density: Float): RectPx {
        // The slim capsule is narrow where a pill is short: the same slop, turned.
        if (isVertical) return slimHitSlop(pill, density).let { pill.inset(-it.x, -it.y) }
        val slop = if (body.isEmpty) GestureRules.HIT_SLOP_DP * density else 0f
        val tall = max(slop, (GestureRules.MIN_TARGET_DP * density - pill.height) / 2f)
        return pill.inset(-slop, -tall)
    }

    private fun RectPx.toLocalRect() = Rect(
        floor(left).toInt() - rect.left,
        floor(top).toInt() - rect.top,
        ceil(right).toInt() - rect.left,
        ceil(bottom).toInt() - rect.top,
    )

    private fun applyTouchRegion() {
        if (!envelope || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val region = touchRegion ?: return
        if (!root.isAttachedToWindow) return
        try {
            val control = root.rootSurfaceControl ?: throw IllegalStateException("No surface control")
            control.setTouchableRegion(region)
        } catch (error: RuntimeException) {
            // Without a region the envelope would swallow touches across the top of the screen.
            // Hug the Island instead from the next settle on.
            Log.w(TAG, "Touchable region refused; hugging the Island instead", error)
            IslandLog.log("window", "touch region refused (${error.javaClass.simpleName}), switching to the tight strategy")
            envelope = false
            root.post { if (!removed && settled) settle() }
        }
    }

    // endregion

    private inner class Root(context: Context) : FrameLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                IslandInteractor.outsideTouch()
                return true
            }
            // Where the window really is for this event, which is not always where the scene
            // was last told it is; see "Dragging" in the class description.
            liveOrigin = Offset(event.rawX - event.x, event.rawY - event.y)
            return super.dispatchTouchEvent(event)
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            this@IslandWindow.onConfigurationChanged()
        }

        /** Back and Escape close the reply field. No other key is read, and none at all while no field is open. */
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (typing && (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE)) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) IslandInteractor.endReply("back key")
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (hasWindowFocus == windowFocused) return
            windowFocused = hasWindowFocus
            // Only ever expected while a reply field is open; anything else is worth a line too.
            IslandLog.log("reply", "window focus=$hasWindowFocus takesKeys=$typing on ${host.layer}")
        }

        override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    noteIme(insets.isVisible(WindowInsets.Type.ime()))
                } catch (_: RuntimeException) {
                    // The answer is only a hint; see noteIme.
                }
            }
            return super.onApplyWindowInsets(insets)
        }
    }

    private val sceneActions = object : IslandSceneActions {
        override fun onTap() = IslandInteractor.tap()
        override fun onClockTap() = IslandInteractor.tapClock()
        override fun onStatusTap() = IslandInteractor.tapStatus()
        override fun onLongPress() = IslandInteractor.longPress()
        override fun onBubbleTap(sourceId: String) = IslandInteractor.tapBubble(sourceId)
        override fun onSwipe(direction: IslandSwipe) = IslandInteractor.swipe(direction)
        override fun onAction(sourceId: String, actionId: String) {
            IslandInteractor.action(sourceId, actionId)
        }

        override fun onSeek(sourceId: String, positionMs: Long) {
            IslandInteractor.seek(sourceId, positionMs)
        }

        override fun onLevel(sourceId: String, value: Int) {
            IslandInteractor.level(sourceId, value)
        }

        override fun onHold(sourceId: String, actionId: String) {
            IslandInteractor.hold(sourceId, actionId)
        }

        override fun onSlider(sourceId: String, sliderId: String, value: Int) {
            IslandInteractor.slide(sourceId, sliderId, value)
        }

        override fun onReply(sourceId: String, actionId: String, text: String, fromChoice: Boolean) {
            IslandInteractor.reply(sourceId, actionId, text, fromChoice)
        }

        override fun onReplyTyping(hasText: Boolean) = IslandInteractor.typing(hasText)
        override fun onReplyClose() {
            IslandInteractor.endReply("close button")
        }

        override fun onOpen() {
            IslandInteractor.open()
        }

        override fun onInteraction(touching: Boolean) = IslandInteractor.touch(touching)
        override fun onOutside() = IslandInteractor.touchBeside()
        override fun onDragCommit() = IslandInteractor.dragTick()
        override fun onReach(bounds: RectPx?) = this@IslandWindow.onReach(this@IslandWindow, bounds)
    }

    /** Stands in for the Activity that Compose normally finds in the view tree. */
    private class WindowOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this)

        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry
        override val viewModelStore = ViewModelStore()

        init {
            savedState.performRestore(null)
            // A lifecycle may only be destroyed once it has been created, and a failed add
            // destroys this one without ever resuming it.
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }

        fun resume() = registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        fun destroy() {
            if (registry.currentState == Lifecycle.State.DESTROYED) return
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            viewModelStore.clear()
        }
    }

    private companion object {
        /** Room for a spring to overshoot the target while the window is at its transition size. */
        const val OVERSHOOT_MARGIN_DP = 24f

        /** Room for the glow around a resting Island. */
        const val REST_MARGIN_DP = 8f

        /** A little longer than a bubble takes to shrink away once it has lost its place. */
        const val BUBBLE_EXIT_MS = 300L

        /** How long the keyboard has to stay away before it counts as put away by the user. */
        const val KEYBOARD_GONE_MS = 400L
    }
}
