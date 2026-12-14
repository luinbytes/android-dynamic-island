package dev.luinbytes.dynamicisland.ui.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.R
import dev.luinbytes.dynamicisland.TimerSnapshot
import dev.luinbytes.dynamicisland.TimerState
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.overlay.IslandOverlay
import dev.luinbytes.dynamicisland.sources.TimerSource
import kotlinx.coroutines.delay

private val PresetMinutes = listOf(1, 3, 5, 10, 15, 30)

/** Items above the timer list. The deep link scroll counts on this, so keep it in step with the list. */
private const val ITEMS_BEFORE_TIMERS = 5

private val LiveLifecycles = setOf(IslandLifecycle.PENDING, IslandLifecycle.ACTIVE, IslandLifecycle.STALE)

private fun startTimer(durationMillis: Long, label: String, notify: (String) -> Unit): Boolean = try {
    TimerSource.startTimer(durationMillis, label)
    true
} catch (_: RuntimeException) {
    notify("Could not start that timer. Try again.")
    false
}

private fun sendTestPopUp(notify: (String) -> Unit) {
    try {
        IslandStateEngine.postAlert(
            IslandAlert(
                id = "app:test-pop-up",
                content = IslandContent(
                    template = IslandTemplate.STATUS,
                    icon = IslandIcon.Glyph(IslandGlyph.BELL),
                    accent = IslandPalette.INFO,
                    title = "Test pop up",
                    subtitle = "This is how new alerts appear",
                ),
                durationMillis = 4_000L,
                haptic = IslandHaptic.LIGHT,
            ),
        )
    } catch (_: RuntimeException) {
        notify("Could not send the test pop up. Try again.")
    }
}

