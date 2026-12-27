package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSegmentedProgress
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal val TouchTarget = IslandCards.TOUCH_ROW_DP.dp
private val RoundButton = IslandCards.ROUND_BUTTON_DP.dp
private val PillButtonHeight = IslandCards.PILL_BUTTON_DP.dp
private const val DISABLED_ALPHA = 0.4f

/** A pressed button that waits for its app: dimmed, but less than one that cannot be pressed at all. */
private const val PENDING_ALPHA = 0.6f

/** What a screen reader says of a button that was pressed and waits for its app. */
internal const val PENDING_STATE = "Working"

/** How strongly the accent washes the emphasised button where the phone's colours are not followed. */
private const val TINT = 0.24f
private const val TINT_PRESSED = 0.36f

/** Material 3's error tone on a dark surface: what marks a button that stops or deletes something. */
private val DestructiveInk = Color(0xFFF2B8B5)

/**
 * Makes an element a labelled button with its own touch handling. A disabled button still
 * swallows touches, so pressing it can never fall through and open or expand the Island. So
 * does a [pending] one: it was pressed, the press went to its app, and until the app answers a
 * second press must not go anywhere.
 */
@Composable
internal fun Modifier.sceneButton(
    action: IslandAction,
    interaction: MutableInteractionSource,
    onClick: () -> Unit,
    pending: Boolean = false,
): Modifier = if (action.enabled && !pending) {
    clickable(
        interactionSource = interaction,
        indication = null,
        role = Role.Button,
        onClick = onClick,
    ).semantics { contentDescription = action.label }
} else {
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown().consume()
            waitForUpOrCancellation()?.consume()
        }
    }.semantics {
        contentDescription = action.label
        role = Role.Button
        if (pending && action.enabled) stateDescription = PENDING_STATE
        disabled()
    }
}

/**
 * How solid a button is drawn: full, dimmed while it waits for its app, fainter when it cannot
 * be pressed at all. The change is a short fade, so a wait that is over in a moment does not
 * flicker. There is no spinner: nothing new moves in an overlay that is always on screen.
 */
@Composable
private fun buttonAlpha(action: IslandAction, pending: Boolean): Float {
    val alpha by animateFloatAsState(
        targetValue = when {
            !action.enabled -> DISABLED_ALPHA
            pending -> PENDING_ALPHA
            else -> 1f
        },
        animationSpec = tween(140),
        label = "buttonAlpha",
    )
    return alpha
}

@Composable
private fun pressScale(interaction: MutableInteractionSource, pressed: Float = 0.9f): Float {
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressed else 1f,
        animationSpec = if (LocalMotion.current.calm) tween(120) else spring(dampingRatio = 0.6f, stiffness = 700f),
        label = "press",
    )
    return scale
}

/** The glyph to fall back on when an action did not bring one. */
private fun IslandAction.glyphOrDefault(): IslandGlyph = glyph ?: when (role) {
    IslandActionRole.DESTRUCTIVE -> IslandGlyph.CLOSE
    IslandActionRole.POSITIVE -> IslandGlyph.CHECK
    else -> IslandGlyph.OPEN
}

/** Container and content colours of a button, the Material 3 way: one filled, the rest tonal. */
@Composable
internal fun buttonColors(role: IslandActionRole, accent: Color, pressed: Boolean): Pair<Color, Color> {
    val tones = LocalSceneTones.current
    fun tinted(ink: Color) = ink.copy(alpha = if (pressed) TINT_PRESSED else TINT) to ink
    return when (role) {
        IslandActionRole.NORMAL -> (if (pressed) tones.containerPressed else tones.container) to tones.onContainer
        IslandActionRole.PRIMARY -> tones.primary?.let { it.copy(alpha = if (pressed) 0.86f else 1f) to tones.onPrimary } ?: tinted(accent)
        // The same container as its neighbours, so it follows the phone's theme; the label says what it is.
        IslandActionRole.POSITIVE -> (if (pressed) tones.containerPressed else tones.container) to SceneColors.Positive
        IslandActionRole.DESTRUCTIVE -> (if (pressed) tones.containerPressed else tones.container) to DestructiveInk
    }
}

/**
 * A 40 dp circle in a 48 dp target, for media transport. Only the main control has a container;
 * the others are bare glyphs until they are pressed. A button the player publishes itself comes
 * with the player's picture and no glyph, and is drawn with that picture in the same ink.
 */
@Composable
internal fun TransportButton(action: IslandAction, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.88f)
    val pressed by interaction.collectIsPressedAsState()
    val tones = LocalSceneTones.current
    val primary = action.role == IslandActionRole.PRIMARY
    val fill = when {
        primary -> if (pressed) tones.containerPressed else tones.container
        pressed -> tones.container
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .size(TouchTarget)
            .sceneButton(action, interaction, onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (action.enabled) 1f else DISABLED_ALPHA
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(RoundButton).background(fill, CircleShape), contentAlignment = Alignment.Center) {
            val ink = if (primary) tones.onContainer else SceneColors.Ink
            val own = action.icon
            if (action.glyph == null && own != null) {
                // The player's own picture, flattened to one colour as the phone's media player does.
                IslandIconView(own, ink, 24.dp)
            } else {
                GlyphImage(action.glyphOrDefault(), ink, 24.dp)
            }
        }
    }
}

/**
 * A round 40 dp button in a 48 dp target: solid for answer and hang up, tonal for the rest.
 * A button of another app that comes with the app's own picture and no drawing of the Island's
 * is drawn with that picture, in the same ink.
 */
@Composable
internal fun RoundActionButton(
    action: IslandAction,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pending: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction)
    val pressed by interaction.collectIsPressedAsState()
    val solid = buttonAlpha(action, pending)
    // Answering and hanging up are the two buttons that must be impossible to confuse.
    val (fill, ink) = when (action.role) {
        IslandActionRole.DESTRUCTIVE -> SceneColors.Destructive to SceneColors.Ink
        IslandActionRole.POSITIVE -> SceneColors.Positive to SceneColors.Ink
        else -> buttonColors(action.role, accent, pressed)
    }
    Box(
        modifier = modifier
            .size(TouchTarget)
            .sceneButton(action, interaction, onClick, pending)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = solid
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(RoundButton).background(fill, CircleShape), contentAlignment = Alignment.Center) {
            val own = action.icon
            if (action.glyph == null && own != null) {
                IslandIconView(own, ink, 20.dp)
            } else {
                GlyphImage(action.glyphOrDefault(), ink, 22.dp)
            }
        }
    }
}

