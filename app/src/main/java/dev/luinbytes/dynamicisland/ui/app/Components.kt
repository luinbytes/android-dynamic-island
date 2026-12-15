package dev.luinbytes.dynamicisland.ui.app

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.R
import kotlin.math.roundToInt

/** Side margin shared by every screen. */
val Gutter: Dp = 20.dp

/** Room the floating navigation pill needs at the bottom of a scrolling screen. */
val NavClearance: Dp = 104.dp

fun Modifier.gutter(): Modifier = padding(horizontal = Gutter)

/** A scrolling screen: inset for the system bars, capped to a readable width on wide displays. */
@Composable
fun ScreenList(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    bottomClearance: Dp = NavClearance,
    content: LazyListScope.() -> Unit,
) {
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(
        modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            state = state,
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            contentPadding = PaddingValues(top = 12.dp, bottom = bottomClearance + navigationBar),
            content = content,
        )
    }
}

@Composable
fun ScreenTitle(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier.fillMaxWidth().gutter().padding(top = 12.dp, bottom = 20.dp)) {
        Text(title, style = Type.Display, color = Ink.Text, modifier = Modifier.semantics { heading() })
        if (subtitle != null) {
            Text(subtitle, style = Type.Body, color = Ink.Muted, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, note: String? = null, topGap: Dp = 36.dp) {
    Column(modifier.fillMaxWidth().gutter().padding(top = topGap, bottom = 10.dp)) {
        Text(text, style = Type.Section, color = Ink.Text, modifier = Modifier.semantics { heading() })
        if (note != null) {
            Text(note, style = Type.Small, color = Ink.Muted, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().gutter().height(1.dp).background(Ink.Line))
}

@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(8.dp).background(color, CircleShape))
}

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = Ink.OnTide,
    checkedTrackColor = Ink.Tide,
    checkedBorderColor = Ink.Tide,
    uncheckedThumbColor = Ink.Muted,
    uncheckedTrackColor = Ink.Surface,
    uncheckedBorderColor = Ink.Line,
    disabledCheckedThumbColor = Ink.Black,
    disabledCheckedTrackColor = Ink.Line,
    disabledCheckedBorderColor = Ink.Line,
    disabledUncheckedThumbColor = Ink.Line,
    disabledUncheckedTrackColor = Ink.Black,
    disabledUncheckedBorderColor = Ink.Line,
)

/** One setting: the whole row is the switch, so the touch target is the full width. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    footer: (@Composable () -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
                .heightIn(min = 64.dp)
                .padding(horizontal = Gutter, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text(title, style = Type.Row, color = if (enabled) Ink.Text else Ink.Muted)
                if (description != null) {
                    Text(description, style = Type.Small, color = Ink.Muted, modifier = Modifier.padding(top = 2.dp))
                }
            }
            Switch(checked = checked, onCheckedChange = null, enabled = enabled, colors = switchColors())
        }
        footer?.invoke()
    }
}

/** A small tappable note under a row, for "this needs something else first". */
@Composable
fun InlineNote(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = if (onClick != null) 48.dp else 0.dp)
            .padding(horizontal = Gutter, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(Ink.Warn)
        Text(text, style = Type.Small, color = Ink.Warn, modifier = Modifier.padding(start = 10.dp).weight(1f))
        if (onClick != null) {
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = Ink.Warn, modifier = Modifier.size(18.dp))
        }
    }
}

