package dev.luinbytes.dynamicisland.ui.app

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.R
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.geometry.MinuteClock
import dev.luinbytes.dynamicisland.overlay.IslandOverlay
import dev.luinbytes.dynamicisland.sources.DeviceSource
import dev.luinbytes.dynamicisland.sources.TestActivitySource
import dev.luinbytes.dynamicisland.sources.device.FocusLevel
import dev.luinbytes.dynamicisland.sources.device.FocusSession
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples
import java.util.Date
import kotlin.math.roundToLong

private val LiveLifecycles = setOf(IslandLifecycle.PENDING, IslandLifecycle.ACTIVE, IslandLifecycle.STALE)

private fun showTestActivity(notify: (String) -> Unit) {
    try {
        TestActivitySource.show()
    } catch (_: RuntimeException) {
        notify("Could not show the test activity. Try again.")
    }
}

private fun sendTestPopUp(notify: (String) -> Unit) {
    try {
        IslandStateEngine.postAlert(IslandSamples.testPopUp())
    } catch (_: RuntimeException) {
        notify("Could not send the test pop up. Try again.")
    }
}

@Composable
fun HomeScreen() {
    val settings = IslandSettingsStore.settings
    val snapshot = IslandStateEngine.snapshot
    val access = AppAccess.state
    val notify = LocalNotify.current
    val display = rememberThisDisplay()

    val hiddenIds = snapshot.hiddenIds
    val activities = remember(snapshot) {
        snapshot.sourcesById.values
            // The glance and the notifications are not activities, open or not.
            .filter { it.lifecycle in LiveLifecycles && it.content.title.isNotBlank() && it.content.glance == null && it.id != snapshot.notifications?.id }
            .sortedByDescending { it.priority }
    }

    ScreenList {
        item(key = "master") { MasterSwitch(settings) }
        item(key = "preview") {
            PhonePreview(display, snapshot, settings, Modifier.gutter().padding(top = 8.dp), interactive = true)
        }
        item(key = "attention") { Attention(settings, access) }
        item(key = "focus") { FocusSection(access, notify) }
        item(key = "try") {
            SectionTitle("Try it")
            TryIt(notify)
        }
        item(key = "in-island") {
            SectionTitle(
                "Currently in the Island",
                note = if (activities.isEmpty()) "Nothing right now. Play some music or start a timer in your clock app and it shows up here." else null,
            )
        }
        items(activities, key = { "activity:${it.id}" }) { source ->
            ActivityRow(source, hidden = source.id in hiddenIds, modifier = Modifier.animateItem())
        }
        if (hiddenIds.isNotEmpty()) {
            item(key = "restore") {
                ActionButton(
                    "Bring back hidden",
                    onClick = { IslandStateEngine.restoreHidden() },
                    modifier = Modifier.gutter().padding(top = 12.dp),
                    kind = ButtonKind.OUTLINE,
                )
            }
        }
    }
}

@Composable
private fun MasterSwitch(settings: IslandSettings) {
    val status = IslandOverlay.status
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(
                value = settings.enabled,
                role = Role.Switch,
                onValueChange = { on -> IslandSettingsStore.update { it.copy(enabled = on) } },
            )
            .padding(horizontal = Gutter, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text("Island", style = Type.Display, color = Ink.Text, modifier = Modifier.semantics { heading() })
            Row(
                Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(
                    when {
                        status.showing -> Ink.Good
                        settings.enabled -> Ink.Warn
                        else -> Ink.Muted
                    },
                )
                Text(
                    status.reason,
                    style = Type.Body,
                    color = Ink.Muted,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
        Switch(
            checked = settings.enabled,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Ink.OnTide,
                checkedTrackColor = Ink.Tide,
                checkedBorderColor = Ink.Tide,
                uncheckedThumbColor = Ink.Muted,
                uncheckedTrackColor = Ink.Surface,
                uncheckedBorderColor = Ink.Line,
            ),
        )
    }
}

/** Whatever is missing, as one-line fixes. Each jumps straight to the Android screen that fixes it. */
@Composable
private fun Attention(settings: IslandSettings, access: Access) {
    val actions = LocalAccessActions.current
    val needsListener = settings.mediaEnabled || settings.liveNotificationsEnabled ||
        settings.notificationAlertsEnabled || settings.callsEnabled

    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        if (!access.layerGranted(settings.layer)) {
            when (settings.layer) {
                IslandLayer.OVERLAY -> AttentionRow(
                    "Allow display over other apps",
                    "Island cannot appear until this is on.",
                    actions::openOverlay,
                )
                IslandLayer.ACCESSIBILITY -> AttentionRow(
                    "Turn on the Island system layer",
                    "Island cannot appear until this is on.",
                    actions::openAccessibility,
                )
            }
        }
        if (settings.layer == IslandLayer.OVERLAY && settings.notificationAlertsEnabled) {
            // Only the system layer sits above Android's own banners, so on Standard both show.
            AttentionRow(
                "Hide Android's own banners",
                "On Standard, Android's banners show over Island's pop ups. Tap to use the system layer.",
                { IslandSettingsStore.update { it.copy(layer = IslandLayer.ACCESSIBILITY) } },
            )
        }
        if (needsListener && !access.listener) {
            AttentionRow(
                "Allow notification access",
                "Needed for music, calls, live activities and pop ups.",
                actions::openListener,
            )
        }
    }
}

