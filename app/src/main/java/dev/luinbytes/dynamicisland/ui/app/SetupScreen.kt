package dev.luinbytes.dynamicisland.ui.app

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.ReportShare
import dev.luinbytes.dynamicisland.core.ReportUpload
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.overlay.IslandKeepAliveService
import dev.luinbytes.dynamicisland.overlay.IslandOverlay
import dev.luinbytes.dynamicisland.sources.ScreenshotSource

/**
 * What Android needs to allow, and what keeps Island running.
 *
 * @param onOpen opens one of the pages listed under Help
 */
@Composable
fun SetupScreen(onOpen: (SettingsPage) -> Unit) {
    val settings = IslandSettingsStore.settings
    val access = AppAccess.state
    val stuck = AppAccess.stuck
    val systemLayer = settings.layer == IslandLayer.ACCESSIBILITY

    ScreenList {
        item(key = "title") { ScreenTitle("Setup") }

        item(key = "layer") {
            SectionTitle(Setting.LAYER.title, topGap = 0.dp)
            LayerChoice(
                selected = settings.layer,
                onSelect = { layer -> IslandSettingsStore.update { it.copy(layer = layer) } },
                modifier = Modifier.gutter(),
            )
        }

        item(key = "needed") {
            SectionTitle("Permissions it needs")
            if (systemLayer) SystemLayerRow(settings, access, stuck) else OverlayRow(settings, access, stuck)
            ListenerRow(access, stuck)
        }

        item(key = "optional") {
            SectionTitle("Optional permissions")
            CalendarAccessRow(settings, access)
            PhotosAccessRow(access.photos, settings.screenshotShelf)
            DoNotDisturbRow(access)
            if (systemLayer) OverlayRow(settings, access, stuck) else SystemLayerRow(settings, access, stuck)
        }

        item(key = "running") {
            SectionTitle("Keeping it running")
            KeepRunningRows(settings, access)
        }

        item(key = "help") {
            SectionTitle(PageGroup.HELP.title)
            PageRows(PageGroup.HELP, settings, onOpen)
        }
    }
}

@Composable
private fun OverlayRow(settings: IslandSettings, access: Access, stuck: SpecialAccess?) {
    val actions = LocalAccessActions.current
    AccessRow(
        title = "Display over other apps",
        detail = "Lets the Standard layer draw the Island on top of other apps.",
        state = onOff(access.overlay),
        ok = access.overlay.takeIf { it || settings.layer == IslandLayer.OVERLAY },
        button = if (access.overlay) "Review" else "Allow",
        onClick = actions::openOverlay,
    )
    if (stuck == SpecialAccess.OVERLAY) RestrictedHint(Modifier.gutter().padding(bottom = 12.dp))
}

@Composable
private fun SystemLayerRow(settings: IslandSettings, access: Access, stuck: SpecialAccess?) {
    val actions = LocalAccessActions.current
    AccessRow(
        title = "Island system layer",
        detail = "An accessibility service that lets the System layer draw above the status bar and on the lock screen. " +
            "It sees which windows are open, to step aside for Android's notification shade. " +
            "It does not read what is on your screen or what you type.",
        state = onOff(access.accessibility),
        ok = access.accessibility.takeIf { it || settings.layer == IslandLayer.ACCESSIBILITY },
        button = if (access.accessibility) "Review" else "Turn on",
        onClick = actions::openAccessibility,
    )
    if (stuck == SpecialAccess.ACCESSIBILITY) RestrictedHint(Modifier.gutter().padding(bottom = 12.dp))
}

@Composable
private fun ListenerRow(access: Access, stuck: SpecialAccess?) {
    val actions = LocalAccessActions.current
    AccessRow(
        title = "Notification access",
        detail = "Powers music, calls, live activities and pop ups.",
        state = when {
            !access.listener -> "Off"
            IslandRuntime.listenerConnected -> "On"
            else -> "On, connecting"
        },
        ok = access.listener,
        button = if (access.listener) "Review" else "Allow",
        onClick = actions::openListener,
    )
    if (stuck == SpecialAccess.LISTENER) RestrictedHint(Modifier.gutter().padding(bottom = 12.dp))
}

@Composable
private fun CalendarAccessRow(settings: IslandSettings, access: Access) {
    val actions = LocalAccessActions.current
    // Once turned down, Android shows its prompt no more: the Settings app is the way left.
    var calendarRefused by rememberSaveable { mutableStateOf(false) }
    val askCalendar = rememberCalendarAsk(onRefused = { calendarRefused = true })
    val calendarInSettings = access.calendar || calendarRefused
    AccessRow(
        title = "Calendar",
        detail = "Lets Next up show your next event for the 15 minutes before it starts. " +
            "Island only reads your calendar, and never changes it.",
        state = onOff(access.calendar),
        ok = access.calendar.takeIf { it || settings.nextUp },
        button = if (calendarInSettings) "Review" else "Allow",
        onClick = if (calendarInSettings) actions::openAppInfo else askCalendar,
    )
}