/**
 * The switches of the status card, spread across it. One that is on is filled the way the phone
 * fills its own. The black between two of them belongs to the nearer one, so a finger that just
 * misses does not land on the card, which would open the app.
 *
 * A tap flips a switch and a hold opens its controls. [open] is the one whose controls are open:
 * it wears a ring, and a tap on it folds them away.
 */
@Composable
internal fun SwitchRow(
    switches: List<IslandAction>,
    accent: Color,
    widthDp: Float,
    onAction: (String) -> Unit,
    open: String? = null,
    onHold: (String) -> Unit = {},
) {
    val size = IslandCards.switchDp(widthDp).dp
    val pitch = IslandCards.switchPitchDp(widthDp).dp
    val beside = (pitch - size) / 2
    Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset(x = -beside)) {
        for (switch in switches) key(switch.id) {
            SwitchButton(switch, accent, size, switch.id == open, Modifier.size(pitch, size), { onHold(switch.id) }) { onAction(switch.id) }
        }
    }
}

@Composable
private fun SwitchButton(action: IslandAction, accent: Color, size: Dp, open: Boolean, modifier: Modifier, onHold: () -> Unit, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction)
    val pressed by interaction.collectIsPressedAsState()
    val solid = buttonAlpha(action, pending = false)
    val on = action.toggle?.on == true
    val ring by animateFloatAsState(if (open) 1f else 0f, tween(140), label = "ring")
    val (fill, ink) = buttonColors(if (on) IslandActionRole.PRIMARY else IslandActionRole.NORMAL, accent, pressed)
    Box(
        modifier
            .semantics {
                role = Role.Switch
                contentDescription = action.label
                action.toggle?.let { stateDescription = it.spoken }
                if (!action.enabled) disabled()
            }
            // One that cannot be flipped now still has controls to open.
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onLongClickLabel = if (open) "Hide controls" else "Show controls",
                onLongClick = onHold,
                // The Island has a tick of its own for a hold.
                hapticFeedbackEnabled = false,
                onClick = { if (open) onHold() else if (action.enabled) onClick() },
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .drawBehind {
                if (ring > 0f) drawCircle(SceneColors.Ink, size.toPx() / 2f + RingGap.toPx(), alpha = ring, style = Stroke(RingWidth.toPx()))
            },
        Alignment.Center,
    ) {
        Box(Modifier.size(size).alpha(solid).background(fill, CircleShape), Alignment.Center) {
            GlyphImage(action.glyphOrDefault(), ink, SwitchGlyph)
        }
    }
}

private val SwitchGlyph = 24.dp

/** From a switch to the middle of the ring around it. The two together stay inside the black between two switches. */
private val RingGap = 3.dp
private val RingWidth = 2.dp

/**
 * A row of equal width tonal buttons in the order the app gave them: 36 dp tall to the eye,
 * 48 dp tall to the finger. A button on its own hugs its label and starts at the left edge the
 * text above it starts at. It is tonal: the filled style is for the one affirmative button
 * among several.
 *
 * The small drawings are all there or all left out. Where [widthDp], the width of the row, is
 * too little for one of the buttons to show its drawing beside its whole label, the row shows
 * words only: a label cut short to make room for a picture says less, and a row with a drawing
 * on one button and none on its neighbour looks like a mistake.
 */
@Composable
internal fun PillButtonRow(
    actions: List<IslandAction>,
    accent: Color,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
    pending: Set<String> = emptySet(),
    widthDp: Float = Float.MAX_VALUE,
) {
    val shown = actions.take(3)
    val glyphs = pillGlyphsFit(shown, widthDp)
    // Without drawings the words are all there is, so the row is shared by what each has to say.
    val share = if (glyphs && shown.any { it.glyph != null }) PillRowShare.Equal else pillRowShare(shown, widthDp)
    Row(
        modifier = modifier.fillMaxWidth().height(TouchTarget),
        horizontalArrangement = Arrangement.spacedBy(PillRowGap, Alignment.Start),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        shown.forEach { action ->
            // By its ID, so a button whose label the app swaps (Pause to Resume) stays the same
            // button and only its words fade over.
            key(action.id) {
                PillButton(
                    action = if (glyphs) action else action.copy(glyph = null),
                    accent = accent,
                    alone = shown.size == 1,
                    pending = action.id in pending,
                    onClick = { onAction(action.id) },
                    weight = share.weights?.getOrNull(shown.indexOf(action)) ?: 1f,
                    textScale = share.textScale,
                )
            }
        }
    }
}

/**
 * How a row of text buttons shares its width, and how large its words are.
 *
 * @property weights the width of each button in dp, or null for equal widths
 * @property textScale what the size of the labels is multiplied by, 1 for their own size
 */
internal class PillRowShare(val weights: List<Float>?, val textScale: Float) {
    companion object {
        val Equal = PillRowShare(null, 1f)
    }
}

/** The smallest a button's words are made before one of them is cut: 12 sp of the usual 14. */
internal const val PILL_TEXT_MIN_SCALE = 12f / 14f

/**
 * Shares a row of [widthDp] among buttons whose labels are [labelsDp] wide, so that no label
 * is cut while another button has room to spare:
 *
 * 1. Equal widths, where every label fits its equal share. That is the calm look and the rule.
 * 2. Otherwise each button gets what its label needs and the spare width is split evenly.
 * 3. Where the labels together are too wide for the row, their type is made smaller, down to
 *    [PILL_TEXT_MIN_SCALE] and no further.
 * 4. Only then is a label cut, between words, with the row shared by what each still needs.
 */