@Composable
private fun AttentionRow(title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = Gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(Ink.Warn)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = Type.Row, color = Ink.Text)
            Text(detail, style = Type.Small, color = Ink.Muted)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = Ink.Muted, modifier = Modifier.size(20.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TryIt(notify: (String) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().gutter(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Chip("Show a test activity", onClick = { showTestActivity(notify) })
        Chip("Send a test pop up", onClick = { sendTestPopUp(notify) })
    }
}

/**
 * Do Not Disturb for a set time, counted down in the Island. Android tells no app when the
 * user's own Do Not Disturb ends, so the one Island can count down is the one it turned on.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FocusSection(access: Access, notify: (String) -> Unit) {
    val actions = LocalAccessActions.current
    val context = LocalContext.current
    val shown = DeviceSource.focusShown
    val level = DeviceSource.focusLevel
    val othersOn = shown == null && level != null && level != FocusLevel.OFF
    SectionTitle(
        "Do Not Disturb",
        note = when {
            shown != null -> "On until ${DateFormat.getTimeFormat(context).format(Date(shown.endsAtMillis))}. " +
                "The Island counts it down and turns it off then."
            othersOn -> (if (DeviceSource.modesEra) "Do Not Disturb or a mode is on already. " else "Do Not Disturb is on already. ") +
                "Android does not tell other apps when it ends, so the Island counts down only one it turned on."
            else -> "Turn it on for a while. The Island counts it down and turns it off again."
        },
    )
    val press = { change: () -> Boolean ->
        if (!change()) notify("Android did not let Island change Do Not Disturb. Try again.")
    }
    when {
        !access.doNotDisturb -> InlineNote("Needs Do Not Disturb access", onClick = actions::openDoNotDisturbAccess)
        shown != null -> FlowRow(
            Modifier.fillMaxWidth().gutter(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip("+30 min", onClick = { press(DeviceSource::extendFocus) })
            Chip("End now", onClick = { press(DeviceSource::endFocusNow) })
        }
        !othersOn -> {
            var minutes by rememberSaveable { mutableLongStateOf(FocusSession.USUAL_MIN) }
            TuneRow(
                "For",
                minutes.toFloat(),
                FocusSession.STEP_MIN.toFloat()..FocusSession.LONGEST_MIN.toFloat(),
                step = FocusSession.STEP_MIN.toFloat(),
                default = FocusSession.USUAL_MIN.toFloat(),
                valueText = MinuteClock.words(minutes),
                onChange = { minutes = it.roundToLong() },
            )
            ActionButton(
                "Turn on",
                onClick = { press { DeviceSource.startFocus(minutes) } },
                modifier = Modifier.gutter().padding(top = 4.dp).semantics { contentDescription = "Turn on Do Not Disturb for ${MinuteClock.words(minutes)}" },
                kind = ButtonKind.OUTLINE,
            )
        }
    }
}

@Composable
private fun ActivityRow(source: IslandSource, hidden: Boolean, modifier: Modifier = Modifier) {
    val content = source.content
    val detail = listOfNotNull(content.appLabel, content.subtitle).filter { it.isNotBlank() }.joinToString(", ")
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = Gutter, end = Gutter - 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(if (hidden) Ink.Line else Color(content.accent))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(content.title, style = Type.Row, color = if (hidden) Ink.Muted else Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = if (hidden) "Hidden from the Island" else detail
            if (line.isNotEmpty()) {
                Text(line, style = Type.Small, color = Ink.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        ActionButton(
            if (hidden) "Show" else "Hide",
            onClick = { IslandStateEngine.setHidden(source.id, !hidden) },
            kind = ButtonKind.QUIET,
            modifier = Modifier.semantics {
                contentDescription = if (hidden) "Show ${content.title} in the Island" else "Hide ${content.title} from the Island"
            },
        )
    }
}