/** One choice out of a few, as a single joined control. */
@Composable
fun <T> Segmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Ink.Surface)
            .border(1.dp, Ink.Line, RoundedCornerShape(16.dp))
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for ((value, label) in options) {
            val isSelected = value == selected
            val fill by animateColorAsState(if (isSelected) Ink.Text else Color.Transparent, label = "segment")
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(fill)
                    .selectable(selected = isSelected, enabled = enabled, role = Role.RadioButton) { onSelect(value) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = Type.Small.copy(fontWeight = Type.Label.fontWeight),
                    color = if (isSelected) Ink.Black else if (enabled) Ink.Text else Ink.Muted,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A pill that is either one of several picks or a quick action. */
@Composable
fun Chip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean? = null) {
    val on = selected == true
    val fill by animateColorAsState(if (on) Ink.Text else Ink.Surface, label = "chip")
    val interaction = if (selected != null) {
        Modifier.selectable(selected = on, role = Role.RadioButton, onClick = onClick)
    } else {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    }
    Box(
        modifier
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, if (on) Ink.Text else Ink.Line, CircleShape)
            .then(interaction)
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.Label, color = if (on) Ink.Black else Ink.Text, maxLines = 1)
    }
}

enum class ButtonKind { PRIMARY, OUTLINE, QUIET }

@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.PRIMARY,
    enabled: Boolean = true,
) {
    val background = when {
        kind != ButtonKind.PRIMARY -> Color.Transparent
        enabled -> Ink.Tide
        else -> Ink.Raised
    }
    val foreground = when {
        !enabled -> Ink.Muted
        kind == ButtonKind.PRIMARY -> Ink.OnTide
        kind == ButtonKind.QUIET -> Ink.Tide
        else -> Ink.Text
    }
    Box(
        modifier
            .clip(CircleShape)
            .background(background)
            .then(if (kind == ButtonKind.OUTLINE) Modifier.border(1.dp, Ink.Line, CircleShape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
            .padding(horizontal = if (kind == ButtonKind.QUIET) 12.dp else 22.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Type.Label, color = foreground, textAlign = TextAlign.Center)
    }
}

/** A round 48 dp icon control with a spoken label. */
@Composable
fun IconAction(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Ink.Text,
    filled: Boolean = false,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (filled) Ink.Raised else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = if (enabled) tint else Ink.Line, modifier = Modifier.size(22.dp))
    }
}

/** A slider with nudge buttons for single steps, a spoken value and a reset once it has moved. */
@Composable
fun TuneRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    default: Float,
    valueText: String,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    note: String? = null,
) {
    fun snapped(raw: Float): Float = ((raw / step).roundToInt() * step).coerceIn(range.start, range.endInclusive)
    Column(modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth().gutter().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Type.Row, color = if (enabled) Ink.Text else Ink.Muted, modifier = Modifier.weight(1f))
            if (enabled && snapped(value) != snapped(default)) {
                ActionButton("Reset", onClick = { onChange(default) }, kind = ButtonKind.QUIET)
            }
            Text(
                valueText,
                style = Type.Row.copy(fontFeatureSettings = "tnum"),
                color = Ink.Muted,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 64.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Gutter - 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_remove, "Decrease $title", onClick = { onChange(snapped(value - step)) }, enabled = enabled && value > range.start)
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = { onChange(snapped(it)) },
                valueRange = range,
                enabled = enabled,
                modifier = Modifier.weight(1f).semantics {
                    contentDescription = title
                    stateDescription = valueText
                },
                colors = SliderDefaults.colors(
                    thumbColor = Ink.Text,
                    activeTrackColor = Ink.Tide,
                    inactiveTrackColor = Ink.Line,
                ),
            )
            IconAction(R.drawable.ic_add, "Increase $title", onClick = { onChange(snapped(value + step)) }, enabled = enabled && value < range.endInclusive)
        }
        if (note != null) {
            Text(note, style = Type.Small, color = Ink.Muted, modifier = Modifier.gutter().padding(bottom = 4.dp))
        }
    }
}

/** A quiet raised block for the few things that are objects rather than rows. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Ink.Surface)
            .border(1.dp, Ink.Line, RoundedCornerShape(24.dp)),
    ) { content() }
}

@Composable
fun Gap(height: Dp) = Spacer(Modifier.height(height))

@Composable
fun GapW(width: Dp) = Spacer(Modifier.width(width))
