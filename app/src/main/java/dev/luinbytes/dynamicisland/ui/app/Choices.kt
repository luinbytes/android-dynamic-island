package dev.luinbytes.dynamicisland.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.R
import kotlinx.coroutines.launch

/** One line of a drop down where one line is picked. */
class Choice<T>(val value: T, val title: String, val description: String? = null)

/** One line of a drop down where any number may be on. */
class Tick(
    val title: String,
    val on: Boolean,
    val description: String? = null,
    /** False while it does nothing, because it needs another one that is off. */
    val enabled: Boolean = true,
    val set: (Boolean) -> Unit,
)

/** What a closed drop down of [ticks] says: the first two that are on, and how many more. */
internal fun ticked(ticks: List<Tick>): String {
    val on = ticks.filter { it.on && it.enabled }.map { it.title }
    return when {
        on.isEmpty() -> "None"
        on.size == ticks.size && on.size > 2 -> "All ${on.size}"
        on.size > 2 -> "${on[0]}, ${on[1]} +${on.size - 2}"
        else -> on.joinToString(", ")
    }
}

/** A drop down: the setting, what it is set to, and a sheet with every choice and what it does. */
@Composable
fun <T> ChoiceRow(
    title: String,
    choices: List<Choice<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    DropDownRow(title, choices.firstOrNull { it.value == selected }?.title.orEmpty(), { open = true }, modifier, leading = leading)
    if (open) ChoiceSheet(title, choices, selected, onSelect, onClosed = { open = false })
}

/** The same drop down as a small pill, for what is picked in passing. [label] is what it is for, spoken. */
@Composable
fun <T> ChoiceChip(label: String, choices: List<Choice<T>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val value = choices.firstOrNull { it.value == selected }?.title.orEmpty()
    Row(
        modifier
            .clip(CircleShape)
            .background(Ink.Surface)
            .border(1.dp, Ink.Line, CircleShape)
            .clickable(role = Role.DropdownList) { open = true }
            .semantics { contentDescription = "$label, $value" }
            .defaultMinSize(minHeight = 48.dp)
            .padding(start = 18.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(value, style = Type.Label, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        DownArrow(Modifier.padding(start = 6.dp))
    }
    if (open) ChoiceSheet(label, choices, selected, onSelect, onClosed = { open = false })
}

/** A drop down where any number of lines may be on. It stays open while they are switched. */
@Composable
fun TickRow(
    title: String,
    ticks: List<Tick>,
    modifier: Modifier = Modifier,
    note: String? = null,
    enabled: Boolean = true,
    footer: (@Composable () -> Unit)? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        DropDownRow(title, ticked(ticks), { open = true }, enabled = enabled)
        footer?.invoke()
    }
    if (open && enabled) {
        Sheet(
            title,
            onClosed = { open = false },
            note = note,
            actions = {
                ActionButton("All", onClick = { ticks.forEach { it.set(true) } }, kind = ButtonKind.QUIET)
                ActionButton("None", onClick = { ticks.forEach { it.set(false) } }, kind = ButtonKind.QUIET)
            },
        ) {
            for (tick in ticks) {
                val on = tick.on && tick.enabled
                SheetLine(
                    tick.title,
                    tick.description,
                    tick.enabled,
                    Modifier.toggleable(value = on, enabled = tick.enabled, role = Role.Checkbox, onValueChange = tick.set),
                ) { TickBox(on) }
            }
        }
    }
}

@Composable
private fun DropDownRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.DropdownList, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = Gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) Box(Modifier.padding(end = 14.dp)) { leading() }
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = Type.Row, color = if (enabled) Ink.Text else Ink.Muted)
            Text(value, style = Type.Small, color = if (enabled) Ink.Tide else Ink.Muted, modifier = Modifier.padding(top = 2.dp))
        }
        DownArrow()
    }
}

@Composable
private fun DownArrow(modifier: Modifier = Modifier) =
    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, tint = Ink.Muted, modifier = modifier.size(20.dp))

@Composable
private fun <T> ChoiceSheet(title: String, choices: List<Choice<T>>, selected: T, onSelect: (T) -> Unit, onClosed: () -> Unit) {
    Sheet(title, onClosed, listModifier = Modifier.selectableGroup()) { close ->
        for (choice in choices) {
            val on = choice.value == selected
            SheetLine(
                choice.title,
                choice.description,
                enabled = true,
                Modifier.selectable(selected = on, role = Role.RadioButton) {
                    onSelect(choice.value)
                    close()
                },
            ) { RadioDot(on) }
        }
    }
}

/** The sheet of a drop down. Its content gets a way to close it that lets it slide out first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(
    title: String,
    onClosed: () -> Unit,
    listModifier: Modifier = Modifier,
    note: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = onClosed,
        sheetState = state,
        containerColor = Ink.Raised,
        contentColor = Ink.Text,
        scrimColor = Color.Black.copy(alpha = 0.7f),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter - 12.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Type.Section, color = Ink.Text, modifier = Modifier.weight(1f).semantics { heading() })
            actions()
        }
        if (note != null) Text(note, style = Type.Small, color = Ink.Muted, modifier = Modifier.gutter().padding(top = 2.dp, bottom = 6.dp))
        Column(listModifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 12.dp)) {
            content { scope.launch { state.hide() }.invokeOnCompletion { onClosed() } }
        }
    }
}

@Composable
private fun SheetLine(title: String, description: String?, enabled: Boolean, action: Modifier, mark: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().then(action).heightIn(min = 56.dp).padding(horizontal = Gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = Type.Row, color = if (enabled) Ink.Text else Ink.Muted)
            if (description != null) Text(description, style = Type.Small, color = Ink.Muted)
        }
        mark()
    }
}

@Composable
private fun TickBox(on: Boolean) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.size(24.dp).background(if (on) Ink.Tide else Color.Transparent, shape).border(2.dp, if (on) Ink.Tide else Ink.Muted, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Ink.OnTide, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun RadioDot(on: Boolean) {
    Box(Modifier.size(22.dp).border(2.dp, if (on) Ink.Tide else Ink.Muted, CircleShape), contentAlignment = Alignment.Center) {
        if (on) Box(Modifier.size(10.dp).background(Ink.Tide, CircleShape))
    }
}
