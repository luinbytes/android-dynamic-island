package dev.luinbytes.dynamicisland.ui.app

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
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
import dev.luinbytes.dynamicisland.core.FullscreenMode
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandTapAction
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.core.SystemMotion
import dev.luinbytes.dynamicisland.core.frameSettings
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

private val PlacementOptions = listOf(IslandPlacement.AUTO to "Around the camera", IslandPlacement.CENTER to "Centre")
private val TapOptions = listOf(IslandTapAction.EXPAND to "Open the card", IslandTapAction.OPEN_APP to "Open the app")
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
 * The line under "Phone turned sideways": what the chosen mode does on this screen.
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
 * The line under "Fullscreen apps": what the chosen mode does while an app hides the status
 * bar, and, where [sideways] says "Phone turned sideways" is set to Hide for this phone, that it comes first.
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
        else -> " Phone turned sideways is set to Hide and still hides everything there."
    }
    return what + landscape
}

private fun update(transform: (IslandSettings) -> IslandSettings) = IslandSettingsStore.update(transform)

/** What the sliders for pop ups and open cards go from and to, in seconds. */
internal const val SHORTEST_SECONDS = 3
internal const val LONGEST_SECONDS = 30

/** The place after the longest time on the slider of "Close an open card after". */
internal const val NEVER = LONGEST_SECONDS + 1

/** A stored time to close a card after, as a place on its slider. 0 is stored for never. */
internal fun closePlace(seconds: Int): Int = if (seconds == 0) NEVER else seconds.coerceIn(SHORTEST_SECONDS, LONGEST_SECONDS)

/** The place on the slider as the time to store. */
internal fun closeSeconds(place: Int): Int = if (place >= NEVER) 0 else place

/** Pages whose settings change how the Island looks keep a sample of it in view. */
@Composable
internal fun PreviewedPage(
    settings: IslandSettings,
    header: @Composable () -> Unit,
    rows: @Composable (thisDisplay: DisplaySpec, shown: DisplaySpec) -> Unit,
) {
    val thisDisplay = rememberThisDisplay()
    // -1 is this phone; anything else indexes the presets.
    var deviceIndex by rememberSaveable { mutableIntStateOf(-1) }
    var sample by rememberSaveable { mutableStateOf(SampleState.COMPACT_MEDIA) }
    val display = DevicePresets.all.getOrNull(deviceIndex) ?: thisDisplay
    val snapshot = remember(sample) { IslandSamples.snapshot(sample) }
    val phones = remember(thisDisplay) {
        listOf(Choice(-1, thisDisplay.name)) + DevicePresets.all.mapIndexed { index, preset -> Choice(index, preset.name) }
    }

    val preview: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            PhonePreview(display, snapshot, settings, Modifier.gutter(), locked = sample.locked)
            Row(Modifier.fillMaxWidth().gutter().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip("Preview shows", SampleChoices, sample, { sample = it })
                ChoiceChip("Preview on", phones, deviceIndex, { deviceIndex = it }, Modifier.weight(1f, fill = false))
            }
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
                ScreenList(Modifier.weight(1f)) {
                    item(key = "header") { header() }
                    item(key = "rows") { rows(thisDisplay, display) }
                }
            }
            // Tall enough to keep the preview in view while the controls scroll under it.
            maxHeight >= 620.dp -> Column(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .widthIn(max = 640.dp)
                        .padding(top = 12.dp),
                ) {
                    header()
                    preview(Modifier)
                }
                ScreenList(Modifier.weight(1f)) { item(key = "rows") { rows(thisDisplay, display) } }
            }
            else -> ScreenList {
                item(key = "header") { header() }
                item(key = "preview") { preview(Modifier) }
                item(key = "rows") { rows(thisDisplay, display) }
            }
        }
    }
}

private val SampleChoices = SampleState.entries.map { Choice(it, it.label) }

/** The name over a control that is as wide as the page. */
@Composable
private fun Label(text: String, enabled: Boolean = true) {
    Text(text, style = Type.Row, color = if (enabled) Ink.Text else Ink.Muted, modifier = Modifier.gutter().padding(top = 12.dp, bottom = 10.dp))
}

/** What the control above it does as it is set now. */
@Composable
private fun Note(text: String) {
    Text(text, style = Type.Small, color = Ink.Muted, modifier = Modifier.gutter().padding(top = 8.dp, bottom = 12.dp))
}

