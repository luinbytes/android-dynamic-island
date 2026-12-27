package dev.luinbytes.dynamicisland.overlay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.IslandInteractor
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.core.SystemMotion
import dev.luinbytes.dynamicisland.core.frameSettings
import dev.luinbytes.dynamicisland.geometry.CutoutKind
import dev.luinbytes.dynamicisland.geometry.CutoutSide
import dev.luinbytes.dynamicisland.geometry.DisplayProbe
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.GeometryTuning
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.StatusBarReplacement
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/** What the overlay is doing right now, for the app's status and diagnostics screens. */
data class OverlayStatus(
    val showing: Boolean = false,
    /** A short human-readable reason, such as "Showing", "Waiting for something to show" or "Allow display over other apps". */
    val reason: String = "Not started",
    val geometry: String = "",
)

/**
 * The window host. Puts the scene on screen over every app and keeps it correct through
 * rotation, lock, fullscreen, permission loss and service death.
 *
 * Everything funnels into one coalesced main-thread [pass] that looks at the whole world again
 * and makes the windows match. Nothing else adds, moves or removes a window, so the order in
 * which events arrive does not matter.
 *
 * There are at most two windows. The Island window is on the chosen host (the app's own window
 * manager for "display over other apps", or the accessibility service's for the system layer):
 * - the Island window ([IslandWindow]), present only while something is drawn, or while the
 *   camera answers with nothing drawn: with a glance to pull open, it waits there, untouched
 *   by anything but a finger on the camera;
 * - the probe ([ProbeWindow]), a 1 x 1 px invisible, untouchable window that reports whether
 *   the status bar is hidden, since the Island window is gone exactly when that matters. It is
 *   on "display over other apps" whenever the app may draw there, also while the Island is on
 *   the system layer, because only a window under the status bar is told about it.
 *
 * | Event | What the next pass does |
 * |---|---|
 * | Island turned on | Picks a host; adds the probe; adds the Island window if there is something to show. |
 * | Island turned off | Removes both windows at once. Status: "Turn on Island to start". |
 * | Activity appears | Adds the window sized to the home and target rectangles; the scene grows out of home; the window shrinks to the target when the scene settles. |
 * | Target changes (expand, collapse, pop up, bubbles) | Grows the window to cover old and new, hands the scene the new target and origin together, shrinks on settle. On the envelope strategy only the touchable region changes. |
 * | Finger lands on the body | Not a pass: the scene asks for room and the window grows at once to everything the drag can reach, or widens its touchable region to it on the envelope. It holds that until the finger lifts, then shrinks on settle as after any transition. |
 * | Last activity ends, or landscape with "hide in landscape" | Hands the scene the invisible target so it can play its exit, then removes the window on settle (or after a timeout). With a glance to pull open the window stays, shrunk to the camera, and takes touches there. |
 * | Screen off | Removes both windows. |
 * | Locked | Overlay layer: removes the Island window. System layer: keeps it when "show on lock screen" is on. |
 * | Unlocked, screen on | Re-adds whatever the rules above allow. |
 * | Status bar hidden (fullscreen) | The probe reports it. "Hide": the Island window is removed at once. "Important only": the engine is given a priority floor, so only calls, a finished timer and directions are left to draw, and the resting pill is not drawn. "Show": nothing changes. The probe stays and undoes this when the bars return. |
 * | Android's shade or Quick Settings opens over the system layer | [ShadeWatch] says so. The engine is given the same priority floor as in "Important only", whatever that setting is, and nothing carries the status bar, so the resting pill and the clock and battery beside an activity go. All of it is back when the shade has closed. |
 * | Rotation, fold, density change | Display and layouts are read again; the window is re-placed from scratch for the new geometry. |
 * | Overlay permission revoked | Removes both windows. Status: "Allow display over other apps". |
 * | Accessibility service connects | Windows on the overlay host are removed first, then re-added on the service. Never two Island windows. |
 * | Accessibility service unbinds or dies | Its windows died with it: references are dropped, and the pass falls back to the overlay layer when that permission exists, saying so in the status. |
 * | Layer setting switched | Same as the two rows above: remove from the old host, then add on the new one. |
 * | "Replace the status bar" is on | [StatusBarReplacement] hides the phone's own icons, and once they are gone the pill is laid out with the clock, notifications and battery at its ends. |
 * | Any window call throws | The window is discarded and the status says so; the next event tries again. |
 *
 * The hosts and windows held here are the application context, or an accessibility service whose
 * references are dropped the moment it unbinds, so the static references cannot outlive them.
 */