internal fun pillRowShare(
    labelsDp: List<Float>,
    widthDp: Float,
): PillRowShare {
    val count = labelsDp.size
    if (count < 2 || widthDp == Float.MAX_VALUE || widthDp <= 0f) return PillRowShare.Equal
    val room = widthDp - PillRowGap.value * (count - 1)
    // Half a dp of slack: a label that fits to the pixel must not be cut by rounding.
    val needs = labelsDp.map { it + 2f * PillSidePad.value + 0.5f }
    if (needs.all { it <= room / count }) return PillRowShare.Equal
    val spare = room - needs.sum()
    if (spare >= 0f) return PillRowShare(needs.map { it + spare / count }, 1f)
    val words = labelsDp.sum()
    val fits = (room - count * (2f * PillSidePad.value + 0.5f)) / words
    val scale = fits.coerceIn(PILL_TEXT_MIN_SCALE, 1f)
    val scaled = labelsDp.map { it * scale + 2f * PillSidePad.value + 0.5f }
    return PillRowShare(scaled.map { it * room / scaled.sum() }, scale)
}

/** [pillRowShare] for [shown], with each label measured as it will be drawn. */
@Composable
private fun pillRowShare(shown: List<IslandAction>, widthDp: Float): PillRowShare {
    if (shown.size < 2 || widthDp == Float.MAX_VALUE) return PillRowShare.Equal
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val density = LocalDensity.current
    val labels = shown.map { it.label }
    return remember(labels, widthDp, density.density, density.fontScale) {
        pillRowShare(
            labels.map { measurer.measure(it, SceneType.Button, softWrap = false, maxLines = 1, density = density).size.width / density.density },
            widthDp,
        )
    }
}

/** True when every button of a row that is [widthDp] wide has room for its drawing beside its whole label. */
@Composable
private fun pillGlyphsFit(shown: List<IslandAction>, widthDp: Float): Boolean {
    // One button hugs its label, so it always has the room.
    if (shown.size < 2 || shown.none { it.glyph != null } || widthDp == Float.MAX_VALUE) return true
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val density = LocalDensity.current
    val labels = shown.map { it.label to (it.glyph != null) }
    return remember(labels, widthDp, density.density, density.fontScale) {
        val slot = (widthDp - PillRowGap.value * (shown.size - 1)) / shown.size
        shown.filter { it.glyph != null }.all { action ->
            val label = measurer.measure(action.label, SceneType.Button, softWrap = false, maxLines = 1, density = density).size.width / density.density
            label + PillGlyph.value + PillGlyphGap.value + 2 * PillSidePad.value <= slot + 0.5f
        }
    }
}

private val PillRowGap = 8.dp
private val PillSidePad = 12.dp

/**
 * The ready answers under a message that was pulled open: small tonal pills in a row, the first
 * one on the left edge the text above starts at. Each is [IslandCards.REPLY_CHIP_DP] tall to the
 * eye and as tall as its row to the finger. A tap sends that answer, word for word.
 *
 * They are quieter than the buttons under them on purpose: neutral container, smaller words,
 * no drawing. A screen reader hears each as "Reply" followed by the answer, so it is clear that
 * a double tap sends it.
 */
@Composable
internal fun ReplyChipRow(
    chips: List<String>,
    modifier: Modifier = Modifier,
    /** What a screen reader says before each answer: [REPLY_CHIP_SPOKEN], or [REPLY_CHIP_EDIT_SPOKEN] where a tap does not send. */
    spoken: String = REPLY_CHIP_SPOKEN,
    onReply: (String) -> Unit,
) {
    Row(
        modifier = modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(IslandCards.REPLY_CHIP_GAP_DP.dp, Alignment.Start),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { text -> key(text) { ReplyChip(text, spoken) { onReply(text) } } }
    }
}

@Composable
private fun ReplyChip(text: String, spoken: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.95f)
    val pressed by interaction.collectIsPressedAsState()
    val (fill, ink) = buttonColors(IslandActionRole.NORMAL, Color.Unspecified, pressed)
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$spoken $text" }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .requiredHeight(IslandCards.REPLY_CHIP_DP.dp)
                .background(fill, CircleShape)
                .padding(horizontal = IslandCards.REPLY_CHIP_PAD_DP.dp),
            contentAlignment = Alignment.Center,
        ) {
            SceneText(text, SceneType.Compact.copy(color = ink))
        }
    }
}

/** What a screen reader says before a ready answer, so a double tap is known to send it. */
internal const val REPLY_CHIP_SPOKEN = "Reply"

/** The same for an answer its app wants changed first: a double tap puts it in the field and sends nothing. */
internal const val REPLY_CHIP_EDIT_SPOKEN = "Edit reply"

/**
 * The field an answer is typed into, where the buttons of a pulled open message stood: a tonal
 * stadium as tall as a text button, starting on the left edge everything in the card starts
 * at, and a round button of the same height after it whose circle ends on the card's right edge. The round button
 * closes the field while it is empty and sends once there is something to send. The keyboard's
 * own send key does the same.
 *
 * The field asks for the keyboard as soon as its window has the phone's attention, and again
 * whenever it gets it back. What is typed is [draft] and lives with the caller, in the
 * composition only. A screen reader hears the field by the app's hint, or "Reply", and finds
 * "Close reply" among its actions.
 */