@Composable
internal fun PositionRows(settings: IslandSettings, thisDisplay: DisplaySpec, display: DisplaySpec) {
    // These settings act on this phone, so only this phone's cutout may switch one off. A
    // preset that ignores one gets a note instead, so the preview is not a puzzle.
    val here = IslandGeometry.classify(thisDisplay, settings.placement)
    val joinedHere = here.attachedToTop
    val joinedShown = IslandGeometry.classify(display, settings.placement).attachedToTop
    Label(Setting.PLACEMENT.title)
    Segmented(
        PlacementOptions,
        settings.placement,
        { choice -> update { it.copy(placement = choice) } },
        Modifier.gutter(),
    )
    Note("Around the camera follows it into a corner. Centre always stays in the middle.\n${describeShown(display, settings.placement)}.")
    TuneRow(
        Setting.WIDTH.title,
        settings.widthScale,
        0.8f..1.4f,
        step = 0.01f,
        default = 1f,
        valueText = percent(settings.widthScale),
        onChange = { value -> update { it.copy(widthScale = value) } },
    )
    TuneRow(
        Setting.HEIGHT.title,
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
    TuneRow(
        Setting.MOVE_SIDEWAYS.title,
        settings.offsetXDp.toFloat(),
        -120f..120f,
        step = 1f,
        default = 0f,
        valueText = moved(settings.offsetXDp, "right", "left"),
        onChange = { value -> update { it.copy(offsetXDp = value.roundToInt()) } },
    )
    TuneRow(
        Setting.MOVE_DOWN.title,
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
    SwitchRow(
        Setting.BALANCED_SIDES.title,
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
        Setting.RESTING_PILL.title,
        settings.showIdlePill,
        { on -> update { it.copy(showIdlePill = on) } },
        description = "Keep a black pill around the camera even when nothing is happening.",
    )
}

@Composable
internal fun ColourRows(settings: IslandSettings) {
    SwitchRow(
        Setting.PHONE_COLOURS.title,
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
        Setting.ACCENT_GLOW.title,
        settings.accentGlow && !drawn.still,
        { on -> update { it.copy(accentGlow = on) } },
        description = if (drawn.still) {
            "Off while the Island is still."
        } else {
            "A subtle edge in the colour of the current activity, instead of a plain hairline."
        },
        enabled = !drawn.still,
    )
    Label(Setting.MOTION.title)
    Segmented(MotionOptions, settings.motion, { choice -> update { it.copy(motion = choice) } }, Modifier.gutter())
    Note(motionDescription(settings.motion))
    if (drawn == IslandMotion.REDUCED && settings.motion == IslandMotion.FULL) InlineNote(SystemMotion.FORCED_NOTE)
    val alwaysStill = settings.motion.still
    SwitchRow(
        Setting.STILL_WITH_SAVER.title,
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
    val canMerge = Build.VERSION.SDK_INT >= 33 && !drawn.calm
    SwitchRow(
        Setting.LIQUID_BUBBLES.title,
        settings.liquidMerge && canMerge,
        { on -> update { it.copy(liquidMerge = on) } },
        description = when {
            Build.VERSION.SDK_INT < 33 -> "Needs Android 13 or newer."
            !canMerge -> "Only with Full motion."
            else -> "A side bubble comes out of the pill like a drop, and goes back the same way."
        },
        enabled = canMerge,
    )
}

@Composable
internal fun TouchRows(settings: IslandSettings) {
    Label(Setting.TAP.title)
    Segmented(TapOptions, settings.tapAction, { choice -> update { it.copy(tapAction = choice) } }, Modifier.gutter())
    Note(
        when (settings.tapAction) {
            IslandTapAction.EXPAND -> "Pulling it down or holding it opens the card too. Tap the open card to open the app."
            IslandTapAction.OPEN_APP -> "Pull it down or hold it for the card."
        },
    )
    val place = closePlace(settings.autoCollapseSeconds)
    TuneRow(
        Setting.CLOSE_CARD.title,
        place.toFloat(),
        SHORTEST_SECONDS.toFloat()..NEVER.toFloat(),
        step = 1f,
        default = IslandSettings().autoCollapseSeconds.toFloat(),
        valueText = if (place == NEVER) "Never" else "$place s",
        onChange = { value -> update { it.copy(autoCollapseSeconds = closeSeconds(value.roundToInt())) } },
    )
    SwitchRow(
        Setting.GLANCE.title,
        settings.pullDownGlance,
        { on -> update { it.copy(pullDownGlance = on) } },
        description = "When nothing is live, pull down on the camera or hold it to see the date, your next event and your batteries." +
            if (settings.replaceStatusBar) " The pill of the status bar opens its card either way." else "",
    )
    SwitchRow(
        Setting.HAPTICS.title,
        settings.haptics,
        { on -> update { it.copy(haptics = on) } },
        description = "A small tap you can feel when the Island responds.",
    )
}

@Composable
internal fun VisibilityRows(settings: IslandSettings, onOpenSetup: () -> Unit) {
    val thisDisplay = rememberThisDisplay()
    val systemLayer = settings.layer == IslandLayer.ACCESSIBILITY
    // Follows DisplaySpec.isLandscape: a screen 600 dp or more on its short side never counts.
    val phone = minOf(thisDisplay.widthPx, thisDisplay.heightPx) / thisDisplay.density < 600f
    val turned = remember(thisDisplay) { sideways(thisDisplay) }
    val slimFits = remember(turned, settings) {
        IslandGeometry.isSlim(turned, GeometryTuning.from(settings.copy(landscapeMode = LandscapeMode.SLIM)))
    }
    Label(Setting.LANDSCAPE.title, enabled = phone)
    Segmented(
        LandscapeOptions,
        settings.landscapeMode,
        { choice -> update { it.copy(landscapeMode = choice) } },
        Modifier.gutter(),
        enabled = phone,
    )
    Note(landscapeDescription(settings.landscapeMode, phone, slimFits))
    if (phone && slimFits && settings.landscapeMode == LandscapeMode.SLIM) {
        // The one place the capsule can be looked at without turning the phone.
        val sample = remember { IslandSamples.snapshot(SampleState.COMPACT_TIMER) }
        SidewaysPreview(turned, sample, settings, Modifier.gutter().padding(bottom = 12.dp))
    }
    Label(Setting.FULLSCREEN.title)
    Segmented(
        FullscreenOptions,
        settings.fullscreenMode,
        { choice -> update { it.copy(fullscreenMode = choice) } },
        Modifier.gutter(),
    )
    Note(fullscreenDescription(settings.fullscreenMode, sideways = phone && settings.hideInLandscape))
    SwitchRow(
        Setting.LOCK_SCREEN.title,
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
        Setting.HIDE_FROM_CAPTURE.title,
        settings.hideFromCapture,
        { on -> update { it.copy(hideFromCapture = on) } },
        description = "Keep the Island out of anything that captures the screen.",
    )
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
