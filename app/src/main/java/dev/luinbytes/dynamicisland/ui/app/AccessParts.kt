package dev.luinbytes.dynamicisland.ui.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandLayer

/** The two ways Island can be drawn, with what each one gives and costs. */
@Composable
fun LayerChoice(selected: IslandLayer, onSelect: (IslandLayer) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LayerOption(
            title = "Standard",
            points = listOf(
                "Uses Android's display over other apps permission. The simplest to set up.",
                "Sits just under the status bar icons.",
                "Does not show on the lock screen.",
                "Android's own notification banners show on top of it.",
            ),
            selected = selected == IslandLayer.OVERLAY,
            onClick = { onSelect(IslandLayer.OVERLAY) },
        )
        LayerOption(
            title = "System layer",
            points = listOf(
                "Sits above the status bar, like a real part of the cutout.",
                "Can show on the lock screen.",
                "Its pop ups cover Android's own notification banners.",
                "Steps aside while Android's notification shade or Quick Settings is open.",
                "Uses an accessibility service, to place the Island's window and to see which windows are open. " +
                    "It does not read what is on your screen or what you type, and collects nothing.",
            ),
            selected = selected == IslandLayer.ACCESSIBILITY,
            onClick = { onSelect(IslandLayer.ACCESSIBILITY) },
        )
    }
}

@Composable
private fun LayerOption(title: String, points: List<String>, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    val outline by animateColorAsState(if (selected) Ink.Tide else Ink.Line, label = "layer outline")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Ink.Surface)
            .border(if (selected) 2.dp else 1.dp, outline, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(18.dp),
    ) {
        Box(
            Modifier.padding(top = 2.dp).size(22.dp).border(2.dp, outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(10.dp).background(Ink.Tide, CircleShape))
        }
        Column(Modifier.padding(start = 14.dp)) {
            Text(title, style = Type.Section, color = Ink.Text)
            for (point in points) {
                Text(point, style = Type.Small, color = Ink.Muted, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

/**
 * Android hides these switches for apps installed from a file until the user lifts the
 * restriction by hand, and it does not say so on the screen where the switch is greyed out.
 */
@Composable
fun RestrictedHint(modifier: Modifier = Modifier) {
    val actions = LocalAccessActions.current
    Panel(modifier) {
        Column(Modifier.padding(18.dp)) {
            Text("Still off, or the switch is greyed out?", style = Type.Row, color = Ink.Text)
            Text(
                "If you installed Island from a file instead of an app store, Android blocks this setting at first. " +
                    "Open App info, tap the three dots in the top corner, choose Allow restricted settings, then try again.",
                style = Type.Small,
                color = Ink.Muted,
                modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
            )
            ActionButton("Open App info", onClick = actions::openAppInfo, kind = ButtonKind.OUTLINE)
        }
    }
}

fun layerName(layer: IslandLayer): String = when (layer) {
    IslandLayer.OVERLAY -> "Standard"
    IslandLayer.ACCESSIBILITY -> "System layer"
}

fun SpecialAccess.forLayer(layer: IslandLayer): Boolean = when (this) {
    SpecialAccess.OVERLAY -> layer == IslandLayer.OVERLAY
    SpecialAccess.ACCESSIBILITY -> layer == IslandLayer.ACCESSIBILITY
    SpecialAccess.LISTENER -> false
}