@Composable
internal fun ReplyRow(
    draft: TextFieldValue,
    onDraft: (TextFieldValue) -> Unit,
    hint: String?,
    accent: Color,
    onSend: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tones = LocalSceneTones.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    // Only once the window is the one the phone listens to: a keyboard asked for before that is not shown.
    LaunchedEffect(windowFocused) {
        if (!windowFocused) return@LaunchedEffect
        try {
            focus.requestFocus()
        } catch (_: IllegalStateException) {
            // Not laid out yet; the next change of window focus asks again.
        }
        keyboard?.show()
    }
    DisposableEffect(Unit) { onDispose { keyboard?.hide() } }
    // From nothing on the first frame, so the field fades in where the buttons were.
    val started = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started.value = true }
    val appear by animateFloatAsState(
        targetValue = if (started.value) 1f else 0f,
        animationSpec = tween(if (LocalMotion.current.calm) 120 else 180),
        label = "replyField",
    )
    val hasText = draft.text.isNotBlank()
    val placeholder = hint?.trim()?.takeIf { it.isNotEmpty() && it.length <= REPLY_HINT_MAX_CHARS } ?: REPLY_FIELD_HINT
    val style = ReplyFieldType.copy(color = tones.onContainer)
    Row(modifier.fillMaxSize().graphicsLayer { alpha = appear }, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .weight(1f)
                .height(PillButtonHeight)
                .background(tones.container, CircleShape)
                .padding(horizontal = IslandCards.REPLY_FIELD_PAD_DP.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            // Typed past the end, the line scrolls along under the caret. What has run out at
            // the start fades away there, as cut text does everywhere else, and is not sliced
            // through the middle of a letter.
            val typedLayout = remember { mutableStateOf<TextLayoutResult?>(null) }
            BasicTextField(
                value = draft,
                onValueChange = onDraft,
                onTextLayout = { typedLayout.value = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        val typed = typedLayout.value ?: return@drawWithContent
                        val room = size.width - ReplyCaretRoom.toPx()
                        if (typed.size.width <= room + 0.5f) return@drawWithContent
                        // The line follows the caret: with the caret past the end of the field
                        // the start has run out to the left, otherwise the rest waits to the right.
                        val caret = typed.getCursorRect(draft.selection.end.coerceIn(0, typed.layoutInput.text.length)).right
                        val fade = ReplyFieldFade.toPx().coerceAtMost(size.width / 3f)
                        if (caret > room) {
                            drawRect(
                                brush = Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = 0f, endX = fade),
                                size = Size(fade, size.height),
                                blendMode = BlendMode.DstIn,
                            )
                        } else {
                            drawRect(
                                brush = Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = size.width - fade, endX = size.width),
                                topLeft = Offset(size.width - fade, 0f),
                                size = Size(fade, size.height),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                    }
                    // Room after the last letter, so the caret does not touch it.
                    .padding(end = ReplyCaretRoom)
                    .focusRequester(focus)
                    .testTag(REPLY_FIELD_TAG)
                    .semantics {
                        contentDescription = placeholder
                        customActions = listOf(
                            CustomAccessibilityAction(REPLY_CLOSE_SPOKEN) {
                                onClose()
                                true
                            },
                        )
                    },
                singleLine = true,
                textStyle = style,
                cursorBrush = SolidColor(accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (hasText) onSend(draft.text) }),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        // Moved clear of the caret, which stands at the start of an empty field
                        // and would otherwise cover the stem of the first letter.
                        if (draft.text.isEmpty()) {
                            SceneText(placeholder, style.copy(color = tones.onContainer.copy(alpha = 0.6f)), Modifier.padding(start = ReplyHintShift))
                        }
                        field()
                    }
                },
            )
        }
        // The circle, not its larger target, ends on the right edge the card's rows share and
        // stands REPLY_FIELD_GAP_DP from the field. The target reaches over both.
        val clearOfTarget = Modifier.layout { measurable, constraints ->
            val button = measurable.measure(constraints)
            layout(button.width - (2f * ReplyButtonSlackDp - IslandCards.REPLY_FIELD_GAP_DP).dp.roundToPx(), button.height) {
                button.place((IslandCards.REPLY_FIELD_GAP_DP - ReplyButtonSlackDp).dp.roundToPx(), 0)
            }
        }
        ReplyRoundButton(hasText, accent, clearOfTarget) { if (hasText) onSend(draft.text) else onClose() }
    }
}

private val ReplyFieldFade = 14.dp
internal val ReplyCaretRoom = 3.dp
private val ReplyHintShift = 5.dp

/** Close while the field is empty, send once it is not: a circle as tall as the field beside it, in a 48 dp target. */
@Composable
private fun ReplyRoundButton(send: Boolean, accent: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction)
    val pressed by interaction.collectIsPressedAsState()
    val (fill, ink) = buttonColors(if (send) IslandActionRole.PRIMARY else IslandActionRole.NORMAL, accent, pressed)
    Box(
        modifier = modifier
            .size(TouchTarget)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (send) REPLY_SEND_SPOKEN else REPLY_CLOSE_SPOKEN }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(PillButtonHeight).background(fill, CircleShape), contentAlignment = Alignment.Center) {
            GlyphImage(if (send) IslandGlyph.SEND else IslandGlyph.CLOSE, ink, 20.dp)
        }
    }
}

/** The part of the round button's target, on each side, that only exists for the finger. */
private const val ReplyButtonSlackDp = (IslandCards.TOUCH_ROW_DP - IslandCards.PILL_BUTTON_DP) / 2f

/** What is typed, and the hint before it: the size of a title in the face of running text. */
private val ReplyFieldType = SceneType.style(IslandSizing.TITLE_SP.sp, lineHeight = IslandSizing.TITLE_LINE_SP.sp)

/** What the empty field says, and what a screen reader calls it, where the app gave no hint. */
internal const val REPLY_FIELD_HINT = "Reply"

/** A hint longer than this is a sentence and would be cut short in the field: the plain word is shown instead. */
private const val REPLY_HINT_MAX_CHARS = 24

internal const val REPLY_SEND_SPOKEN = "Send"
internal const val REPLY_CLOSE_SPOKEN = "Close reply"

/** Finds the reply field in tests. */
internal const val REPLY_FIELD_TAG = "island-reply-field"

/**
 * The one button of a status, at the end of a wing. To the eye it is a pill as tall as the [row]
 * allows with [IslandCards.CHIP_CLEAR_DP] of black above and below it, up to [IslandCards.CHIP_DP].
 * To the finger it is [touch] tall: the whole row, and at
 * least [IslandCards.CHIP_TOUCH_DP] even where the row itself is shorter.
 */
@Composable
internal fun WingChip(action: IslandAction, row: Dp, touch: Dp, pending: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.94f)
    val pressed by interaction.collectIsPressedAsState()
    val solid = buttonAlpha(action, pending)
    val (fill, ink) = buttonColors(if (action.role == IslandActionRole.PRIMARY) IslandActionRole.NORMAL else action.role, Color.Unspecified, pressed)
    Box(
        modifier = Modifier
            .height(touch)
            .widthIn(min = TouchTarget)
            .sceneButton(action, interaction, onClick, pending)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = solid
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(IslandCards.chipHeightDp(row.value).dp)
                .background(fill, CircleShape)
                .padding(horizontal = IslandCards.CHIP_PAD_DP.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            action.glyph?.let { GlyphImage(it, ink, 16.dp) }
            SceneText(action.label, SceneType.Compact.copy(color = ink))
        }
    }
}

