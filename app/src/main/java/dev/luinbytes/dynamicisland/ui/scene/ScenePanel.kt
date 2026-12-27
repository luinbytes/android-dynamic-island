package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandGlance

private val PanelShape = RoundedCornerShape(18.dp)
private val PanelFill = Color.White.copy(alpha = 0.08f)
private val PanelPad = 14.dp
private val ThickBar = 32.dp
private val VolumeBar = 22.dp
private val VolumeName = 52.dp
private val ChoiceHeight = 44.dp
private val ChoiceShape = RoundedCornerShape(14.dp)

/**
 * The controls of the held switch, under the row of switches. It has the height of
 * [IslandGlance.Panel.lines] lines of the card, each [line] tall and [gap] apart: one for the
 * title, one spread above and below, and the rest for what it controls. A finger that misses
 * everything on it lands on nothing, and one that drags still takes the card along.
 */
@Composable
internal fun SwitchPanel(panel: IslandGlance.Panel, accent: Color, line: Dp, gap: Dp, onAction: (String) -> Unit, onSlider: (String, Int) -> Unit) {
    val step = line + gap
    val bright = LocalSceneTones.current.primary ?: accent
    Column(
        Modifier
            .fillMaxSize()
            .background(PanelFill, PanelShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    waitForUpOrCancellation()?.consume()
                }
            }
            .padding(horizontal = PanelPad, vertical = line / 2),
    ) {
        PanelTitle(panel, Modifier.height(step), onAction)
        when (val controls = panel.controls) {
            is IslandGlance.Controls.Sliders -> Sliders(controls.sliders, bright, onSlider)
            is IslandGlance.Controls.Rows -> {
                for (row in controls.rows) PanelRow(row, bright, Modifier.height(step))
                controls.hint?.let { hint ->
                    Box(Modifier.fillMaxWidth().height(step).semantics { contentDescription = hint }, Alignment.CenterStart) {
                        SceneText(hint, SceneType.Body)
                    }
                }
            }
            is IslandGlance.Controls.Choices -> Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (choice in controls.choices) key(choice.id) { Choice(choice, accent, Modifier.weight(1f)) { onAction(choice.id) } }
            }
        }
    }
}

@Composable
private fun PanelTitle(panel: IslandGlance.Panel, modifier: Modifier, onAction: (String) -> Unit) = Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    // A bar on its own is named beside the title, not in front of it.
    val only = (panel.controls as? IslandGlance.Controls.Sliders)?.sliders?.singleOrNull()?.label
    Row(
        Modifier.weight(1f).semantics { contentDescription = listOfNotNull(panel.title, only, panel.value).joinToString(", ") },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SceneText(panel.title, SceneType.Compact)
        if (only != null) {
            Spacer(Modifier.width(8.dp))
            SceneText(only, SceneType.Body)
        }
        Spacer(Modifier.weight(1f))
        panel.value?.let { SceneText(it, SceneType.Body) }
    }
    panel.settings?.let { settings ->
        val interaction = remember { MutableInteractionSource() }
        // Taller than its line: a finger needs more than the eye does.
        Box(
            Modifier.requiredHeight(ChoiceHeight).sceneButton(settings, interaction, { onAction(settings.id) }).padding(start = 16.dp),
            Alignment.CenterEnd,
        ) {
            SceneText("${settings.label} \u203A", SceneType.Header)
        }
    }
}

@Composable
private fun ColumnScope.Sliders(sliders: List<IslandGlance.Slider>, bright: Color, onSlider: (String, Int) -> Unit) {
    val alone = sliders.size == 1
    val scale = LocalDensity.current.fontScale
    for (slider in sliders) key(slider.id) {
        Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (!alone) SceneText(slider.label, SceneType.Body, Modifier.width(VolumeName * scale))
            Box(Modifier.weight(1f).fillMaxHeight(), Alignment.CenterStart) {
                LevelBar(
                    level = slider.level,
                    name = slider.label,
                    onLevel = { onSlider(slider.id, it) },
                    modifier = Modifier.fillMaxSize(),
                    min = slider.min,
                    color = bright,
                    thickness = if (alone) ThickBar else VolumeBar,
                )
                // On the part that is always filled.
                slider.glyph?.let { GlyphImage(it, LocalSceneTones.current.onPrimary, 18.dp, Modifier.padding(start = 7.dp)) }
            }
        }
    }
}

@Composable
private fun PanelRow(row: IslandGlance.Row, bright: Color, modifier: Modifier) = Row(
    modifier.fillMaxWidth().semantics { contentDescription = "${row.name}, ${row.detail}" },
    verticalAlignment = Alignment.CenterVertically,
) {
    val ink = if (row.current) bright else SceneColors.Ink
    GlyphImage(row.glyph, ink, 18.dp)
    Spacer(Modifier.width(10.dp))
    FadingText(row.name, SceneType.Body.copy(color = ink), Modifier.weight(1f), words = true)
    Spacer(Modifier.width(8.dp))
    SceneText(row.detail, SceneType.Body)
}

@Composable
private fun Choice(choice: IslandAction, accent: Color, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val chosen = choice.toggle?.on == true
    val (fill, ink) = buttonColors(if (chosen) IslandActionRole.PRIMARY else IslandActionRole.NORMAL, accent, pressed)
    Box(
        modifier
            .height(ChoiceHeight)
            .semantics { stateDescription = if (chosen) "Chosen" else "Not chosen" }
            .sceneButton(choice, interaction, onClick)
            .background(fill, ChoiceShape)
            .padding(horizontal = 6.dp),
        Alignment.Center,
    ) {
        SceneText(choice.label, SceneType.style(13.sp, lineHeight = 16.sp, color = ink, align = TextAlign.Center), maxLines = 2)
    }
}
