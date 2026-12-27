package dev.luinbytes.dynamicisland.ui.app

import android.os.Build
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
import dev.luinbytes.dynamicisland.core.SystemMotion
import dev.luinbytes.dynamicisland.core.FullscreenMode
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.frameSettings
import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandTapAction
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.geometry.CutoutKind
import dev.luinbytes.dynamicisland.geometry.CutoutSide
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.GeometryTuning
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.LayoutRequest
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples
import dev.luinbytes.dynamicisland.ui.scene.SampleState
import kotlin.math.roundToInt

private val PlacementOptions = listOf(IslandPlacement.AUTO to "Auto", IslandPlacement.CENTER to "Centre")
private val TapOptions = listOf(IslandTapAction.EXPAND to "Expand", IslandTapAction.OPEN_APP to "Open app")
private val CollapseOptions = listOf(0 to "Off", 4 to "4 s", 8 to "8 s", 15 to "15 s", 30 to "30 s")
private val PopUpOptions = listOf(3 to "3 s", 6 to "6 s", 10 to "10 s", 15 to "15 s", 30 to "30 s")
private val FullscreenOptions = listOf(
    FullscreenMode.HIDE to "Hide",
    FullscreenMode.IMPORTANT to "Important only",
    FullscreenMode.SHOW to "Show",
)

private val MotionOptions = listOf(
    IslandMotion.FULL to "Full",
    IslandMotion.REDUCED to "Reduced",
    IslandMotion.STILL to "Still",
)

/** The line under "Motion": what the chosen level does. */
internal fun motionDescription(motion: IslandMotion): String = when (motion) {
    IslandMotion.FULL -> "The Island stretches and bounces, music bars dance and clocks count the seconds."
    IslandMotion.REDUCED -> "Fade between states instead of stretching and bouncing."
    IslandMotion.STILL -> "Saves battery. Nothing moves on its own: music bars rest, there is no glow, " +
        "and clocks in the pill count whole minutes, like 5 min. Open a card to see the seconds."
}

private val LandscapeOptions = listOf(
    LandscapeMode.HIDE to "Hide",
    LandscapeMode.SLIM to "Slim",
    LandscapeMode.FULL to "Full",
)

/**
 * The line under "In landscape": what the chosen mode does on this screen.
 *
 * @param phone false on a tablet or an unfolded foldable, where the setting does nothing
 * @param slimFits whether this phone, turned sideways, has a punch hole the slim capsule can
 * stand around
 */
internal fun landscapeDescription(mode: LandscapeMode, phone: Boolean, slimFits: Boolean): String = when {
    !phone -> "Only for phones turned sideways. On a screen this large the Island stays."
    mode == LandscapeMode.HIDE ->
        "Nothing shows while this phone is turned sideways. Tablets and unfolded foldables keep the Island."
    mode == LandscapeMode.FULL ->
        "The pill floats at the top of the screen while this phone is turned sideways, away from the camera."
    slimFits ->
        "A slim capsule stays around the camera while this phone is turned sideways: the icon on one side, " +
            "a ring or a dot on the other. Tap it to open the app. No text, cards or bubbles, and a pop up is one short pulse."
    else ->
        "Slim needs a punch hole camera in the middle of the short edge. This phone has none there, " +
            "so nothing shows while it is turned sideways."
}

/** [display] as it is when the phone is turned sideways, whichever way it is held now. */
internal fun sideways(display: DisplaySpec): DisplaySpec =
    if (display.widthPx > display.heightPx) display else DevicePresets.landscape(display)

/**
 * The line under "In fullscreen apps": what the chosen mode does while an app hides the status
 * bar, and, where [sideways] says "In landscape" is set to Hide for this phone, that it comes first.
 */
