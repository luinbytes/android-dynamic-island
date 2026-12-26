package dev.luinbytes.dynamicisland.statusbar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.WindowManager
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.overlay.WindowHost
import dev.luinbytes.dynamicisland.overlay.WindowOps

/**
 * "Replace the status bar": hides the phone's own clock and icons through [StatusBarControl] and
 * draws Island's in their place, around the Island.
 *
 * The bar's window is always on "display over other apps", also while the Island is on the system
 * layer. That layer lies under the phone's status bar and shade, so the shade covers Island's bar
 * as it covers the phone's own, and touches on the bar go to the phone: a pull down opens the
 * shade as ever.
 *
 * Island's bar appears only after Android confirms that the phone's is hidden, and goes before
 * the phone's is asked back, so there are never two. Main thread only.
 */
@SuppressLint("StaticFieldLeak")
internal object StatusBarReplacement {
    /** Android 12 is the first that tells an app the mobile network's kind and the window manager's icon colour. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private var host: WindowHost? = null
    private var view: StatusBarView? = null
    private var rect = Rect()
    private var place: BarPlace? = null

    /** [onChange] asks for another call to [sync]. */
    fun start(context: Context, onChange: () -> Unit) {
        if (supported) StatusBarControl.start(context, onChange)
    }

    /** What the world looks like in one pass of the overlay. */
    class Pass(
        /** The overlay layer, or null while Island may not draw there. */
        val host: WindowHost?,
        val enabled: Boolean,
        val screenOn: Boolean,
        val locked: Boolean,
        val barHidden: Boolean,
        val display: DisplaySpec,
        /** What the Island draws, or null when it draws nothing. */
        val island: IslandLayout?,
    )

    fun sync(context: Context, pass: Pass) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val on = pass.enabled && IslandSettingsStore.settings.replaceStatusBar && pass.host != null
        if (!on) {
            removeWindow()
            StatusBarControl.release()
            StatusBarSource.stop()
            return
        }
        StatusBarSource.start(context, ::draw)
        val replaces = StatusBarRule.replaces(
            on = true,
            available = StatusBarControl.available,
            screenOn = pass.screenOn,
            locked = pass.locked,
            landscape = pass.display.isLandscape,
            barHidden = pass.barHidden,
        )
        if (!replaces) removeWindow()
        StatusBarControl.setHidden(replaces)
        if (!replaces || !StatusBarControl.hidden) {
            removeWindow()
            return
        }
        place = placeOn(pass.display, pass.island)
        showWindow(pass.host, pass.display)
        draw()
    }

    /** Where the bar's content goes on [display] with [island] on it. */
    fun placeOn(display: DisplaySpec, island: IslandLayout?): BarPlace {
        val height = display.statusBarHeightPx.toFloat()
        val shown = island?.takeIf { it.visible }
        val camera = display.cutoutPathBounds?.let(::listOf) ?: display.cutouts
        val topCamera = camera.firstOrNull { !it.isEmpty && it.top < height }
        return BarPlace(
            widthPx = display.widthPx.toFloat(),
            heightPx = height,
            // In line with a punch hole; a notch joined to the edge has no middle worth following.
            centerYPx = topCamera?.takeIf { it.top > 0f }?.centerY ?: (height / 2f),
            obstacles = camera + listOfNotNull(shown?.pill) + shown?.bubbles.orEmpty(),
            dot = IslandGeometry.privacyDot(display),
            density = display.density,
        )
    }

    private fun showWindow(host: WindowHost, display: DisplaySpec) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val wanted = Rect(0, 0, display.widthPx, display.statusBarHeightPx)
        if (view != null && (this.host !== host || rect != wanted)) removeWindow()
        if (view != null || wanted.isEmpty) return
        val created = StatusBarView(host.context)
        val params = WindowOps.baseParams(
            host,
            wanted,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        )
        params.title = "Island status bar"
        val added = WindowOps.add(host, created, params)
        IslandLog.log("statusbar", "window added=$added rect=${wanted.toShortString()}")
        if (!added) {
            // No bar of either kind would be worse than the phone's own.
            StatusBarControl.setHidden(false)
            return
        }
        this.host = host
        rect = wanted
        view = created
    }

    private fun removeWindow() {
        val current = view ?: return
        host?.let { WindowOps.remove(it, current) }
        IslandLog.log("statusbar", "window removed")
        view = null
        host = null
    }

    private fun draw() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        view?.show(StatusBarSource.facts, place ?: return, StatusBarControl.darkIcons)
    }

    // region From the notification listener

    fun onListener(service: NotificationListenerService?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) StatusBarSource.onListener(service)
    }

    fun onPosted(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) StatusBarSource.onPosted(sbn, ranking)
    }

    fun onRemoved(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) StatusBarSource.onRemoved(sbn.key, ranking)
    }

    fun onRanking(ranking: NotificationListenerService.RankingMap) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) StatusBarSource.onRanking(ranking)
    }

    // endregion

    fun diagnostics(): List<DiagnosticLine> {
        if (!supported || !IslandSettingsStore.settings.replaceStatusBar) return emptyList()
        val failure = StatusBarControl.failure
        val value = when {
            view != null -> "Drawn by Island, ${if (StatusBarControl.darkIcons) "dark" else "light"} icons"
            failure != null -> "The phone's own. Hiding it failed: $failure"
            StatusBarControl.available -> "The phone's own for now"
            StatusBarControl.shizuku == ShizukuState.NOT_ALLOWED -> "The phone's own. Shizuku does not allow Island"
            else -> "The phone's own. Shizuku is not running"
        }
        return listOf(DiagnosticLine("Status bar", value, view != null || (failure == null && StatusBarControl.available)))
    }
}
