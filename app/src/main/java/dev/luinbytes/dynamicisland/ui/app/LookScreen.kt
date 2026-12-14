package dev.luinbytes.dynamicisland.ui.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandTapAction
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples
import dev.luinbytes.dynamicisland.ui.scene.SampleState
import kotlin.math.roundToInt

private val PlacementOptions = listOf(IslandPlacement.AUTO to "Auto", IslandPlacement.CENTER to "Centre")
private val TapOptions = listOf(IslandTapAction.EXPAND to "Expand", IslandTapAction.OPEN_APP to "Open app")
private val CollapseOptions = listOf(0 to "Off", 4 to "4 s", 8 to "8 s", 15 to "15 s", 30 to "30 s")

private fun update(transform: (IslandSettings) -> IslandSettings) = IslandSettingsStore.update(transform)

@Composable
fun LookScreen(onOpenSetup: () -> Unit) {
    val settings = IslandSettingsStore.settings
    val thisDisplay = rememberThisDisplay()
    // -1 is this phone; anything else indexes the presets.
    var deviceIndex by rememberSaveable { mutableIntStateOf(-1) }
    var sample by rememberSaveable { mutableStateOf(SampleState.COMPACT_MEDIA) }
    val display = DevicePresets.all.getOrNull(deviceIndex) ?: thisDisplay
    val snapshot = remember(sample) { IslandSamples.snapshot(sample) }

    val preview: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            PhonePreview(display, snapshot, settings, Modifier.gutter())
            SampleStrip(sample, onSelect = { sample = it })
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        when {
            // Landscape and tablets: the preview stays put beside the controls.
            maxWidth >= 600.dp && maxWidth > maxHeight -> Row(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start)),
            ) {
                preview(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 12.dp, bottom = NavClearance),
                )
                ScreenList(Modifier.weight(1f)) { controls(settings, thisDisplay, deviceIndex, display, { deviceIndex = it }, onOpenSetup) }
            }
            // Tall enough to keep the preview in view while the controls scroll under it.
            maxHeight >= 620.dp -> Column(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                preview(
                    Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .widthIn(max = 640.dp)
                        .padding(top = 12.dp),
                )
                ScreenList(Modifier.weight(1f)) {
                    controls(settings, thisDisplay, deviceIndex, display, { deviceIndex = it }, onOpenSetup)
                }
            }
            else -> ScreenList {
                item(key = "preview") { preview(Modifier) }
                controls(settings, thisDisplay, deviceIndex, display, { deviceIndex = it }, onOpenSetup)
            }
        }
    }
}