@SuppressLint("StaticFieldLeak")
object IslandOverlay {
    /** The scene's exit or settle report is a courtesy; never wait for it longer than this. */
    private const val SETTLE_TIMEOUT_MS = 1_500L

    /** The status line while everything eligible has been swiped away. */
    const val HIDDEN_BY_YOU = "Hidden by you. Swipe down on the camera to bring it back"

    /** The status line while a fullscreen app is up, "Important only" is chosen and nothing important is running. */
    const val IMPORTANT_ONLY = "Fullscreen app. Only calls, finished timers and directions show"

    /** The status line while Android's own shade is open and nothing important is running. */
    const val SHADE_OPEN = "Android's shade is open. Only calls, finished timers and directions show"

    /** Long enough for a newly added Island window to have drawn its first frame. */
    private const val KEEP_ALIVE_RETRY_DELAY_MS = 500L

    private val handler = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var overlayHost: WindowHost? = null
    private var accessibilityHost: WindowHost? = null
    private var window: IslandWindow? = null
    private var probe: ProbeWindow? = null

    /** Android's own shade, as the accessibility service sees it. Always closed without the service. */
    private val shade = ShadeWatch()

    /**
     * What outlives one probe: whether the bar was seen on the probe's host, and the overlay host
     * once it has refused the probe while the Island was on another layer.
     */
    private val probeMemory = ProbeMemory<WindowHost>()

    // What the debug log last said, and what the last pass worked from. See [outcome] and [debugLines].
    private var hostLogged = false
    private var loggedHostId = 0
    private var loggedResult: String? = null
    private var loggedReason: String? = null
    private var loggedTarget: IslandLayout? = null
    private var lastDisplay: DisplaySpec? = null
    private var lastHome: IslandLayout? = null
    private var lastTarget: IslandLayout? = null

    private var passPosted = false
    private val passRunnable = Runnable {
        passPosted = false
        pass()
    }

    /** The layout the scene last reported as settled, checked against the live target before acting. */
    private var reportedSettled: IslandLayout? = null
    private val settleReported = Runnable {
        val current = window ?: return@Runnable
        if (!current.settled && !current.reaching && current.frame?.target == reportedSettled) finishTransition(current)
    }
    private val settleTimedOut = Runnable {
        val current = window ?: return@Runnable
        // A finger on the body holds the window as it is; lifting it starts the wait again.
        if (!current.settled && !current.reaching) {
            IslandLog.log("overlay", "the scene did not report settling in ${SETTLE_TIMEOUT_MS}ms, finishing anyway")
            finishTransition(current)
        }
    }

    /**
     * Android 15 only lets an app with "display over other apps" start a foreground service from
     * the background while one of its overlay windows is visible. A start refused at process
     * start is therefore tried again once the Island is actually on screen.
     */
    private val retryKeepAlive = Runnable {
        val context = appContext ?: return@Runnable
        if (status.showing) IslandKeepAliveService.sync(context)
    }

    var status by mutableStateOf(OverlayStatus())
        private set