internal fun fullscreenDescription(mode: FullscreenMode, sideways: Boolean): String {
    val what = when (mode) {
        FullscreenMode.HIDE -> "The Island disappears while an app hides the status bar. " +
            "Important only keeps calls, finished timers and directions."
        FullscreenMode.IMPORTANT -> "Important only keeps calls, finished timers and directions. " +
            "Music, downloads, charging and ordinary pop ups wait until you leave fullscreen."
        FullscreenMode.SHOW -> "The Island stays as it is while an app hides the status bar."
    }
    val landscape = when {
        !sideways || mode == FullscreenMode.HIDE -> ""
        else -> " With the phone turned sideways, In landscape is set to Hide and still hides everything."
    }
    return what + landscape
}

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
            PhonePreview(display, snapshot, settings, Modifier.gutter(), locked = sample.locked)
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
            note = "${describeShown(display, settings.placement)}. " +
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
        // These settings act on this phone, so only this phone's cutout may switch one off. A
        // preset that ignores one gets a note instead, so the preview is not a puzzle.
        val here = IslandGeometry.classify(thisDisplay, settings.placement)
        val joinedHere = here.attachedToTop
        val joinedShown = IslandGeometry.classify(display, settings.placement).attachedToTop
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
            valueText = moved(settings.offsetXDp, "right", "left"),
            onChange = { value -> update { it.copy(offsetXDp = value.roundToInt()) } },
        )
        TuneRow(
            "Move down",
            settings.offsetYDp.toFloat(),
            -40f..120f,
            step = 1f,
            default = 0f,
            valueText = moved(settings.offsetYDp, "down", "up"),
            onChange = { value -> update { it.copy(offsetYDp = value.roundToInt()) } },
            // A camera joined to the top edge cannot be told from a punch hole reported as one,
            // so the slider stays live and the note says what it does there.
            note = when {
                joinedHere -> joinedNote(settings.offsetYDp)
                joinedShown -> "The phone shown has its camera joined to the top edge. Moving up does nothing there, and moving down takes the Island off the edge."
                else -> null
            },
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
            HEIGHT_SCALE_MIN..1.4f,
            step = 0.01f,
            default = 1f,
            valueText = percent(settings.heightScale),
            onChange = { value -> update { it.copy(heightScale = value) } },
            note = if (heightAtFloor(display, settings)) {
                "The Island has to cover the camera, so it cannot get any shorter than this here."
            } else {
                null
            },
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
            "Balanced sides",
            settings.balancedSides,
            { on -> update { it.copy(balancedSides = on) } },
            description = if (centredCamera(display, settings)) {
                "Both sides of the pill reach equally far, so the camera sits in the exact middle. " +
                    "When off, the shorter side gets a little extra room."
            } else {
                "For a camera in the middle of the screen. Here the Island grows from the corner."
            },
            enabled = centredCamera(display, settings),
        )
        SwitchRow(
            "Match phone colours",
            settings.matchPhoneColours,
            { on -> update { it.copy(matchPhoneColours = on) } },
            description = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "Buttons and bars take the colours of your wallpaper and theme."
            } else {
                "Needs Android 12 or newer. This phone uses neutral greys."
            },
            enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
        )
        // What is drawn right now: the phone's "Remove animations" and Battery Saver can make it calmer than the choice.
        val drawn = frameSettings(settings, SystemMotion.reduced, SystemMotion.powerSave).motion
        SwitchRow(
            "Accent glow",
            settings.accentGlow && !drawn.still,
            { on -> update { it.copy(accentGlow = on) } },
            description = if (drawn.still) {
                "Off while the Island is still."
            } else {
                "A subtle edge in the colour of the current activity, instead of a plain hairline."
            },
            enabled = !drawn.still,
        )
        Text("Motion", style = Type.Row, color = Ink.Text, modifier = Modifier.gutter().padding(top = 12.dp, bottom = 10.dp))
        Segmented(MotionOptions, settings.motion, { choice -> update { it.copy(motion = choice) } }, Modifier.gutter())
        Text(
            motionDescription(settings.motion),
            style = Type.Small,
            color = Ink.Muted,
            modifier = Modifier.gutter().padding(top = 8.dp),
        )
        if (drawn == IslandMotion.REDUCED && settings.motion == IslandMotion.FULL) InlineNote(SystemMotion.FORCED_NOTE)
        val alwaysStill = settings.motion.still
        SwitchRow(
            "Still with Battery Saver",
            settings.stillWithBatterySaver || alwaysStill,
            { on -> update { it.copy(stillWithBatterySaver = on) } },
            description = if (alwaysStill) {
                "The Island is always still."
            } else {
                "The Island goes still whenever Battery Saver is on, and moves as chosen above again when it goes off."
            },
            enabled = !alwaysStill,
            footer = if (!alwaysStill && drawn.still) {
                { InlineNote("Battery Saver is on, so the Island is still now") }
            } else {
                null
            },
        )
        // Android 13 brought what this is drawn with. Calm motion has no stretching to do it in.
        val canMerge = android.os.Build.VERSION.SDK_INT >= 33 && !drawn.calm
        SwitchRow(
            "Liquid bubbles",
            settings.liquidMerge && canMerge,
            { on -> update { it.copy(liquidMerge = on) } },
            description = when {
                android.os.Build.VERSION.SDK_INT < 33 -> "Needs Android 13 or newer."
                !canMerge -> "Only with Full motion."
                else -> "A side bubble comes out of the pill like a drop, and goes back the same way."
            },
            enabled = canMerge,
        )
    }

    item(key = "touch") {
        SectionTitle("Touch")
        Text("When you tap the Island", style = Type.Row, color = Ink.Text, modifier = Modifier.gutter().padding(bottom = 10.dp))
        Segmented(TapOptions, settings.tapAction, { choice -> update { it.copy(tapAction = choice) } }, Modifier.gutter())
        Text(
            when (settings.tapAction) {
                IslandTapAction.EXPAND -> "Pulling it down or holding it expands it too. Tap the open card to open the app."
                IslandTapAction.OPEN_APP -> "Pull it down or hold it to expand it instead."
            },
            style = Type.Small,
            color = Ink.Muted,
            modifier = Modifier.gutter().padding(top = 8.dp),
        )
        Text("Keep pop ups for", style = Type.Row, color = Ink.Text, modifier = Modifier.gutter().padding(top = 24.dp, bottom = 10.dp))
        Segmented(
            PopUpOptions,
            PopUpOptions.minBy { kotlin.math.abs(it.first - settings.popUpSeconds) }.first,
            { choice -> update { it.copy(popUpSeconds = choice) } },
            Modifier.gutter(),
        )
        Text(
            "How long a message preview stays. Quick ones like charging are a little shorter, calls longer. " +
                "A pop up never leaves while you are touching it.",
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
            "Pull down for a glance",
            settings.pullDownGlance,
            { on -> update { it.copy(pullDownGlance = on) } },
            description = "When nothing is live, pull down on the camera or hold it to see the date, your next event and your batteries." +
                if (settings.replaceStatusBar) " The pill of the status bar opens its card either way." else "",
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
        // Follows DisplaySpec.isLandscape: a screen 600 dp or more on its short side never counts.
        val phone = minOf(thisDisplay.widthPx, thisDisplay.heightPx) / thisDisplay.density < 600f
        StatusBarSection(settings)
        SectionTitle("When it shows")
        val turned = remember(thisDisplay) { sideways(thisDisplay) }
        val slimFits = remember(turned, settings) {
            IslandGeometry.isSlim(turned, GeometryTuning.from(settings.copy(landscapeMode = LandscapeMode.SLIM)))
        }
        Text("In landscape", style = Type.Row, color = if (phone) Ink.Text else Ink.Muted, modifier = Modifier.gutter().padding(top = 12.dp, bottom = 10.dp))
        Segmented(
            LandscapeOptions,
            settings.landscapeMode,
            { choice -> update { it.copy(landscapeMode = choice) } },
            Modifier.gutter(),
            enabled = phone,
        )
        Text(
            landscapeDescription(settings.landscapeMode, phone, slimFits),
            style = Type.Small,
            color = Ink.Muted,
            modifier = Modifier.gutter().padding(top = 8.dp, bottom = 12.dp),
        )
        if (phone && slimFits && settings.landscapeMode == LandscapeMode.SLIM) {
            // The one place the capsule can be looked at without turning the phone.
            val sample = remember { IslandSamples.snapshot(SampleState.COMPACT_TIMER) }
            SidewaysPreview(turned, sample, settings, Modifier.gutter().padding(bottom = 12.dp))
        }
        Text("In fullscreen apps", style = Type.Row, color = Ink.Text, modifier = Modifier.gutter().padding(top = 12.dp, bottom = 10.dp))
        Segmented(
            FullscreenOptions,
            settings.fullscreenMode,
            { choice -> update { it.copy(fullscreenMode = choice) } },
            Modifier.gutter(),
        )
        Text(
            fullscreenDescription(settings.fullscreenMode, sideways = phone && settings.hideInLandscape),
            style = Type.Small,
            color = Ink.Muted,
            modifier = Modifier.gutter().padding(top = 8.dp, bottom = 12.dp),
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
                { InlineNote("Needs the System layer. Change how Island is drawn in Setup.", onClick = onOpenSetup) }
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

/**
 * What "Move down" does on a phone whose camera is reported as reaching the top edge. That is
 * true of a notch, and it is also what some phones say about a punch hole, and the two cannot be
 * told apart. The Island starts out joined to the edge. Moving it down takes it off the edge, by
 * the height of the status bar at most. Moving it up does nothing.
 */
private fun joinedNote(offsetYDp: Int): String = when {
    offsetYDp > 0 ->
        "Taken off the top edge. It moves down as far as the status bar is tall and no further. Set this back to 0 to join the edge again."
    offsetYDp < 0 ->
        "This phone reports its camera as touching the top edge, so the Island cannot move up. Move it down to take it off the edge."
    else ->
        "This phone reports its camera as touching the top edge, so the Island is joined to it. If the camera is a punch hole, move down to take the Island off the edge."
}

/** The cutout in plain words, and whether Centre placement is leaving a corner camera alone. */
private fun describeShown(display: DisplaySpec, placement: IslandPlacement): String {
    val actual = IslandGeometry.classify(display)
    val used = IslandGeometry.classify(display, placement)
    return if (used.kind == CutoutKind.NONE && actual.sensor != null) {
        "${describeCutout(actual)}, Island centred"
    } else {
        describeCutout(actual)
    }
}

/**
 * True when the Height setting is below 100% and lowering it further changes nothing on
 * [display], because the body already is as short as the camera allows.
 */
private fun heightAtFloor(display: DisplaySpec, settings: IslandSettings): Boolean {
    if (settings.heightScale >= 1f) return false
    fun height(scale: Float): Float = IslandGeometry.layout(
        display,
        GeometryTuning.from(settings.copy(heightScale = scale)),
        LayoutRequest(IslandPresentation.COMPACT),
    ).pill.height
    val lowest = height(HEIGHT_SCALE_MIN)
    val now = height(settings.heightScale)
    val slack = display.dp(0.5f)
    return now > 0f && now - lowest < slack && lowest - height(1f) * HEIGHT_SCALE_MIN > slack
}

private const val HEIGHT_SCALE_MIN = 0.8f

/** Whether the Island sits around the middle of [display], where its two sides can be evened out. */
private fun centredCamera(display: DisplaySpec, settings: IslandSettings): Boolean =
    IslandGeometry.classify(display, settings.placement).side == CutoutSide.CENTER

/** How far a position slider has moved the Island, in plain words: "12 right", "8 up", "0". No unit: the number is the slider's own. */
internal fun moved(value: Int, forward: String, back: String): String = when {
    value > 0 -> "$value $forward"
    value < 0 -> "${-value} $back"
    else -> "0"
}

private fun percent(scale: Float): String = "${(scale * 100f).roundToInt()}%"