@Composable
private fun DoNotDisturbRow(access: Access) {
    val actions = LocalAccessActions.current
    AccessRow(
        title = "Do Not Disturb access",
        detail = "Lets Island turn on Do Not Disturb for a set time from the Home tab, count it down " +
            "and turn it off again. Android gives it to every app with notification access.",
        state = onOff(access.doNotDisturb),
        ok = access.doNotDisturb.takeIf { it },
        button = if (access.doNotDisturb) "Review" else "Allow",
        onClick = actions::openDoNotDisturbAccess,
    )
}

@Composable
private fun KeepRunningRows(settings: IslandSettings, access: Access) {
    val actions = LocalAccessActions.current
    AccessRow(
        title = Setting.BATTERY_OPTIMISATION.title,
        detail = "If the Island vanishes after a while, find Island in this list and choose not to optimise it.",
        state = if (access.batteryUnrestricted) "Not restricted" else "Android may pause Island to save battery",
        ok = access.batteryUnrestricted.takeIf { it },
        button = "Open list",
        onClick = actions::openBatteryOptimisation,
    )
    SwitchRow(
        Setting.KEEP_RUNNING.title,
        settings.persistentService,
        actions::setKeepRunning,
        description = "Shows a small permanent notification so battery savers leave Island alone. " +
            "If Island still stops, choose not to optimise it under Battery optimisation above.",
        footer = when {
            !settings.persistentService -> null
            !access.notifications -> {
                {
                    InlineNote(
                        "Android is not allowing notifications from Island, so this notification is hidden. " +
                            "Island still keeps running.",
                        onClick = actions::openAppNotifications,
                    )
                }
            }
            settings.enabled && !IslandKeepAliveService.running -> {
                {
                    InlineNote(
                        "Android has not let this start yet. Open Island again, or choose not to optimise it " +
                            "under Battery optimisation above.",
                    )
                }
            }
            else -> null
        },
    )
}