@Composable
private fun SampleStrip(selected: SampleState, onSelect: (SampleState) -> Unit) {
    LazyRow(
        Modifier.fillMaxWidth().padding(top = 4.dp).selectableGroup(),
        contentPadding = PaddingValues(horizontal = Gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(SampleState.entries, key = { it.name }) { state ->
            Chip(state.label, onClick = { onSelect(state) }, selected = state == selected)
        }
    }
}

private fun LazyListScope.controls(
    settings: IslandSettings,
    thisDisplay: DisplaySpec,
    deviceIndex: Int,
    display: DisplaySpec,
    onDevice: (Int) -> Unit,
    onOpenSetup: () -> Unit,
) {
    item(key = "device") {
        SectionTitle(
            "Shown on",
            topGap = 12.dp,
            note = "${describeCutout(IslandGeometry.classify(display, settings.placement))}. " +
                "Try other phones to see how the Island adapts to any cutout.",
        )
        LazyRow(
            Modifier.fillMaxWidth().selectableGroup(),
            contentPadding = PaddingValues(horizontal = Gutter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "this") {
                Chip(thisDisplay.name, onClick = { onDevice(-1) }, selected = deviceIndex !in DevicePresets.all.indices)
            }
            items(DevicePresets.all.size, key = { it }) { index ->
                Chip(DevicePresets.all[index].name, onClick = { onDevice(index) }, selected = index == deviceIndex)
            }
        }
    }

    item(key = "position") {
        SectionTitle("Position and size")
        Segmented(
            PlacementOptions,
            settings.placement,
            { choice -> update { it.copy(placement = choice) } },
            Modifier.gutter(),
        )
        Text(
            "Auto wraps the camera wherever it is. Centre always sits in the middle, even if the camera is in a corner.",
            style = Type.Small,
            color = Ink.Muted,
            modifier = Modifier.gutter().padding(top = 8.dp),
        )
        TuneRow(
            "Move sideways",
            settings.offsetXDp.toFloat(),
            -120f..120f,
            step = 1f,
            default = 0f,
            valueText = signed(settings.offsetXDp),
            onChange = { value -> update { it.copy(offsetXDp = value.roundToInt()) } },
        )
        TuneRow(
            "Move down",
            settings.offsetYDp.toFloat(),
            -40f..120f,
            step = 1f,
            default = 0f,
            valueText = signed(settings.offsetYDp),
            onChange = { value -> update { it.copy(offsetYDp = value.roundToInt()) } },
        )
        TuneRow(
            "Width",
            settings.widthScale,
            0.8f..1.4f,
            step = 0.01f,
            default = 1f,
            valueText = percent(settings.widthScale),
            onChange = { value -> update { it.copy(widthScale = value) } },
        )
        TuneRow(
            "Height",
            settings.heightScale,
            0.8f..1.4f,
            step = 0.01f,
            default = 1f,
            valueText = percent(settings.heightScale),
            onChange = { value -> update { it.copy(heightScale = value) } },
        )
    }

    item(key = "style") {
        SectionTitle("Style")
        SwitchRow(
            "Resting pill",
            settings.showIdlePill,
            { on -> update { it.copy(showIdlePill = on) } },
            description = "Keep a black pill around the camera even when nothing is happening.",
        )
        SwitchRow(
            "Accent glow",
            settings.accentGlow,
            { on -> update { it.copy(accentGlow = on) } },
            description = "A soft edge in the colour of the current activity.",
        )
        SwitchRow(
            "Reduce motion",
            settings.reduceMotion,
            { on -> update { it.copy(reduceMotion = on) } },
            description = "Fade between states instead of stretching and bouncing.",
        )
    }

    item(key = "touch") {
        SectionTitle("Touch")
        Text("When you tap the Island", style = Type.Row, color = Ink.Text, modifier = Modifier.gutter().padding(bottom = 10.dp))
        Segmented(TapOptions, settings.tapAction, { choice -> update { it.copy(tapAction = choice) } }, Modifier.gutter())
        Text(
            when (settings.tapAction) {
                IslandTapAction.EXPAND -> "Touch and hold opens the app instead."
                IslandTapAction.OPEN_APP -> "Touch and hold expands it instead."
            },
            style = Type.Small,
            color = Ink.Muted,
            modifier = Modifier.gutter().padding(top = 8.dp),
        )
        Text("Close an open card after", style = Type.Row, color = Ink.Text, modifier = Modifier.gutter().padding(top = 24.dp, bottom = 10.dp))
        // A stored value that is not one of the choices still shows as the nearest one.
        Segmented(
            CollapseOptions,
            CollapseOptions.minBy { kotlin.math.abs(it.first - settings.autoCollapseSeconds) }.first,
            { choice -> update { it.copy(autoCollapseSeconds = choice) } },
            Modifier.gutter().padding(bottom = 8.dp),
        )
        SwitchRow(
            "Haptics",
            settings.haptics,
            { on -> update { it.copy(haptics = on) } },
            description = "A small tap you can feel when the Island responds.",
        )
    }

    item(key = "visibility") {
        val systemLayer = settings.layer == IslandLayer.ACCESSIBILITY
        SectionTitle("When it shows")
        SwitchRow(
            "Hide in landscape",
            settings.hideInLandscape,
            { on -> update { it.copy(hideInLandscape = on) } },
            description = "Stay out of the way of videos and games.",
        )
        SwitchRow(
            "Hide in fullscreen apps",
            settings.hideInFullscreen,
            { on -> update { it.copy(hideInFullscreen = on) } },
            description = "Disappear while an app hides the status bar.",
        )
        SwitchRow(
            "Show on lock screen",
            settings.showOnLockScreen && systemLayer,
            { on -> update { it.copy(showOnLockScreen = on) } },
            description = "Private details stay hidden until you unlock.",
            enabled = systemLayer,
            footer = if (systemLayer) {
                null
            } else {
                { InlineNote("Needs the system layer. Switch to it in Setup.", onClick = onOpenSetup) }
            },
        )
        SwitchRow(
            "Hide from screenshots and recordings",
            settings.hideFromCapture,
            { on -> update { it.copy(hideFromCapture = on) } },
            description = "Keep the Island out of anything that captures the screen.",
        )
    }
}

private fun signed(value: Int): String = when {
    value > 0 -> "+$value dp"
    else -> "$value dp"
}

private fun percent(scale: Float): String = "${(scale * 100f).roundToInt()}%"