@Composable
private fun RowScope.PillButton(
    action: IslandAction,
    accent: Color,
    alone: Boolean,
    pending: Boolean,
    onClick: () -> Unit,
    weight: Float = 1f,
    textScale: Float = 1f,
) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.96f)
    val pressed by interaction.collectIsPressedAsState()
    val solid = buttonAlpha(action, pending)
    val role = if (alone && action.role == IslandActionRole.PRIMARY) IslandActionRole.NORMAL else action.role
    val (fill, ink) = buttonColors(role, accent, pressed)
    Box(
        modifier = (if (alone) Modifier.weight(1f, fill = false) else Modifier.weight(weight.coerceAtLeast(1f)))
            .fillMaxHeight()
            .sceneButton(action, interaction, onClick, pending)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = solid
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = (if (alone) Modifier.widthIn(min = IslandCards.LONE_BUTTON_MIN_DP.dp) else Modifier.fillMaxWidth())
                .requiredHeight(PillButtonHeight)
                .background(fill, CircleShape)
                .padding(horizontal = if (alone) IslandCards.LONE_BUTTON_PAD_DP.dp else PillSidePad),
            contentAlignment = Alignment.Center,
        ) {
            PillLabel(action, ink, textScale)
        }
    }
}

private val PillGlyph = 18.dp
private val PillGlyphGap = 6.dp

/**
 * The inside of a text button: the small drawing, when the button has one, and the label. The
 * words come first: a label that would be cut short beside its drawing gets the drawing's room.
 * [PillButtonRow] decides that for a whole row; this is the same rule for a button measured on
 * its own. A label that is cut all the same is cut between words.
 */
@Composable
private fun PillLabel(action: IslandAction, ink: Color, textScale: Float = 1f) {
    val glyph = action.glyph
    val type = SceneType.Button.copy(color = ink).let { if (textScale < 1f) it.copy(fontSize = it.fontSize * textScale) else it }
    Layout(
        content = {
            FadingText(action.label, type, words = true)
            if (glyph != null) GlyphImage(glyph, ink, PillGlyph)
        },
    ) { measurables, constraints ->
        val room = constraints.maxWidth
        val beside = if (measurables.size > 1) PillGlyph.roundToPx() + PillGlyphGap.roundToPx() else 0
        val wanted = measurables[0].maxIntrinsicWidth(constraints.maxHeight)
        val drawn = beside > 0 && (room == Constraints.Infinity || wanted + beside <= room)
        val used = if (drawn) beside else 0
        val label = measurables[0].measure(
            Constraints(maxWidth = if (room == Constraints.Infinity) Constraints.Infinity else (room - used).coerceAtLeast(0)),
        )
        val picture = if (drawn) measurables[1].measure(Constraints()) else null
        val width = used + label.width
        val height = max(label.height, picture?.height ?: 0)
        layout(width, height) {
            picture?.placeRelative(0, (height - picture.height) / 2)
            label.placeRelative(used, (height - label.height) / 2)
        }
    }
}

/** A rounded progress bar. An unknown amount shows a highlight sweeping along the track. */
@Composable
internal fun LinearProgress(
    progress: IslandProgress,
    accent: Color,
    modifier: Modifier = Modifier,
    height: Dp = IslandCards.BAR_DP.dp,
) {
    val track = LocalSceneTones.current.track
    val live by rememberLiveFraction(progress)
    val fraction = live
    val reduceMotion = LocalMotion.current.calm
    val shown = remember { Animatable(fraction ?: 0f) }
    LaunchedEffect(fraction, reduceMotion) {
        if (fraction != null) shown.animateTo(fraction, if (reduceMotion) tween(160) else spring(stiffness = 200f))
    }
    val sweep = remember { mutableFloatStateOf(0f) }
    if (fraction == null) {
        LaunchedEffect(reduceMotion) {
            // Calm motion slows the sweep right down but keeps it, so the bar never looks stuck.
            val period = if (reduceMotion) 3200L else 1400L
            val start = withFrameNanos { it }
            while (true) withFrameNanos { sweep.floatValue = ((it - start) / 1_000_000L % period) / period.toFloat() }
        }
    }
    Canvas(modifier.fillMaxWidth().height(height)) {
        val radius = CornerRadius(size.height / 2f)
        drawRoundRect(track, cornerRadius = radius)
        if (fraction == null) {
            val segment = size.width * 0.34f
            val left = -segment + (size.width + segment) * sweep.floatValue
            val start = left.coerceAtLeast(0f)
            val end = (left + segment).coerceAtMost(size.width)
            if (end - start > size.height) {
                drawRoundRect(accent, Offset(start, 0f), Size(end - start, size.height), radius)
            }
        } else {
            val width = (size.width * shown.value.coerceIn(0f, 1f)).coerceAtLeast(if (shown.value > 0.004f) size.height else 0f)
            if (width > 0f) drawRoundRect(accent, size = Size(width, size.height), cornerRadius = radius)
        }
    }
}

/**
 * Elapsed time, a slim bar and the time left, on one line. When the player allows it the bar can
 * be dragged or tapped; the new position is reported once, when the finger lifts.
 */