/** How Island is doing, and the report to send when something is wrong. */
@Composable
internal fun DiagnosticsPage(settings: IslandSettings, header: @Composable () -> Unit) {
    val context = LocalContext.current
    val access = AppAccess.state
    val display = rememberThisDisplay()
    val overlayStatus = IslandOverlay.status
    val listenerConnected = IslandRuntime.listenerConnected
    val keepAliveRunning = IslandKeepAliveService.running
    val report = ReportUpload.state

    // Adapter diagnostics are plain values, so re-read them whenever something they report on moves.
    val snapshotVersion = IslandStateEngine.snapshot.version
    val adapterLines = remember(AppAccess.generation, snapshotVersion, listenerConnected, settings) {
        IslandRuntime.diagnostics()
    }
    // The display itself, whatever the placement: a corner camera is still there under Centre.
    val cutout = remember(display) { IslandGeometry.classify(display) }

    ScreenList {
        item(key = "diagnostics") {
            header()
            DiagnosticRow(DiagnosticLine("Island", overlayStatus.reason, overlayStatus.showing.takeIf { settings.enabled }))
            if (overlayStatus.geometry.isNotBlank()) DiagnosticRow(DiagnosticLine("Position", overlayStatus.geometry))
            DiagnosticRow(DiagnosticLine("Drawn with", layerName(settings.layer), access.layerGranted(settings.layer)))
            DiagnosticRow(DiagnosticLine("Camera cutout", describeCutout(cutout)))
            if (settings.enabled && settings.persistentService) {
                DiagnosticRow(
                    DiagnosticLine(
                        "Background",
                        if (keepAliveRunning) "Kept running" else "Android has not let it start yet",
                        keepAliveRunning,
                    ),
                )
            }
            DiagnosticRow(
                DiagnosticLine(
                    "Screen",
                    "${display.widthPx} x ${display.heightPx}, ${"%.2f".format(java.util.Locale.US, display.density)}x, " +
                        "status bar ${display.statusBarHeightPx} px",
                ),
            )
            DiagnosticRow(
                DiagnosticLine(
                    "Notifications",
                    when {
                        !access.listener -> "No access"
                        listenerConnected -> "Connected"
                        else -> "Allowed, not connected yet"
                    },
                    access.listener && listenerConnected,
                ),
            )
            for (line in adapterLines) DiagnosticRow(line)
            DiagnosticRow(DiagnosticLine("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"))
        }

        item(key = "debug-report") {
            val uploading = report == ReportShare.Uploading
            Column(Modifier.gutter().padding(top = 12.dp)) {
                ActionButton(
                    when (report) {
                        ReportShare.Uploading -> "Uploading…"
                        is ReportShare.Linked -> "Link copied. It expires in an hour"
                        is ReportShare.UploadFailed -> "Upload failed (${report.summary.take(80)}). Try again"
                        ReportShare.Idle, ReportShare.Copied, ReportShare.CopyFailed -> Setting.DEBUG_REPORT.title
                    },
                    onClick = { ReportUpload.share(context) },
                    kind = ButtonKind.OUTLINE,
                    enabled = !uploading,
                )
                (report as? ReportShare.Linked)?.let { linked ->
                    Text(linked.url, style = Type.Small, color = Ink.Text, modifier = Modifier.padding(top = 8.dp))
                }
                (report as? ReportShare.UploadFailed)?.takeIf { it.reason != it.summary }?.let { failed ->
                    Text(failed.reason, style = Type.Small, color = Ink.Text, modifier = Modifier.padding(top = 8.dp))
                }
                ActionButton(
                    when (report) {
                        ReportShare.Copied -> "Full report copied"
                        ReportShare.CopyFailed -> "Could not copy. Try again"
                        ReportShare.Idle, ReportShare.Uploading, is ReportShare.Linked, is ReportShare.UploadFailed ->
                            "Copy full report instead"
                    },
                    onClick = { ReportUpload.copy(context) },
                    modifier = Modifier.padding(top = 4.dp),
                    kind = ButtonKind.QUIET,
                    enabled = !uploading,
                )
                Text(
                    "Uploads the report to Litterbox, or to tmpfiles.org if that fails, and copies the link. The file " +
                        "is deleted after an hour, and anyone you give the link to can read it until then. The report " +
                        "holds Island's settings, the checks above and a log of recent decisions. It names apps but " +
                        "never includes what a notification says.",
                    style = Type.Small,
                    color = Ink.Muted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/** The version, and what leaves the phone. */
@Composable
internal fun AboutRows() {
    val context = LocalContext.current
    val version = remember { IslandLog.versionName(context) }
    SectionTitle(if (version.isNotEmpty()) "Island $version" else "Island", topGap = 8.dp)
    Column(Modifier.gutter()) {
        for (fact in PrivacyFacts) {
            Row(Modifier.padding(vertical = 6.dp)) {
                StatusDot(Ink.Tide, Modifier.padding(top = 8.dp))
                Text(fact, style = Type.Body, color = Ink.Muted, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}

private val PrivacyFacts = listOf(
    "Island goes online only when you tap Share debug report. It sends that report, which never holds " +
        "what a notification says, to Litterbox, or to tmpfiles.org if that fails. Both delete it after an hour.",
    "Nothing else leaves your phone. There are no accounts, ads or analytics.",
    "What your notifications say is kept in memory only while it is shown, and never saved.",
)

/**
 * Seeing the phone's photos, for the screenshot shelf only. Asked for here or from the shelf's
 * switch, never at setup, and granting it from here switches the shelf on. Not offered before
 * Android 10, where the shelf does not work.
 */
@Composable
private fun PhotosAccessRow(permitted: Boolean, shelfOn: Boolean) {
    if (!ScreenshotSource.supported) return
    val actions = LocalAccessActions.current
    // Once turned down, Android shows its prompt no more: the Settings app is the way left.
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberPhotosAsk(onRefused = { refused = true })
    val inSettings = permitted || refused
    AccessRow(
        title = "Photos",
        detail = "Lets Screenshots, under Phone alerts, show a screenshot you just took. " +
            "Choose to allow all photos: Island looks only at new screenshots, and never changes or sends a picture.",
        state = onOff(permitted),
        ok = permitted.takeIf { it || shelfOn },
        button = if (inSettings) "Review" else "Allow",
        onClick = if (inSettings) actions::openAppInfo else ask,
    )
}

/**
 * One Android permission: what it is for, where it stands, and the way to change it.
 * [ok] null means its state does not matter right now, so it is not flagged.
 */
@Composable
private fun AccessRow(title: String, detail: String, state: String, ok: Boolean?, button: String, onClick: () -> Unit) {
    val tone = when (ok) {
        true -> Ink.Good
        false -> Ink.Warn
        null -> Ink.Muted
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = Gutter, end = Gutter, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = Type.Row, color = Ink.Text)
            Text(detail, style = Type.Small, color = Ink.Muted, modifier = Modifier.padding(top = 2.dp))
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusDot(tone)
                Text(state, style = Type.Small, color = tone, modifier = Modifier.padding(start = 8.dp))
            }
        }
        ActionButton(
            button,
            onClick = onClick,
            kind = ButtonKind.OUTLINE,
            modifier = Modifier.semantics { contentDescription = "$button, $title" },
        )
    }
}

@Composable
private fun DiagnosticRow(line: DiagnosticLine) {
    val tone: Color = when (line.ok) {
        true -> Ink.Good
        false -> Ink.Warn
        null -> Ink.Line
    }
    Row(
        Modifier
            .fillMaxWidth()
            .gutter()
            .padding(vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.Top,
    ) {
        StatusDot(tone, Modifier.padding(top = 7.dp))
        Text(line.label, style = Type.Small, color = Ink.Muted, modifier = Modifier.padding(start = 12.dp).weight(0.42f))
        Text(line.value, style = Type.Small, color = Ink.Text, modifier = Modifier.padding(start = 12.dp).weight(0.58f))
    }
}