@Composable
fun HomeScreen(timerLink: String?, onTimerLinkShown: () -> Unit) {
    val settings = IslandSettingsStore.settings
    val snapshot = IslandStateEngine.snapshot
    val timers = TimerSource.timers
    val access = AppAccess.state
    val notify = LocalNotify.current
    val display = rememberThisDisplay()
    val listState = rememberLazyListState()

    // The engine's hidden set is not observable on its own; it only changes together with a snapshot.
    val hiddenIds = remember(snapshot) { IslandStateEngine.hiddenSourceIds }
    val activities = remember(snapshot) {
        snapshot.sourcesById.values
            .filter { it.lifecycle in LiveLifecycles && it.content.title.isNotBlank() }
            .sortedByDescending { it.priority }
    }

    var highlighted by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(timerLink, timers.any { it.id == timerLink }) {
        val id = timerLink ?: return@LaunchedEffect
        val index = timers.indexOfFirst { it.id == id }
        if (index < 0) {
            // The timer may already be gone, or not loaded yet. Give it a moment, then let go.
            delay(1_500L)
            onTimerLinkShown()
            return@LaunchedEffect
        }
        highlighted = id
        listState.animateScrollToItem(ITEMS_BEFORE_TIMERS + index)
        delay(2_800L)
        highlighted = null
        onTimerLinkShown()
    }

    ScreenList(state = listState) {
        item(key = "master") { MasterSwitch(settings) }
        item(key = "preview") {
            PhonePreview(display, snapshot, settings, Modifier.gutter().padding(top = 8.dp), interactive = true)
        }
        item(key = "attention") { Attention(settings, access) }
        item(key = "try") {
            SectionTitle("Try it")
            TryIt(notify)
        }
        item(key = "new-timer") {
            SectionTitle("Timers")
            NewTimer(notify)
        }
        items(timers, key = { "timer:${it.id}" }) { timer ->
            TimerRow(timer, highlighted = timer.id == highlighted, modifier = Modifier.animateItem())
        }
        item(key = "in-island") {
            SectionTitle(
                "Currently in the Island",
                note = if (activities.isEmpty()) "Nothing right now. Start a timer or play some music and it shows up here." else null,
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
    val alarmState = TimerSource.alarmState
    val needsListener = settings.mediaEnabled || settings.liveNotificationsEnabled ||
        settings.notificationAlertsEnabled || settings.callsEnabled
    val timerAlertsOn = access.notifications && alarmState?.alertsEnabled == true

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
        if (needsListener && !access.listener) {
            AttentionRow(
                "Allow notification access",
                "Needed for music, calls, live activities and pop ups.",
                actions::openListener,
            )
        }
        if (!timerAlertsOn) {
            AttentionRow(
                "Turn on timer alerts",
                "A notification with sound when a timer ends.",
            ) { actions.setTimerAlerts(true) }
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
        Chip("Start a 1 minute timer", onClick = { startTimer(60_000L, "Timer", notify) })
        Chip("Send a test pop up", onClick = { sendTestPopUp(notify) })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewTimer(notify: (String) -> Unit) {
    var custom by rememberSaveable { mutableStateOf(false) }
    FlowRow(
        Modifier.fillMaxWidth().gutter(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (minutes in PresetMinutes) {
            Chip("$minutes min", onClick = { startTimer(minutes * 60_000L, "Timer", notify) })
        }
        Chip("Custom", onClick = { custom = !custom }, selected = custom)
    }
    AnimatedVisibility(visible = custom) {
        CustomTimer(notify, onStarted = { custom = false })
    }
}

private fun digits(raw: String, max: Int): String {
    val clean = raw.filter(Char::isDigit).take(2)
    val value = clean.toIntOrNull() ?: return ""
    return if (value > max) max.toString() else clean
}

@Composable
private fun CustomTimer(notify: (String) -> Unit, onStarted: () -> Unit) {
    var hours by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableStateOf("5") }
    var seconds by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val totalMillis = ((hours.toIntOrNull() ?: 0) * 3_600L + (minutes.toIntOrNull() ?: 0) * 60L + (seconds.toIntOrNull() ?: 0)) * 1_000L

    fun start() {
        if (totalMillis <= 0L) return
        if (startTimer(totalMillis, name.trim().ifEmpty { "Timer" }, notify)) {
            focus.clearFocus()
            name = ""
            onStarted()
        }
    }

    Panel(Modifier.gutter().padding(top = 14.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                DurationField("Hours", "hr", hours, max = 23, onChange = { hours = it })
                DurationField("Minutes", "min", minutes, max = 59, onChange = { minutes = it })
                DurationField("Seconds", "sec", seconds, max = 59, onChange = { seconds = it })
            }
            BasicTextField(
                value = name,
                onValueChange = { name = it.take(40).replace("\n", " ") },
                singleLine = true,
                textStyle = Type.Row.copy(color = Ink.Text),
                cursorBrush = SolidColor(Ink.Tide),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .padding(top = 12.dp)
                    .semantics { contentDescription = "Timer name, optional" },
                decorationBox = { field ->
                    Column {
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                            if (name.isEmpty()) Text("Name, if you like", style = Type.Row, color = Ink.Muted)
                            field()
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.Line))
                    }
                },
            )
            ActionButton(
                if (totalMillis > 0L) "Start ${TimerSource.formatDuration(totalMillis)}" else "Set a duration",
                onClick = ::start,
                enabled = totalMillis > 0L,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 16.dp),
            )
        }
    }
}

@Composable
private fun DurationField(label: String, unit: String, value: String, max: Int, onChange: (String) -> Unit) {
    val number = value.toIntOrNull() ?: 0
    val numerals = Type.Numerals.copy(fontSize = cappedSp(40f), lineHeight = cappedSp(46f))
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        BasicTextField(
            value = value,
            onValueChange = { onChange(digits(it, max)) },
            singleLine = true,
            textStyle = numerals.copy(color = Ink.Text, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(Ink.Tide),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            modifier = Modifier.size(width = 88.dp, height = 60.dp).semantics { contentDescription = label },
            decorationBox = { field ->
                Box(contentAlignment = Alignment.Center) {
                    if (value.isEmpty()) {
                        Text("0", style = numerals, color = Ink.Line)
                    }
                    field()
                }
            },
        )
        Text(unit, style = Type.Small, color = Ink.Muted, modifier = Modifier.clearAndSetSemantics { })
        Row {
            IconAction(
                R.drawable.ic_remove,
                "One less ${label.lowercase().removeSuffix("s")}",
                onClick = { onChange((number - 1).coerceAtLeast(0).takeIf { it > 0 }?.toString().orEmpty()) },
                enabled = number > 0,
            )
            IconAction(
                R.drawable.ic_add,
                "One more ${label.lowercase().removeSuffix("s")}",
                onClick = { onChange((number + 1).coerceAtMost(max).toString()) },
                enabled = number < max,
            )
        }
    }
}

@Composable
private fun TimerRow(timer: TimerSnapshot, highlighted: Boolean, modifier: Modifier = Modifier) {
    val notify = LocalNotify.current
    val name = TimerSource.displayName(timer)
    val remaining = TimerSource.formatDuration(timer.remainingMillis)
    val stateText = when (timer.state) {
        TimerState.RUNNING -> "of ${TimerSource.formatDuration(timer.durationMillis)}"
        TimerState.PAUSED -> "Paused"
        TimerState.FINISHED -> "Finished"
    }
    val fraction = (1f - timer.remainingMillis.toFloat() / timer.durationMillis.coerceAtLeast(1L)).coerceIn(0f, 1f)
    val wash by animateColorAsState(if (highlighted) Ink.Tide.copy(alpha = 0.14f) else Color.Transparent, tween(400), label = "timer highlight")
    val outline by animateColorAsState(if (highlighted) Ink.Tide else Color.Transparent, tween(400), label = "timer outline")
    val shape = RoundedCornerShape(24.dp)

    fun act(done: Boolean) {
        if (!done) notify("That timer has already changed.")
    }

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Gutter - 12.dp, vertical = 4.dp)
            .clip(shape)
            .background(wash)
            .border(1.dp, outline, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).clearAndSetSemantics {
                    contentDescription = "$name, $remaining left"
                    stateDescription = stateText
                },
            ) {
                Text(name, style = Type.Row, color = Ink.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    remaining,
                    style = Type.Numerals.copy(fontSize = cappedSp(52f), lineHeight = cappedSp(56f)),
                    color = if (timer.state == TimerState.FINISHED) Ink.Good else Ink.Text,
                    maxLines = 1,
                )
            }
            when (timer.state) {
                TimerState.RUNNING -> IconAction(R.drawable.ic_pause, "Pause $name", onClick = { act(guard { TimerSource.pause(timer.id) }) }, filled = true)
                TimerState.PAUSED -> IconAction(R.drawable.ic_play, "Resume $name", onClick = { act(guard { TimerSource.resume(timer.id) }) }, filled = true, tint = Ink.Tide)
                TimerState.FINISHED -> Unit
            }
            GapW(8.dp)
            IconAction(
                R.drawable.ic_close,
                if (timer.state == TimerState.FINISHED) "Dismiss $name" else "Cancel $name",
                onClick = { act(guard { TimerSource.cancel(timer.id) }) },
                filled = true,
            )
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(Ink.Line)) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .height(3.dp)
                        .background(if (timer.state == TimerState.PAUSED) Ink.Muted else Ink.Text, CircleShape),
                )
            }
            Text(
                stateText,
                style = Type.Small.copy(fontFeatureSettings = "tnum"),
                color = Ink.Muted,
                modifier = Modifier.padding(start = 12.dp).clearAndSetSemantics { },
            )
        }
    }
}

private inline fun guard(block: () -> Boolean): Boolean = try {
    block()
} catch (_: RuntimeException) {
    false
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