@Composable
internal fun SeekRow(playback: IslandProgress.Playback, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val live by rememberPlaybackPosition(playback)
    val duration = playback.durationMs.coerceAtLeast(0L)
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    // After a seek the player takes a moment to report the new position. Hold the chosen spot
    // until it does, so the thumb does not snap back and forth.
    var pendingMs by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(playback) { pendingMs = null }
    LaunchedEffect(pendingMs) {
        if (pendingMs != null) {
            delay(1500L)
            pendingMs = null
        }
    }
    val positionMs = dragFraction?.let { (it * duration).toLong() } ?: pendingMs ?: live
    val fraction = if (duration > 0L) (positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val elapsed = formatClock(positionMs / 1000L)
    val total = formatClock(duration / 1000L)
    val seekable = playback.seekable && duration > 0L
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentDuration by rememberUpdatedState(duration)

    fun commit(target: Float) {
        val ms = (target.coerceIn(0f, 1f) * currentDuration).toLong()
        pendingMs = ms
        currentOnSeek(ms)
    }

    Row(modifier = modifier.fillMaxWidth().height(IslandCards.SEEK_ROW_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        SceneText(elapsed, SceneType.Caption, Modifier.widthIn(min = SlimBarEnd))
        SlimSlider(
            fraction = fraction,
            enabled = seekable,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = SlimBarPad)
                .semantics {
                    contentDescription = "Playback position"
                    stateDescription = "$elapsed of $total"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    if (seekable) {
                        setProgress { value ->
                            commit(value)
                            true
                        }
                    }
                },
            // The new position is reported once, when the finger lifts.
            onDrag = { at, _ -> dragFraction = at },
            onLift = { at ->
                if (at != null) commit(at)
                dragFraction = null
            },
        )
        SceneText(
            "-" + formatClock(((duration - positionMs).coerceAtLeast(0L) + 999L) / 1000L),
            SceneType.Caption.copy(textAlign = TextAlign.End),
            Modifier.widthIn(min = 30.dp),
        )
    }
}

/** The room at each end of a slim bar: a clock beside the seek bar, a small drawing beside the volume. */
private val SlimBarEnd = 30.dp

/** Between a slim bar and what stands at its ends. */
private val SlimBarPad = 8.dp

/**
 * The slim bar under a finger: a 4 dp track that grows to 6 dp while it is held, the part up to
 * [fraction] filled in [color], and a thumb when it is [enabled]. It only draws and follows the
 * finger; what the position means is the caller's.
 *
 * [onDrag] hears where the finger is, from 0 to 1, with the time of that touch in milliseconds.
 * [onLift] hears where it lifted, or null when the touch was cut short. It is always called
 * once after [onDrag] was, so a caller can let go of what it held for the drag.
 *
 * A bar that takes the whole touch ([sideways] false) follows the finger from the moment it
 * lands. A [sideways] one waits to see where the finger goes: along the bar it is a drag, up or
 * down it is left to the card, which closes or stretches as it would from anywhere else, and a
 * finger that lifts where it landed is a tap that jumps there. Either way the landing is taken,
 * so a tap on the bar is never a tap on the card.
 *
 * With a [thickness] the bar is that thick and its rounded end is the thumb.
 */
@Composable
private fun SlimSlider(
    fraction: Float,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    color: Color = SceneColors.Ink,
    sideways: Boolean = false,
    thickness: Dp? = null,
    onDrag: (Float, Long) -> Unit,
    onLift: (Float?) -> Unit,
) {
    var held by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(
        targetValue = if (held) 1f else 0f,
        animationSpec = if (LocalMotion.current.calm) tween(120) else spring(dampingRatio = 0.7f, stiffness = 600f),
        label = "thumb",
    )
    val currentDrag by rememberUpdatedState(onDrag)
    val currentLift by rememberUpdatedState(onLift)
    val trackColor = LocalSceneTones.current.track
    val touch = if (enabled) {
        // Keyed on nothing that changes under the finger: a new value must not abort the drag.
        Modifier.pointerInput(sideways) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                fun at(x: Float) = if (size.width > 0) (x / size.width).coerceIn(0f, 1f) else 0f
                var last: Float? = null
                var lifted = false
                var started = false
                try {
                    if (sideways) {
                        val slop = viewConfiguration.touchSlop
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                            if (!change.pressed) {
                                // Lifted where it landed: a tap, unless the system took the touch away.
                                if (change.isConsumed) return@awaitEachGesture
                                started = true
                                last = at(change.position.x)
                                currentDrag(last, change.uptimeMillis)
                                lifted = true
                                return@awaitEachGesture
                            }
                            val dx = change.position.x - down.position.x
                            val dy = change.position.y - down.position.y
                            if (abs(dx) >= slop && abs(dx) > abs(dy)) {
                                change.consume()
                                started = true
                                held = true
                                last = at(change.position.x)
                                currentDrag(last, change.uptimeMillis)
                                break
                            }
                            // Up or down: the card's own gesture, which sees these moves too.
                            if (abs(dy) >= slop) return@awaitEachGesture
                        }
                    } else {
                        started = true
                        held = true
                        last = at(down.position.x)
                        currentDrag(last, down.uptimeMillis)
                    }
                    lifted = drag(down.id) { change ->
                        change.consume()
                        last = at(change.position.x)
                        currentDrag(last, change.uptimeMillis)
                    }
                } finally {
                    // Also when the gesture is cut short, or the thumb would stay pinned where
                    // the finger last was.
                    held = false
                    if (started) currentLift(last.takeIf { lifted })
                }
            }
        }
    } else {
        Modifier
    }
    Canvas(modifier.then(touch)) {
        val track = thickness?.toPx() ?: (4.dp.toPx() + 2.dp.toPx() * grow)
        val y = (size.height - track) / 2f
        val radius = CornerRadius(track / 2f)
        drawRoundRect(trackColor, Offset(0f, y), Size(size.width, track), radius)
        val filled = size.width * fraction.coerceIn(0f, 1f)
        if (filled > 0.5f) {
            drawRoundRect(color, Offset(0f, y), Size(filled.coerceAtLeast(track), track), radius)
        }
        if (enabled && thickness == null) {
            val thumb = 4.dp.toPx() + 4.dp.toPx() * grow
            drawCircle(color, thumb, Offset(filled.coerceIn(thumb, size.width - thumb), size.height / 2f))
        }
    }
}

/** How long a level the finger chose is held on the bar while its owner has not reported it yet. */
private const val LEVEL_HOLD_MS = 1500L

/**
 * A level on a slim bar, dragged or tapped. The owner hears every whole step while the finger
 * moves, but never more often than every [gapMs], and once more when the finger lifts, so what
 * is set in the end is where the finger was. A step is never reported twice in one touch.
 *
 * The bar runs from nothing to the level's highest value. [min] is the lowest value that can be
 * chosen: the left end of the bar gives that.
 */