    fun initialize(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app

        IslandStateEngine.addListener { sync() }

        try {
            app.getSystemService(DisplayManager::class.java)?.registerDisplayListener(
                object : DisplayManager.DisplayListener {
                    override fun onDisplayAdded(displayId: Int) = Unit
                    override fun onDisplayRemoved(displayId: Int) = Unit
                    override fun onDisplayChanged(displayId: Int) {
                        if (displayId != Display.DEFAULT_DISPLAY) return
                        probe?.recheck("display")
                        sync()
                    }
                },
                handler,
            )
        } catch (error: RuntimeException) {
            Log.w(TAG, "Display changes are not being watched", error)
        }

        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                probe?.recheck("configuration")
                sync()
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })

        // Nothing broadcasts a revoked "display over other apps" permission, and nothing else
        // may happen for a long time after it, so watch the app op itself.
        try {
            app.getSystemService(AppOpsManager::class.java)?.startWatchingMode(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                app.packageName,
            ) { _, _ ->
                IslandLog.log("overlay", "display over other apps permission changed, granted=${OverlayPermission.isGranted(app)}")
                sync()
            }
        } catch (error: RuntimeException) {
            Log.w(TAG, "Overlay permission changes are not being watched", error)
        }

        sync()
    }

    /** Re-evaluates whether the window should exist and where; safe to call at any time. */
    fun sync() {
        if (appContext == null) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { sync() }
            return
        }
        // Callers include state listeners in the middle of their own updates, so never act
        // inline: one posted pass sees the final state of however many changes came together.
        if (passPosted) return
        passPosted = true
        handler.post(passRunnable)
    }

    /** The accessibility service connected (non-null) or went away (null). */
    fun onAccessibilityService(service: AccessibilityService?) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { onAccessibilityService(service) }
            return
        }
        val previous = accessibilityHost
        if (service != null && previous?.context === service) return
        IslandLog.log(
            "overlay",
            "accessibility host ${if (service != null) "connected" else "lost"}, had=${previous != null} " +
                "windowOnIt=${previous != null && window?.host === previous}",
        )
        // Another service, or none, starts from nothing: the pill shows until a shade is seen.
        shade.reset()
        if (previous != null) {
            // Its windows are already gone or about to be; removal is best effort, but the
            // compositions and references must go now.
            accessibilityHost = null
            if (window?.host === previous) removeWindow()
            if (probe?.host === previous) removeProbe()
        }
        // A new or lost host changes where the probe may go, so a refused layer gets another try.
        if (previous != null || service != null) probeMemory.hostRebuilt()
        if (service != null) {
            val manager = try {
                service.getSystemService(WindowManager::class.java)
            } catch (error: RuntimeException) {
                Log.w(TAG, "Accessibility service has no window manager", error)
                IslandLog.log("overlay", "accessibility service has no window manager: ${error.javaClass.simpleName}")
                null
            }
            if (manager != null) accessibilityHost = WindowHost(IslandLayer.ACCESSIBILITY, service, manager)
        }
        sync()
    }

    /** True when [service] is the one the overlay currently adds windows through. */
    internal fun isHostedBy(service: AccessibilityService): Boolean = accessibilityHost?.context === service

    /**
     * The open windows changed. Looks at them only while the Island is on and on the system layer,
     * the one place it is drawn over Android's shade.
     */
    fun onWindowsChanged(service: AccessibilityService) {
        if (!isHostedBy(service)) return
        val settings = IslandSettingsStore.settings
        val wasSeen = shade.sight
        val wasOpen = shade.open
        if (settings.enabled && settings.layer == IslandLayer.ACCESSIBILITY) {
            val display = DisplayProbe.read(service)
            val windows = WindowList.read(service)
            // Asked fresh: the broadcast behind deviceLocked comes after the lock screen has begun to go.
            val locked = !IslandRuntime.screenOn || IslandRuntime.isLocked()
            shade.look(ShadeRule.sight(windows, display.widthPx, display.heightPx), locked)
            if (shade.sight != wasSeen || shade.open != wasOpen) {
                IslandLog.log("shade", "open=${shade.open} sight=${shade.sight} locked=$locked ${ShadeRule.shape(windows)}")
            }
        } else {
            shade.reset()
        }
        if (shade.open != wasOpen) sync()
    }

    /** Whether Android's shade is open under an Island on [host]. Never on a locked phone, see [ShadeWatch]. */
    private fun shadeOpen(host: WindowHost?): Boolean =
        host?.layer == IslandLayer.ACCESSIBILITY && shade.open && !IslandRuntime.deviceLocked

    // region The pass

    /**
     * True when a pop up posted right now would be seen: the Island is on, has somewhere to draw
     * and is not hidden by the lock screen, a fullscreen app or landscape. Unlike [status] this
     * does not wait for the next pass, so it is right in the same moment an alert is posted.
     * Main thread only.
     */
    fun wouldShow(): Boolean {
        val context = appContext ?: return false
        val settings = IslandSettingsStore.settings
        return try {
            val host = chooseHost(context, settings)
            if (blockedReason(settings, host) != null) return false
            !landscapeHides(DisplayProbe.read(context, probe?.attachedView), settings)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not tell whether the Island would show", error)
            IslandLog.log("overlay", "wouldShow failed: ${error.javaClass.simpleName}")
            false
        }
    }

    /**
     * True when the "Phone turned sideways" setting leaves nothing to draw on [display]: Hide on any
     * phone on its side, and Slim on one with no punch hole on that edge to stand around.
     */
    internal fun landscapeHides(display: DisplaySpec, settings: IslandSettings): Boolean = display.isLandscape &&
        when (settings.landscapeMode) {
            LandscapeMode.HIDE -> true
            LandscapeMode.SLIM -> !IslandGeometry.isSlim(display, GeometryTuning.from(settings))
            LandscapeMode.FULL -> false
        }

    /** Why nothing shows on a phone on its side, for the status line and the debug report. */
    internal fun landscapeReason(settings: IslandSettings): String =
        if (settings.landscapeMode == LandscapeMode.SLIM) "Hidden in landscape. Slim needs a punch hole camera on this edge" else "Hidden in landscape"

    private fun chooseHost(context: Context, settings: IslandSettings): WindowHost? = when {
        settings.layer == IslandLayer.ACCESSIBILITY && accessibilityHost != null -> accessibilityHost
        OverlayPermission.isGranted(context) -> overlayHost(context)
        else -> null
    }

    /** Why nothing may be drawn at all right now, or null when the Island is free to show. */
    private fun blockedReason(settings: IslandSettings, host: WindowHost?): String? = when {
        !settings.enabled -> "Turn on Island to start"
        host == null -> if (settings.layer == IslandLayer.ACCESSIBILITY) {
            "Turn on the Island system layer in Accessibility settings"
        } else {
            "Allow display over other apps"
        }
        !IslandRuntime.screenOn -> "Hidden while the screen is off"
        IslandRuntime.deviceLocked && (host.layer == IslandLayer.OVERLAY || !settings.showOnLockScreen) ->
            "Hidden while the screen is locked"
        fullscreenPlan(settings).blocked -> "Hidden in fullscreen"
        else -> null
    }

    /** What the pill carries of the phone's status bar, or null while the phone's own shows. */
    private fun statusBar(context: Context, display: DisplaySpec, drawable: Boolean): BarFacts? = StatusBarReplacement.sync(
        context,
        drawable = drawable,
        screenOn = IslandRuntime.screenOn,
        locked = IslandRuntime.deviceLocked,
        landscape = display.isLandscape,
        barHidden = probe?.statusBarHidden == true,
    )

    /** What the "Fullscreen apps" setting asks for with the status bar as the probe has it now. */
    private fun fullscreenPlan(settings: IslandSettings): ProbeRule.FullscreenPlan =
        ProbeRule.fullscreenPlan(settings.fullscreenMode, probe?.statusBarHidden == true)

    /**
     * Hands the engine the priority floor for "Important only" or an open shade, and takes it back
     * with zero whenever that no longer holds: the status bar returned, the mode changed, the probe
     * went, the shade closed, or nothing may be drawn anyway. Otherwise the preview inside the app
     * would stay filtered.
     *
     * The engine publishes a snapshot when the floor changes and this object listens to
     * snapshots. That is safe because the listener only posts a pass and never runs one inline,
     * and because the engine ignores a value it already has, so the one extra pass that follows
     * finds nothing to change. This is only ever called from [pass].
     */
    private fun applyFloor(floor: Int) {
        try {
            if (IslandStateEngine.setFloor(floor)) {
                IslandLog.log(
                    "overlay",
                    "floor=$floor mode=${IslandSettingsStore.settings.fullscreenMode} " +
                        "statusBarHidden=${probe?.statusBarHidden} probe=${probe != null} shadeOpen=${shade.open}",
                )
            }
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not set the floor", error)
            IslandLog.log("overlay", "floor FAILED: ${IslandLog.failure(error)}")
        }
    }

    private fun pass() {
        val context = appContext ?: return
        // Two cheap reads. This is also what catches the first window being added: only then
        // does the platform tell the process whether animators are enabled at all.
        SystemMotion.refresh()
        val settings = IslandSettingsStore.settings
        val screenOn = IslandRuntime.screenOn
        val locked = IslandRuntime.deviceLocked

        val wantsSystemLayer = settings.layer == IslandLayer.ACCESSIBILITY
        val host = chooseHost(context, settings)
        val fellBack = wantsSystemLayer && host != null && host.layer == IslandLayer.OVERLAY
        // By identity, but without keeping the host: a dead accessibility service must not be held here.
        val hostId = if (host == null) 0 else System.identityHashCode(host)
        if (hostId != loggedHostId || !hostLogged) {
            hostLogged = true
            loggedHostId = hostId
            IslandLog.log(
                "overlay",
                "host chosen ${host?.layer ?: "none"} wanted=${settings.layer} fellBack=$fellBack " +
                    "accessibilityConnected=${accessibilityHost != null} overlayPermission=${OverlayPermission.isGranted(context)}",
            )
        }

        // Old host first, so there are never two Island windows, even for a moment.
        if (window != null && window?.host !== host) {
            IslandLog.log("overlay", "window is on the old host, removing it first")
            removeWindow()
        }
        // The probe has its own host: under the status bar whenever the app may draw there.
        probeMemory.permissionIs(OverlayPermission.isGranted(context))
        val probeHost = host?.let { probeHost(context, it) }
        if (probe != null && probe?.host !== probeHost) removeProbe()
        // What a probe saw of the status bar carries over to the next one on the same host only.
        if (probeHost != null) probeMemory.probeOn(probeHost)

        val active = settings.enabled && host != null && screenOn
        if (active && probeHost != null && needsProbe(settings)) {
            if (probe == null) {
                val created = ProbeWindow(probeHost, probeMemory, ::sync)
                if (created.add()) {
                    probe = created
                } else if (probeHost !== host) {
                    // The overlay layer would not take it: the Island's own layer from now on.
                    probeMemory.refusedBy(probeHost)
                    probeMemory.probeOn(host)
                    val own = ProbeWindow(host, probeMemory, ::sync)
                    if (own.add()) probe = own
                }
            }
        } else {
            removeProbe()
        }

        val display = DisplayProbe.read(context, probe?.attachedView)
        val home = IslandLayouts.home(display, settings)
        val geometry = describe(display, home)
        // Camera and microphone use is not part of what the display is: it comes and goes with
        // other apps, and the log, which stamps each line with the time, keeps no list of it.
        val displayChanged = display.copy(sensorsInUse = false) != lastDisplay?.copy(sensorsInUse = false)
        lastDisplay = display
        if (displayChanged) {
            IslandLog.log("display", "${display.copy(sensorsInUse = false)}")
            IslandLog.log(
                "display",
                "cutout ${IslandGeometry.classify(display)} placement=${settings.placement} " +
                    "landscape=${display.isLandscape} home ${brief(home)}",
            )
            if (display.isLandscape) {
                // Says why the slim capsule is or is not there: numbers only.
                val side = IslandGeometry.sideCutout(display)
                IslandLog.log(
                    "display",
                    "landscape mode=${settings.landscapeMode} rotation=${display.rotation} cutouts=${display.cutouts.size} " +
                        "sideHole=${side?.let { "${it.side} ${brief(it.sensor)}" } ?: "none"} " +
                        "slim=${IslandGeometry.isSlim(display, GeometryTuning.from(settings))} api=${Build.VERSION.SDK_INT}",
                )
            }
        }
        lastHome = home

        val blocked = blockedReason(settings, host)
        // Before the snapshot is read below, so this pass already lays out what is left.
        val shadeOpen = shadeOpen(host)
        val floor = when {
            blocked != null || host == null -> 0
            // The shade lists what is held back, so what is important in fullscreen is here too.
            shadeOpen -> IslandPriority.NAVIGATION
            else -> fullscreenPlan(settings).floor
        }
        applyFloor(floor)
        if (blocked != null || host == null) {
            lastTarget = null
            statusBar(context, display, drawable = false)
            outcome("blocked", blocked.orEmpty(), null)
            removeWindow()
            publish(false, blocked.orEmpty(), geometry)
            return
        }

        val snapshot = IslandStateEngine.snapshot
        // As calm as the phone asks for. The layout is sized with it too: a still pill's clock reads "5 min".
        val drawn = frameSettings(settings, SystemMotion.reduced, SystemMotion.powerSave)
        // Over a fullscreen app or an open shade only what is important is drawn, so no resting
        // pill: with nothing to show the target is the invisible home and the window goes.
        val quiet = floor > 0 && snapshot.presentation == IslandPresentation.IDLE
        // Over an open shade the phone's own icons stay hidden, so they do not flash as it closes,
        // but nothing stands in for them: the shade has a clock and icons of its own.
        val status = statusBar(context, display, drawable = true)?.without(IslandLayouts.shownPackages(snapshot))?.takeUnless { shadeOpen }
        val quietReason = if (shadeOpen) SHADE_OPEN else IMPORTANT_ONLY
        // Where the body rests with nothing to show, which is no longer the bare camera.
        val rest = if (status == null) home else IslandLayouts.home(display, settings, status)
        lastHome = rest
        val target = if (quiet) {
            IslandLayouts.home(display, settings.copy(showIdlePill = false))
        } else {
            IslandLayouts.target(snapshot, display, drawn, locked, status = status)
        }
        val idleReason = when {
            landscapeHides(display, settings) -> landscapeReason(settings)
            quiet -> quietReason
            snapshot.idleBecauseHidden -> HIDDEN_BY_YOU
            else -> "Waiting for something to show"
        }
        lastTarget = target

        val reach = IslandLayouts.reach(snapshot, display, drawn, locked, status = status)
        var current = window
        if (current == null) {
            // Nothing drawn and nothing to answer means no window at all, not an empty one. With
            // a glance to pull open the camera answers, drawn or not, so a window waits there.
            if (!target.visible && !IslandLayouts.restsAnswering(snapshot, target, reach)) {
                outcome("no window", idleReason, target)
                publish(false, idleReason, geometry)
                return
            }
            current = IslandWindow(host, ::onSceneSettled, ::sync, ::onSceneReach, ::onReplyKeyboard)
            window = current
        }

        when (current.render(IslandFrame(snapshot, drawn, display, target, rest, locked, reach, status))) {
            RenderResult.FAILED -> {
                outcome("render failed", "window call refused", target)
                StatusBarReplacement.onDrawingRefused()
                removeWindow()
                publish(false, "Android would not let Island show. Turn Island off and on again", geometry)
                return
            }
            RenderResult.MOVING -> {
                handler.removeCallbacks(settleTimedOut)
                handler.postDelayed(settleTimedOut, SETTLE_TIMEOUT_MS)
            }
            // A window that waited unseen for a pull on the camera does not move when there is no
            // longer a pull to wait for, so no settling is coming to take it away.
            RenderResult.STEADY -> if (!target.visible && !IslandLayouts.restsAnswering(snapshot, target, reach)) finishTransition(current)
        }

        val reason = when {
            !target.visible -> idleReason
            quiet -> quietReason
            snapshot.idleBecauseHidden -> HIDDEN_BY_YOU
            fellBack -> "Showing over apps. Turn on the Island system layer in Accessibility settings to show above the status bar"
            else -> "Showing"
        }
        outcome(if (target.visible) "showing" else "leaving", reason, target)
        publish(target.visible, reason, geometry)
    }

    /**
     * One line per pass whose result differs from the pass before. A pass runs for every engine
     * change, so the comparison comes first and the line is only built when something moved.
     */
    private fun outcome(result: String, reason: String, target: IslandLayout?) {
        if (result == loggedResult && reason == loggedReason && target == loggedTarget) return
        loggedResult = result
        loggedReason = reason
        loggedTarget = target
        IslandLog.log(
            "overlay",
            "pass $result: \"$reason\" screenOn=${IslandRuntime.screenOn} locked=${IslandRuntime.deviceLocked} " +
                "statusBarHidden=${probe?.statusBarHidden} probe=${probe != null} window=${window != null}" +
                if (target != null) " target ${brief(target)}" else "",
        )
    }

    /** A layout in a line: what it is and where, in whole display pixels. */
    private fun brief(layout: IslandLayout): String =
        "${layout.mode} visible=${layout.visible} pill=${brief(layout.pill)} body=${brief(layout.body)} " +
            "bubbles=${layout.bubbles.size} radius=${layout.topRadiusPx.roundToInt()}/${layout.bottomRadiusPx.roundToInt()}" +
            if (layout.isVertical) " slim" else ""

    private fun brief(rect: RectPx): String =
        if (rect.isEmpty) "none" else "[${rect.left.roundToInt()},${rect.top.roundToInt()} ${rect.right.roundToInt()},${rect.bottom.roundToInt()}]"

    /**
     * The display, the cutout as it was classified and every rectangle of the current layout,
     * as the last pass saw them, for the debug report. Main thread only.
     */
    internal fun debugLines(): List<String> {
        val display = lastDisplay ?: return listOf("no pass has run yet")
        val settings = IslandSettingsStore.settings
        fun full(name: String, layout: IslandLayout) = listOf(
            "$name: ${brief(layout)}",
            "$name parts: leading=${brief(layout.leading)} trailing=${brief(layout.trailing)} " +
                "sensor=${layout.sensor?.let(::brief) ?: "none"} bounds=${brief(layout.bounds)} " +
                "bubbles=${layout.bubbles.map(::brief)} density=${layout.density} fontScale=${layout.fontScale}",
        )
        return buildList {
            add("display: $display")
            add("landscape=${display.isLandscape}")
            if (display.isLandscape) {
                // Explains a capsule beside the camera, or its absence.
                val settings = IslandSettingsStore.settings
                val side = IslandGeometry.sideCutout(display)
                add(
                    "in landscape: mode=${settings.landscapeMode} rotation=${display.rotation} " +
                        "sideHole=${side?.let { "${it.side} ${brief(it.sensor)}" } ?: "none"} " +
                        "slim=${IslandGeometry.isSlim(display, GeometryTuning.from(settings))}",
                )
            }
            // Explains a value in a card's top row that ends short of the card's edge.
            add(
                "camera and microphone indicator: room=${display.privacyIndicator?.let(::brief) ?: "not reported"} " +
                    "inUse=${display.sensorsInUse} dot=${IslandGeometry.privacyDot(display)?.let(::brief) ?: "none"}",
            )
            add("cutout as the phone reports it: ${IslandGeometry.classify(display)}")
            add("cutout as placed (${settings.placement}): ${IslandGeometry.classify(display, settings.placement)}")
            lastHome?.let { addAll(full("home", it)) }
            lastTarget?.let { addAll(full("target", it)) } ?: add("target: none, the last pass was blocked")
            add(window?.debugLine() ?: "window: none")
            add("probe: ${probe?.let { "on ${it.host.layer} statusBarHidden=${it.statusBarHidden}" } ?: "none"}")
            add("android's shade: open=${shade.open} sight=${shade.sight}")
            add("hosts: accessibility=${accessibilityHost != null} overlay=${overlayHost != null}")
        }
    }

    /** Called by the scene, possibly from inside composition, so the work is posted. */
    private fun onSceneSettled(layout: IslandLayout) {
        reportedSettled = layout
        handler.removeCallbacks(settleReported)
        // The scene reports when the body is at rest. A bubble that is leaving animates on its
        // own, so the window waits for it before it shrinks.
        val wait = (window?.settleNotBefore ?: 0L) - SystemClock.uptimeMillis()
        if (wait > 0L) handler.postDelayed(settleReported, wait) else handler.post(settleReported)
    }

    /**
     * A finger landed on the body and needs room to drag it ([bounds], display pixels), or it
     * lifted (null). This is the one window change that does not wait for a [pass]: the room has
     * to be there before the finger's next movement arrives.
     */
    private fun onSceneReach(source: IslandWindow, bounds: RectPx?) {
        val current = window
        if (current !== source) return
        if (!current.reach(bounds)) {
            IslandLog.log("overlay", "making drag room failed, removing the window")
            removeWindow()
            sync()
            return
        }
        if (bounds == null) {
            // The scene reports when it has come to rest; this is for when it does not.
            handler.removeCallbacks(settleTimedOut)
            handler.postDelayed(settleTimedOut, SETTLE_TIMEOUT_MS)
        }
    }

    // region The keyboard for a reply field

    /**
     * The host whose window was not given the keyboard [KeyboardWatch.STRIKES] times in a row.
     * Held weakly: a dead accessibility service must not be kept alive by this.
     */
    private var keyboardRefusedBy: WeakReference<WindowHost>? = null

    /** The host the failures in [keyboardStrikes] were counted on, by identity. */
    private var keyboardStrikeHost = 0
    private var keyboardStrikes = 0

    /**
     * Why a reply field cannot be opened in the Island's window right now, or null when it can
     * be tried. Android does not promise an overlay the keyboard, least of all the window of an
     * accessibility service, so the Island finds out by trying: a layer that did not give it
     * the keyboard twice in a row is not asked again, and Reply opens the app there, until the
     * layer changes, the service reconnects, "Reply from pop ups" is switched off and on, or
     * the app restarts. Main thread only.
     */
    fun replyBlockedReason(): String? {
        val current = window ?: return null
        val refused = keyboardRefusedBy?.get() ?: return null
        return if (refused === current.host) "the ${current.host.layer} layer gave the Island no keyboard before" else null
    }

    /** True when the layer the Island is on has been found not to give it the keyboard. See [replyBlockedReason]. */
    val keyboardUnavailable: Boolean get() = replyBlockedReason() != null

    /** Forgets that a layer refused the keyboard, so the next Reply tries again. */
    fun retryReplyKeyboard() {
        if (keyboardRefusedBy == null && keyboardStrikes == 0) return
        IslandLog.log("reply", "the keyboard will be tried again, strikes were $keyboardStrikes")
        keyboardRefusedBy = null
        keyboardStrikes = 0
    }

    /**
     * [KeyboardWatch] has an answer for the reply field that [source] opened. A keyboard that
     * came clears the count. One that did not closes the field, which gives focus back to the
     * app underneath, and opens the conversation in its app instead: what Reply did before
     * there was a field.
     */
    private fun onReplyKeyboard(source: IslandWindow, verdict: KeyboardWatch.Verdict) {
        if (window !== source) return
        val host = source.host
        val hostId = System.identityHashCode(host)
        if (hostId != keyboardStrikeHost) {
            keyboardStrikeHost = hostId
            keyboardStrikes = 0
        }
        if (verdict == KeyboardWatch.Verdict.READY) {
            keyboardStrikes = 0
            return
        }
        keyboardStrikes++
        val givenUp = keyboardStrikes >= KeyboardWatch.STRIKES
        if (givenUp) keyboardRefusedBy = WeakReference(host)
        IslandLog.log(
            "reply",
            "no keyboard on ${host.layer} ($verdict), strike $keyboardStrikes of ${KeyboardWatch.STRIKES}" +
                (if (givenUp) ": Reply opens the app on this layer from now on" else "") + ". Opening the app instead",
        )
        // Posted: the answer can arrive in the middle of a window pass.
        handler.post {
            if (!IslandStateEngine.snapshot.composing) return@post
            IslandInteractor.replyInApp()
        }
    }

    // endregion

    private fun finishTransition(current: IslandWindow) {
        handler.removeCallbacks(settleTimedOut)
        val frame = current.frame
        // An invisible target was an exit: the window has nothing left to draw, unless the camera
        // still answers there, with a glance to pull open.
        val visible = frame != null && (frame.target.visible || IslandLayouts.restsAnswering(frame.snapshot, frame.target, frame.reach))
        val settled = visible && current.settle()
        if (!settled) IslandLog.log("overlay", if (visible) "settle failed, removing the window" else "exit finished, removing the window")
        if (!settled) {
            removeWindow()
            if (visible) sync()
        }
    }

    private fun removeWindow() {
        handler.removeCallbacks(settleTimedOut)
        handler.removeCallbacks(settleReported)
        reportedSettled = null
        window?.remove()
        window = null
    }

    private fun removeProbe() {
        probe?.remove()
        probe = null
    }

    private fun publish(showing: Boolean, reason: String, geometry: String) {
        val next = OverlayStatus(showing, reason, geometry)
        if (next == status) return
        val appeared = showing && !status.showing
        status = next
        if (appeared) {
            handler.removeCallbacks(retryKeepAlive)
            handler.postDelayed(retryKeepAlive, KEEP_ALIVE_RETRY_DELAY_MS)
        }
    }

    // endregion

    // region Helpers

    private fun needsProbe(settings: IslandSettings): Boolean =
        settings.replaceStatusBar || ProbeRule.needsProbe(settings.fullscreenMode, Build.VERSION.SDK_INT)

    /** Where the probe goes while the Island is on [island]: see [ProbeRule.probeLayer]. */
    private fun probeHost(context: Context, island: WindowHost): WindowHost {
        if (island.layer == IslandLayer.OVERLAY) return island
        val layer = ProbeRule.probeLayer(island.layer, OverlayPermission.isGranted(context))
        val overlay = if (layer == IslandLayer.OVERLAY) overlayHost(context) else null
        return if (overlay == null || probeMemory.hasRefused(overlay)) island else overlay
    }

    private fun overlayHost(context: Context): WindowHost? {
        overlayHost?.let { return it }
        val manager = try {
            context.getSystemService(WindowManager::class.java)
        } catch (error: RuntimeException) {
            Log.w(TAG, "No window manager", error)
            IslandLog.log("overlay", "no window manager: ${error.javaClass.simpleName}")
            null
        } ?: return null
        return WindowHost(IslandLayer.OVERLAY, context, manager).also { overlayHost = it }
    }

    /**
     * The camera as the phone reports it, not as the placement setting treats it: Centre placement
     * lays out as if there were none, and the status must not claim the phone has none.
     */
    private fun describe(display: DisplaySpec, home: IslandLayout): String {
        val cutout = IslandGeometry.classify(display)
        val centred = home.cutout.kind == CutoutKind.NONE && cutout.kind != CutoutKind.NONE
        val camera = when (cutout.kind) {
            CutoutKind.NONE -> "No camera cutout"
            CutoutKind.CENTER_HOLE -> "Centre punch hole"
            CutoutKind.CENTER_PILL -> "Centre pill cutout"
            CutoutKind.NOTCH -> "Notch"
            CutoutKind.WIDE_NOTCH -> "Wide notch"
            CutoutKind.CORNER_HOLE -> if (cutout.side == CutoutSide.LEFT) "Left corner punch hole" else "Right corner punch hole"
        }
        val density = display.density.takeIf { it > 0f } ?: 1f
        val width = (home.pill.width / density).roundToInt()
        val height = (home.pill.height / density).roundToInt()
        val shape = if (centred) "$camera, Island centred" else camera
        return "$shape, ${display.widthPx} x ${display.heightPx}, pill $width x $height dp"
    }

    // endregion
}
