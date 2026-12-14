package dev.luinbytes.dynamicisland.overlay

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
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
import dev.luinbytes.dynamicisland.core.IslandInteractor
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.GeometryTuning
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.LayoutRequest
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.ui.scene.IslandScene
import dev.luinbytes.dynamicisland.ui.scene.IslandSceneActions
import dev.luinbytes.dynamicisland.ui.scene.resolveStage
import kotlin.math.ceil
import kotlin.math.floor

/** Everything one render of the scene needs, captured in a single pass so it is consistent. */
internal data class IslandFrame(
    val snapshot: IslandSnapshot,
    val settings: IslandSettings,
    val display: DisplaySpec,
    val target: IslandLayout,
    val home: IslandLayout,
    val locked: Boolean,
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
 */
internal class IslandWindow(
    val host: WindowHost,
    private val onSceneSettled: (IslandLayout) -> Unit,
    private val onConfigurationChanged: () -> Unit,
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
                actions = SceneActions,
                modifier = Modifier.fillMaxSize(),
                onSettled = onSceneSettled,
            )
        }
    }

    /** Adds the window on first use, then moves it and the scene to [next] in one pass. */
    fun render(next: IslandFrame): RenderResult {
        if (removed) return RenderResult.FAILED
        val previous = frame
        val displayChanged = previous != null && previous.display != next.display
        val targetChanged = previous == null || displayChanged || previous.target != next.target
        val secure = next.settings.hideFromCapture
        // Only something with a stage answers gestures, and the resting pill while it stands in for
        // what the user hid; see the scene, which attaches none otherwise.
        val touches = resolveStage(next.snapshot, next.target, next.locked) != null ||
            (next.snapshot.idleBecauseHidden && next.target.visible && !next.target.pill.isEmpty)

        val nextRect = when {
            envelope -> envelopeRect(next)
            // Entrances grow out of the home rectangle. After a rotation the old window rectangle
            // means nothing, so start over the same way.
            previous == null || displayChanged -> spanRect(next)
            targetChanged -> Rect(rect).apply { union(next.target.bounds.toWindowRect(overshootPx(next), next.display)) }
            else -> rect
        }

        val current = params
        val ok = when {
            current == null -> {
                val created = buildParams(nextRect, secure).apply { place(nextRect, secure, touches) }
                params = created
                WindowOps.add(host, root, created).also { if (it) owner.resume() }
            }
            nextRect != rect || secure != current.isSecure || (!envelope && touches != current.takesTouches) -> {
                current.place(nextRect, secure, touches)
                WindowOps.update(host, root, current)
            }
            else -> true
        }
        if (!ok) return RenderResult.FAILED

        val moved = nextRect != rect
        val touchesChanged = touches != touchable
        touchable = touches
        rect = nextRect
        frame = next
        scene = Scene(next, Offset(rect.left.toFloat(), rect.top.toFloat()))
        if (targetChanged) {
            settled = false
            if (previous != null && !displayChanged && next.target.bubbles.size < previous.target.bubbles.size) {
                settleNotBefore = SystemClock.uptimeMillis() + BUBBLE_EXIT_MS
            }
        }
        // The region is in window coordinates, so a moved envelope needs it again too.
        if (envelope && (targetChanged || moved || touchesChanged)) setTouchRegion(next)
        return if (settled) RenderResult.STEADY else RenderResult.MOVING
    }

    /** The scene has stopped at the target: stop covering anything it no longer occupies. */
    fun settle(): Boolean {
        val current = frame ?: return true
        val layoutParams = params ?: return true
        if (removed) return false
        settled = true
        if (envelope) {
            setTouchRegion(current)
            return true
        }
        val resting = current.target.bounds.toWindowRect(REST_MARGIN_DP * current.display.density, current.display)
        // After the envelope gave way to hugging, the flag has never been set: go by what the
        // last render decided, not by what the window happens to carry.
        if (resting == rect && touchable == layoutParams.takesTouches) return true
        layoutParams.place(resting, layoutParams.isSecure, touchable)
        if (!WindowOps.update(host, root, layoutParams)) return false
        rect = resting
        scene = Scene(current, Offset(rect.left.toFloat(), rect.top.toFloat()))
        return true
    }

    /** Safe to call more than once, and when the host has already died and taken the window with it. */
    fun remove() {
        if (removed) return
        removed = true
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
            LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 152f),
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
        return params
    }

    private val WindowManager.LayoutParams.isSecure: Boolean
        get() = flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private val WindowManager.LayoutParams.takesTouches: Boolean
        get() = flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0

    private fun WindowManager.LayoutParams.place(rect: Rect, secure: Boolean, touches: Boolean) {
        x = rect.left
        y = rect.top
        width = rect.width()
        height = rect.height()
        flags = if (secure) {
            flags or WindowManager.LayoutParams.FLAG_SECURE
        } else {
            flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
        }
        // The envelope limits input with its touchable region instead, and keeps the flag off so
        // the region is all that decides.
        flags = if (touches || envelope) {
            flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
    }

    // endregion

    // region Touchable region (envelope only)

    private fun setTouchRegion(frame: IslandFrame) {
        val region = Region()
        if (frame.target.visible && touchable) {
            (frame.target.bubbles + frame.target.pill).forEach { part ->
                region.union(part.toLocalRect())
            }
        }
        touchRegion = region
        applyTouchRegion()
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
            return super.dispatchTouchEvent(event)
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            this@IslandWindow.onConfigurationChanged()
        }
    }

    private object SceneActions : IslandSceneActions {
        override fun onTap() = IslandInteractor.tap()
        override fun onLongPress() = IslandInteractor.longPress()
        override fun onBubbleTap(sourceId: String) = IslandInteractor.tapBubble(sourceId)
        override fun onSwipe(direction: IslandSwipe) = IslandInteractor.swipe(direction)
        override fun onAction(sourceId: String, actionId: String) {
            IslandInteractor.action(sourceId, actionId)
        }

        override fun onSeek(sourceId: String, positionMs: Long) {
            IslandInteractor.seek(sourceId, positionMs)
        }

        override fun onInteraction(touching: Boolean) = IslandInteractor.touch(touching)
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
    }
}