@Composable
internal fun LevelBar(
    level: IslandLevel,
    name: String,
    onLevel: (Int) -> Unit,
    modifier: Modifier = Modifier,
    min: Int = 0,
    color: Color = SceneColors.Ink,
    gapMs: Long = 0L,
    thickness: Dp? = null,
) {
    val max = level.max.coerceAtLeast(1)
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    // After the lift the owner takes a moment to report the new level. Hold the chosen one until
    // it does, so the thumb does not snap back and forth. An owner that refuses reports nothing,
    // and the thumb then goes back to where things really stand.
    var pending by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(level) { pending = null }
    LaunchedEffect(pending) {
        if (pending != null) {
            delay(LEVEL_HOLD_MS)
            pending = null
        }
    }
    val sent = remember { LevelSent() }
    val currentOnLevel by rememberUpdatedState(onLevel)
    val currentMax by rememberUpdatedState(max)
    val lowest = min.coerceIn(0, max)
    val value = dragFraction?.let { IslandCards.levelAt(it, lowest, max) } ?: pending ?: level.value.coerceIn(0, max)
    // Under the finger the bar follows the finger, but never below the lowest level there is.
    val fraction = (dragFraction ?: (value.toFloat() / max)).coerceIn(lowest.toFloat() / max, 1f)
    val percent = IslandCards.levelPercentLabel(IslandLevel(value, max)).removeSuffix("%")

    SlimSlider(
        fraction = fraction,
        enabled = true,
        color = color,
        sideways = true,
        thickness = thickness,
        modifier = modifier.semantics {
            contentDescription = name
            stateDescription = "$percent percent"
            progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            setProgress { wanted ->
                val target = IslandCards.levelAt(wanted, lowest, currentMax)
                if (target != value) {
                    pending = target
                    currentOnLevel(target)
                }
                true
            }
        },
        onDrag = { at, uptime ->
            dragFraction = at
            val target = IslandCards.levelAt(at, lowest, currentMax)
            if (target != sent.value && (sent.value == null || uptime - sent.at >= gapMs)) {
                sent.value = target
                sent.at = uptime
                currentOnLevel(target)
            }
        },
        onLift = { at ->
            if (at != null) {
                val target = IslandCards.levelAt(at, lowest, currentMax)
                pending = target
                if (target != sent.value) currentOnLevel(target)
            }
            sent.value = null
            dragFraction = null
        },
    )
}

/** What a [LevelBar] last told its owner during the touch in progress. */
private class LevelSent {
    var value: Int? = null
    var at = 0L
}

/** A speaker that plays somewhere else answers slowly: this often at most while the finger moves. */
private const val VOLUME_GAP_MS = 100L

/**
 * The volume of the speaker or screen a player casts to: a quiet speaker, the bar, a loud
 * speaker. It stands under the seek bar and shares its left and right edges with it.
 */
@Composable
internal fun VolumeRow(level: IslandLevel, onLevel: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth().height(IslandCards.SEEK_ROW_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(SlimBarEnd), contentAlignment = Alignment.CenterStart) {
            GlyphImage(IslandGlyph.VOLUME_LOW, SceneColors.InkTertiary, 14.dp)
        }
        LevelBar(
            level = level,
            name = "Volume",
            onLevel = onLevel,
            modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = SlimBarPad),
            gapMs = VOLUME_GAP_MS,
        )
        Box(Modifier.width(SlimBarEnd), contentAlignment = Alignment.CenterEnd) {
            GlyphImage(IslandGlyph.VOLUME_HIGH, SceneColors.InkTertiary, 14.dp)
        }
    }
}

/**
 * The brightness of the flashlight, with its one button at the end of the same row: the bar
 * starts at the card's left edge and the button ends at its right edge. The faintest level is
 * still on, so the bar cannot be dragged to nothing; the button is how it goes off.
 */
@Composable
internal fun BrightnessRow(
    level: IslandLevel,
    action: IslandAction?,
    accent: Color,
    onLevel: (Int) -> Unit,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth().height(TouchTarget), verticalAlignment = Alignment.CenterVertically) {
        LevelBar(
            level = level,
            name = "Brightness",
            onLevel = onLevel,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            min = 1,
            color = accent,
        )
        if (action != null) {
            Spacer(Modifier.width(12.dp))
            EndPill(action) { onAction(action.id) }
        }
    }
}

/** A tonal text button at the end of a row that something else fills: 36 dp to the eye, the row to the finger. */
@Composable
internal fun EndPill(action: IslandAction, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.96f)
    val pressed by interaction.collectIsPressedAsState()
    val solid = buttonAlpha(action, pending = false)
    // Tonal, like a button on its own under a text: it is the only button there is.
    val role = if (action.role == IslandActionRole.PRIMARY) IslandActionRole.NORMAL else action.role
    val (fill, ink) = buttonColors(role, Color.Unspecified, pressed)
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .sceneButton(action, interaction, onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = solid
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .requiredHeight(PillButtonHeight)
                .background(fill, CircleShape)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            SceneText(action.label, SceneType.Button.copy(color = ink))
        }
    }
}

/**
 * Where the sound is going, at the end of the music card's title row: a small tonal circle with
 * the drawing of the output in use. It is quieter than the play button, because it leaves the
 * card for the phone's own output switcher. To the finger it is 48 dp wide and as tall as its
 * row; the circle ends on the card's right edge.
 */
@Composable
internal fun OutputButton(action: IslandAction, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.9f)
    val pressed by interaction.collectIsPressedAsState()
    val tones = LocalSceneTones.current
    Box(
        modifier = modifier
            .width(TouchTarget)
            .fillMaxHeight()
            .sceneButton(action, interaction, onClick),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            Modifier
                .size(IslandCards.OUTPUT_BUTTON_DP.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    alpha = if (action.enabled) 1f else DISABLED_ALPHA
                }
                .background(if (pressed) tones.containerPressed else tones.container, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            GlyphImage(action.glyphOrDefault(), tones.onContainer, 18.dp)
        }
    }
}

/** How much of a stretch or point that the bar has not reached yet still shows. */
private const val UNREACHED_ALPHA = 0.34f

/**
 * A progress bar in coloured stretches with gaps between them, as Android 16 draws a ride or a
 * delivery: points are dots on the bar, the tracker icon rides along at the current position,
 * and the start and end icons sit at the two ends. An unknown amount sweeps a highlight along
 * the one stretch there is.
 */
@Composable
internal fun SegmentedProgress(bar: IslandSegmentedProgress, modifier: Modifier = Modifier) {
    val reduceMotion = LocalMotion.current.calm
    val shown = remember { Animatable(bar.fraction) }
    LaunchedEffect(bar.fraction, reduceMotion) {
        shown.animateTo(bar.fraction, if (reduceMotion) tween(160) else spring(stiffness = 200f))
    }
    val sweep = remember { mutableFloatStateOf(0f) }
    if (bar.indeterminate) {
        LaunchedEffect(reduceMotion) {
            val period = if (reduceMotion) 3200L else 1400L
            val start = withFrameNanos { it }
            while (true) withFrameNanos { sweep.floatValue = ((it - start) / 1_000_000L % period) / period.toFloat() }
        }
    }
    val trackerImage = rememberImage(bar.trackerIcon)
    val startImage = rememberImage(bar.startIcon)
    val endImage = rememberImage(bar.endIcon)

    Canvas(modifier.fillMaxSize()) {
        // Another app owns these bitmaps and may recycle them between two frames.
        val tracker = trackerImage.takeUnless { bar.trackerIcon?.isRecycled == true }
        val startIcon = startImage.takeUnless { bar.startIcon?.isRecycled == true }
        val endIcon = endImage.takeUnless { bar.endIcon?.isRecycled == true }
        val thickness = IslandCards.BAR_DP.dp.toPx()
        val radius = CornerRadius(thickness / 2f)
        val centreY = size.height / 2f
        val top = centreY - thickness / 2f
        val endSize = min(size.height, IslandCards.ICON_BAR_DP.dp.toPx())
        val endGap = 6.dp.toPx()
        val left = if (startIcon != null) endSize + endGap else 0f
        val right = size.width - if (endIcon != null) endSize + endGap else 0f
        if (right <= left) return@Canvas

        fun icon(image: ImageBitmap, centreX: Float, side: Float) = drawImage(
            image = image,
            dstOffset = IntOffset((centreX - side / 2f).roundToInt(), (centreY - side / 2f).roundToInt()),
            dstSize = IntSize(side.roundToInt(), side.roundToInt()),
        )
        // The ends are badges, whatever shape the app's picture is: round, and centred on the bar.
        fun badge(image: ImageBitmap, centreX: Float) {
            val circle = Path().apply { addOval(Rect(Offset(centreX, centreY), endSize / 2f)) }
            clipPath(circle) { icon(image, centreX, endSize) }
        }
        startIcon?.let { badge(it, endSize / 2f) }
        endIcon?.let { badge(it, size.width - endSize / 2f) }

        if (bar.indeterminate) {
            val colour = Color(bar.segments.first().color)
            drawRoundRect(colour.copy(alpha = UNREACHED_ALPHA), Offset(left, top), Size(right - left, thickness), radius)
            val length = (right - left) * 0.34f
            val head = left - length + (right - left + length) * sweep.floatValue
            val from = head.coerceAtLeast(left)
            val to = (head + length).coerceAtMost(right)
            if (to - from > thickness) drawRoundRect(colour, Offset(from, top), Size(to - from, thickness), radius)
            return@Canvas
        }

        // Segments share the bar in proportion to their lengths, less the gaps between them.
        val gap = if (bar.segments.size > 1) 3.dp.toPx() else 0f
        val scale = (right - left - gap * (bar.segments.size - 1)).coerceAtLeast(0f) / bar.max
        val starts = FloatArray(bar.segments.size)
        var cursor = left
        for ((index, segment) in bar.segments.withIndex()) {
            starts[index] = cursor
            cursor += segment.length * scale + gap
        }

        /** Where a position in the bar's own units falls, skipping over the gaps. */
        fun xOf(position: Float): Float {
            var passed = 0
            for ((index, segment) in bar.segments.withIndex()) {
                if (position <= passed + segment.length || index == bar.segments.lastIndex) {
                    return starts[index] + (position - passed) * scale
                }
                passed += segment.length
            }
            return right
        }

        val reached = shown.value.coerceIn(0f, 1f) * bar.max
        val reachedX = xOf(reached)
        for ((index, segment) in bar.segments.withIndex()) {
            val colour = Color(segment.color)
            val from = starts[index]
            val width = segment.length * scale
            if (!bar.styledByProgress) {
                drawRoundRect(colour, Offset(from, top), Size(width, thickness), radius)
                continue
            }
            drawRoundRect(colour.copy(alpha = UNREACHED_ALPHA), Offset(from, top), Size(width, thickness), radius)
            val filled = (reachedX - from).coerceIn(0f, width)
            if (filled > 0.5f) {
                clipRect(left = from, top = 0f, right = from + filled, bottom = size.height) {
                    drawRoundRect(colour, Offset(from, top), Size(width, thickness), radius)
                }
            }
        }

        val dot = 3.dp.toPx()
        val halo = 1.dp.toPx()
        for (point in bar.points) {
            val x = xOf(point.position.toFloat()).coerceIn(left + dot, right - dot)
            val ahead = bar.styledByProgress && point.position > reached
            drawCircle(Color.Black, dot + halo, Offset(x, centreY))
            drawCircle(Color(point.color).copy(alpha = if (ahead) 0.5f else 1f), dot, Offset(x, centreY))
        }

        if (tracker != null) {
            val side = min(size.height, IslandCards.TRACKER_BAR_DP.dp.toPx())
            icon(tracker, reachedX.coerceIn(left + side / 2f, right - side / 2f), side)
        } else if (!bar.styledByProgress) {
            // Nothing else says where along the bar things stand.
            val thumb = 4.dp.toPx()
            val x = reachedX.coerceIn(left + thumb, right - thumb)
            drawCircle(Color.Black, thumb + halo, Offset(x, centreY))
            drawCircle(SceneColors.Ink, thumb, Offset(x, centreY))
        }
    }
}
