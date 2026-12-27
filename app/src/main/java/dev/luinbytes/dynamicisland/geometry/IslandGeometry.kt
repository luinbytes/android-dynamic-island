package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.statusbar.AppStack
import dev.luinbytes.dynamicisland.statusbar.RestingClock
import dev.luinbytes.dynamicisland.statusbar.RestingContent
import dev.luinbytes.dynamicisland.statusbar.StatusEnd
import dev.luinbytes.dynamicisland.statusbar.StatusRequest
import dev.luinbytes.dynamicisland.statusbar.StatusStart
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A rectangle in physical pixels, in the coordinate space of the display's current rotation. */
data class RectPx(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isEmpty: Boolean get() = width <= 0f || height <= 0f

    fun offset(dx: Float, dy: Float) = RectPx(left + dx, top + dy, right + dx, bottom + dy)

    fun inset(dx: Float, dy: Float) = RectPx(left + dx, top + dy, right - dx, bottom - dy)

    fun union(other: RectPx) = RectPx(
        min(left, other.left),
        min(top, other.top),
        max(right, other.right),
        max(bottom, other.bottom),
    )

    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom

    fun intersects(other: RectPx): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    fun overlapsHorizontally(other: RectPx): Boolean = left < other.right && other.left < right

    companion object {
        val Zero = RectPx(0f, 0f, 0f, 0f)
    }
}

/**
 * Everything the geometry needs to know about one display, read from the platform by
 * `DisplayProbe` or supplied by a preset. No Android types, so it can be tested on the JVM.
 */
data class DisplaySpec(
    val widthPx: Int,
    val heightPx: Int,
    /** Pixels per dp. */
    val density: Float,
    /** Surface rotation, 0 to 3. */
    val rotation: Int = 0,
    val statusBarHeightPx: Int = 0,
    /** `DisplayCutout.getBoundingRects()`. Often a coarse approximation that reaches the edge. */
    val cutouts: List<RectPx> = emptyList(),
    /** Bounds of `DisplayCutout.getCutoutPath()` on API 31+: the true outline of the sensor. */
    val cutoutPathBounds: RectPx? = null,
    val name: String = "",
    /** Radius of the display's own top corners from `RoundedCorner` on API 31+, or null when unknown. */
    val cornerRadiusPx: Float? = null,
    /** The system text scale. Card heights follow it, within the limits of [IslandSizing.fontScale]. */
    val fontScale: Float = 1f,
    /**
     * `WindowInsets.getPrivacyIndicatorBounds()` on API 31+: the most room Android's own camera
     * and microphone indicator may take, in this rotation. Null when the phone does not say.
     */
    val privacyIndicator: RectPx? = null,
    /**
     * True while a camera or the microphone has been in use for a moment, which is when that
     * indicator rests as a dot. Only then does [privacyIndicator] change anything: see
     * [IslandGeometry.privacyDot].
     */
    val sensorsInUse: Boolean = false,
) {
    /**
     * A phone turned on its side: wider than tall and less than 600 dp tall.
     *
     * Tablets and unfolded foldables are wide in their natural orientation and have room for the
     * Island, so they never count, whichever way they are held. This is deliberate and it has two
     * consequences: their top cutout is still classified and wrapped when they are wide, and
     * [GeometryTuning.landscapeMode] changes nothing on them. Anything that describes
     * that setting to the user should say it applies to phones.
     */
    val isLandscape: Boolean get() = widthPx > heightPx && heightPx / density < 600f

    fun dp(value: Float): Float = value * density
}

enum class CutoutKind {
    /** No usable top cutout: under-display camera, a bezel, a pop-up camera, or landscape. */
    NONE,

    /** A round punch hole near the centre. */
    CENTER_HOLE,

    /** A wide, floating, pill-shaped cutout near the centre (dual camera, or an iPhone-style pill). */
    CENTER_PILL,

    /** A narrow notch joined to the top edge: teardrop, waterdrop or U shape. */
    NOTCH,

    /** A wide notch joined to the top edge. */
    WIDE_NOTCH,

    /** A punch hole or small pill near the left or right corner. */
    CORNER_HOLE,
}

enum class CutoutSide { CENTER, LEFT, RIGHT }

/**
 * A punch hole camera on the short edge of a phone turned on its side, which is the left or
 * the right edge of the display as it is held. See [IslandGeometry.sideCutout].
 */
data class SideCutout(
    /** The hole itself, in the display's current rotation. */
    val sensor: RectPx,
    /** The edge it sits by: [CutoutSide.LEFT] or [CutoutSide.RIGHT], never the centre. */
    val side: CutoutSide,
)

/** Which way the body runs. */
enum class IslandOrientation {
    /** Along the top edge: content left and right of the camera. Every layout but the slim one. */
    HORIZONTAL,

    /**
     * Upright beside a side camera, for [LandscapeMode.SLIM]: [IslandLayout.leading] is the slot
     * above the camera and [IslandLayout.trailing] the slot below it. No body and no bubbles.
     */
    VERTICAL,
}

/** The classified top cutout. [sensor] is the area the Island must always keep covered. */
data class CutoutInfo(
    val kind: CutoutKind,
    val side: CutoutSide,
    val sensor: RectPx?,
    /**
     * True when the sensor is joined to the top edge, so the Island grows out of the edge. Such a
     * body cannot be moved up. Moved down it lets go of the edge and floats, which is the way
     * out for a punch hole that is reported as joined: see [IslandGeometry.detachedByOffset].
     */
    val attachedToTop: Boolean,
)

/** What the renderer wants to lay out. Widths are content hints in dp. */
data class LayoutRequest(
    val mode: IslandPresentation,
    val leadingDp: Float = IslandSizing.ICON_DP,
    /** Zero when there is nothing to show on the trailing side; the body then ends at the sensor. */
    val trailingDp: Float = IslandSizing.ICON_DP,
    /** Detached activities beside the pill, 0 to 2. */
    val bubbleCount: Int = 0,
    /** Height of the expanded or alert content below the camera row. Zero asks for a wing. */
    val bodyHeightDp: Float = 0f,
    /** Black under that content. */
    val bottomPadDp: Float = IslandSizing.CARD_BOTTOM_PAD_DP,
    /**
     * For a pop up that should be no wider than it needs: the width of its widest row under the
     * camera row, with [leadingDp] and [trailingDp] saying what the two halves of its header
     * need. Zero asks for the full card width.
     */
    val hugWidthDp: Float = 0f,
    /** The least height the row of a wing needs for what it carries. Zero for the usual row. */
    val minRowDp: Float = 0f,
    /**
     * How wide the first bubble would like to be to carry a reading beside its icon. Zero asks
     * for a circle. It is granted only where it costs nothing: see [IslandGeometry.layout].
     */
    val firstBubbleWidthDp: Float = 0f,
    /**
     * The phone's status bar for the Island to carry, or null while the phone shows its own: two
     * bubbles beside the resting pill or the pill of an activity, and at rest what the pill has room for.
     */
    val status: StatusRequest? = null,
) {
    /**
     * A card or pop up with nothing to put under the camera row. It is laid out as a pill that
     * widens to [leadingDp] and [trailingDp] at row height, and nothing drops below the sensor.
     */
    val isWing: Boolean
        get() = (mode == IslandPresentation.EXPANDED || mode == IslandPresentation.ALERT) && bodyHeightDp <= 0f
}

/**
 * A resolved layout in display pixels. The renderer animates between two of these; it never
 * computes positions itself.
 */
data class IslandLayout(
    val mode: IslandPresentation,
    /** False when the Island must not be drawn at all (hidden in landscape, idle without a pill). */
    val visible: Boolean,
    /** The black body. */
    val pill: RectPx,
    val topRadiusPx: Float,
    val bottomRadiusPx: Float,
    /** The sensor inside the body, or null. Content must not be placed over it. */
    val sensor: RectPx?,
    /**
     * Content left of the sensor, or at the start of the row when no sensor splits it. In a pill
     * this is the icon; in a card it is the leading half of the header.
     */
    val leading: RectPx,
    /** Content right of the sensor: the live detail. Zero wide when there is none to show. */
    val trailing: RectPx,
    /** Card content under the camera row. Empty in pills and wings. */
    val body: RectPx,
    /**
     * The other visible activities, detached beside the body. Circles, except that the first may
     * be a capsule as tall as the others and wider: see [LayoutRequest.firstBubbleWidthDp].
     */
    val bubbles: List<RectPx>,
    val cutout: CutoutInfo,
    val density: Float,
    /** The text scale the heights were worked out for. The renderer draws its text at this scale. */
    val fontScale: Float = 1f,
    val orientation: IslandOrientation = IslandOrientation.HORIZONTAL,
    /** The phone's status bar in two bubbles beside the pill. Null when the Island carries none. */
    val status: StatusSlots? = null,
    /**
     * What tells a touch on the left of the resting body from one on its right: the camera, or
     * the body's middle. Where the app icons or the clock are not left of the camera it is halfway
     * to the status icons after them, or the body's right end, so all of it is theirs.
     */
    val middle: Float = pill.centerX,
) {
    /** True for the slim upright capsule beside a side camera. */
    val isVertical: Boolean get() = orientation == IslandOrientation.VERTICAL

    /** How many shapes stand beside the pill. */
    val detached: Int get() = bubbles.size + status?.capsules.orEmpty().size

    /** Everything that can receive a touch or be drawn, for sizing the window. */
    val bounds: RectPx get() = (bubbles + status?.capsules.orEmpty()).fold(pill, RectPx::union)
}

/**
 * What the Island carries of the phone's status bar, and where. A part without room is null.
 * The rectangles hold the content; the capsule around each reaches [padPx] further out on both sides.
 */
data class StatusSlots(
    val start: StatusStart?,
    val startRect: RectPx,
    val end: StatusEnd?,
    val endRect: RectPx,
    val padPx: Float,
    /** What the resting pill holds: the app icons or the clock at [IslandLayout.leading], the clock's extras at [IslandLayout.trailing]. */
    val resting: RestingContent? = null,
) {
    val startCapsule: RectPx? get() = startRect.takeIf { start != null }?.inset(-padPx, 0f)
    val endCapsule: RectPx? get() = endRect.takeIf { end != null }?.inset(-padPx, 0f)

    /** The bubbles beside the pill. */
    val capsules: List<RectPx> get() = listOfNotNull(startCapsule, endCapsule)
}

/** The subset of settings that changes geometry. */
data class GeometryTuning(
    val placement: IslandPlacement = IslandPlacement.AUTO,
    val offsetXDp: Int = 0,
    /**
     * Moves a floating body down (or up). A body joined to the top edge ignores a move up. A
     * move down takes it off the edge, by the status bar's height at most: see
     * [IslandGeometry.detachedByOffset].
     */
    val offsetYDp: Int = 0,
    val widthScale: Float = 1f,
    /**
     * Scales the height of the compact body. The body never gets shorter than the sensor plus a
     * thin black edge, so on a display with a tall cutout the low end of the range has no effect.
     */
    val heightScale: Float = 1f,
    val showIdlePill: Boolean = false,
    /**
     * Around a centred sensor, both sides of a pill or wing reach as far as the wider one, so
     * the sensor sits in the exact middle of the body. The content still hugs the sensor. Has
     * no effect on a corner sensor, and gives way where the wider body would cost a bubble.
     * Off, the shorter side only makes up part of the difference: see [IslandGeometry.softened].
     */
    val balancedSides: Boolean = true,
    /**
     * What shows on a phone turned on its side. Follows [DisplaySpec.isLandscape], so it has no
     * effect on tablets and unfolded foldables.
     */
    val landscapeMode: LandscapeMode = LandscapeMode.HIDE,
) {
    /** True when nothing at all shows on a phone turned on its side. */
    val hideInLandscape: Boolean get() = landscapeMode == LandscapeMode.HIDE

    companion object {
        fun from(settings: IslandSettings) = GeometryTuning(
            placement = settings.placement,
            offsetXDp = settings.offsetXDp,
            offsetYDp = settings.offsetYDp,
            widthScale = settings.widthScale,
            heightScale = settings.heightScale,
            showIdlePill = settings.showIdlePill,
            balancedSides = settings.balancedSides,
            landscapeMode = settings.landscapeMode,
        )
    }
}

/**
 * Pure layout for every cutout shape. Given a display, the user's tuning and what needs to be
 * shown, it returns where the Island's body, content regions and bubbles go.
 *
 * The rules, in short:
 * - The body always keeps the sensor covered and never moves it.
 * - A centred sensor gets content on both sides, hugging it. Each side is as wide as what it
 *   shows, with the soft padding of [softened] on the shorter one, or as wide as the wider of
 *   the two with [GeometryTuning.balancedSides]. A corner sensor gets the body growing inward
 *   from it. No sensor gets a floating pill under the top edge.
 * - A sensor joined to the top edge gets a body that is also joined to the edge.
 * - Expanded cards are one width and start at the body's top. They are centred on the screen,
 *   except on a display so wide that the sensor would be left outside: there the card slides
 *   over until the sensor is inside it. The row beside the sensor is their header; their
 *   content starts just under the sensor.
 * - A pop up is a card that is only as wide as its longest line needs
 *   ([LayoutRequest.hugWidthDp]). With [GeometryTuning.balancedSides] and a split header it is
 *   always centred on a centred sensor, as wide on one side as on the other, or it is the
 *   whole card where that has no room; with the setting off each side is as wide as what it
 *   holds. It keeps hold of a corner sensor from the side
 *   the card would. Where its name leads the body, the
 *   camera row holds nothing and the pop up is as narrow as the camera and its rows allow.
 * - A card's corners are [IslandSizing.cardRadiusDp] and never more than
 *   [IslandSizing.CARD_RADIUS_HEIGHT_SHARE] of its height. Its header and every row under it
 *   share one left edge and one right edge, [IslandSizing.cardPadDp] in from the card's own.
 * - A card with nothing to put under that row is a wing: the pill widens and stays one row tall.
 * - A phone turned on its side shows nothing ([LandscapeMode.HIDE]), the floating pill of a
 *   display without a camera ([LandscapeMode.FULL]), or the slim upright capsule of [slim]
 *   around a punch hole on the short edge ([LandscapeMode.SLIM]).
 */
object IslandGeometry {

    /**
     * Finds and classifies the cutout the Island should wrap.
     *
     * With [IslandPlacement.CENTER] a camera in a corner is not wrapped, so this returns
     * [CutoutKind.NONE] for it. The camera is still there: classify with [IslandPlacement.AUTO] to
     * describe the display itself, as [layout] does to keep card content off the lens.
     */
    fun classify(display: DisplaySpec, placement: IslandPlacement = IslandPlacement.AUTO): CutoutInfo {
        val none = CutoutInfo(CutoutKind.NONE, CutoutSide.CENTER, null, attachedToTop = false)
        if (display.isLandscape) return none

        val width = display.widthPx.toFloat()
        val height = display.heightPx.toFloat()
        val topBand = max(display.statusBarHeightPx * 2f, height * 0.08f)
        val candidates = display.cutouts.filter { rect ->
            !rect.isEmpty && rect.top < topBand && rect.height < height * 0.2f && rect.bottom <= height * 0.25f
        }
        if (candidates.isEmpty()) return none

        // Dual sensors are sometimes reported as two rectangles. Merge neighbours; otherwise wrap
        // the one closest to the centre.
        val nearest = candidates.minBy { abs(it.centerX - width / 2f) }
        val joinGap = display.dp(28f)
        val bounding = candidates.fold(nearest) { acc, rect ->
            val gap = max(rect.left - acc.right, acc.left - rect.right)
            if (gap <= joinGap) acc.union(rect) else acc
        }

        val sensor = refineSensor(display, bounding)
        val attached = sensor.top <= display.dp(1.5f)
        val widthFraction = sensor.width / width
        val offCentre = abs(sensor.centerX - width / 2f) / width

        val side = when {
            offCentre <= 0.12f -> CutoutSide.CENTER
            sensor.centerX < width / 2f -> CutoutSide.LEFT
            else -> CutoutSide.RIGHT
        }
        if (side != CutoutSide.CENTER) {
            if (placement == IslandPlacement.CENTER) return none
            return CutoutInfo(CutoutKind.CORNER_HOLE, side, sensor, attached)
        }
        val kind = when {
            attached && widthFraction >= 0.30f -> CutoutKind.WIDE_NOTCH
            attached -> CutoutKind.NOTCH
            sensor.width >= sensor.height * 1.5f -> CutoutKind.CENTER_PILL
            else -> CutoutKind.CENTER_HOLE
        }
        return CutoutInfo(kind, side, sensor, attached)
    }

    /**
     * Bounding rectangles are often a coarse approximation that reaches up to the display edge even
     * for a floating punch hole. Prefer the cutout path when the platform has one; otherwise assume
     * a narrow, tall rectangle hides a round hole at its bottom.
     */
    private fun refineSensor(display: DisplaySpec, bounding: RectPx): RectPx {
        val path = display.cutoutPathBounds
        if (path != null && !path.isEmpty) {
            val slack = display.dp(8f)
            val plausible = path.left >= bounding.left - slack && path.right <= bounding.right + slack &&
                path.top >= bounding.top - slack && path.bottom <= bounding.bottom + slack &&
                path.width >= bounding.width * 0.3f
            if (plausible) return path
        }
        val narrow = bounding.width < display.widthPx * 0.2f
        if (narrow && bounding.top <= display.dp(1.5f) && bounding.height > bounding.width * 1.15f) {
            return RectPx(bounding.left, bounding.bottom - bounding.width, bounding.right, bounding.bottom)
        }
        return bounding
    }

    /**
     * True when "Move down" takes the body off the top edge it would otherwise be joined to. Some
     * phones report the area around a punch hole as reaching the edge, and such a hole cannot be
     * told from a notch: both come out as [CutoutInfo.attachedToTop]. Moving the Island down is
     * how the user says the report is wrong. The body then floats around the camera like any
     * other, and [IslandLayout.cutout] says so. It is the user's call on a real notch too.
     */
    fun detachedByOffset(cutout: CutoutInfo, tuning: GeometryTuning): Boolean =
        cutout.attachedToTop && tuning.offsetYDp > 0

    /** How far a punch hole has to stand off the edge to count as one, in dp. */
    private const val SIDE_HOLE_OFF_EDGE_DP = 2f

    /** The longest side a punch hole may have. Anything longer is a pill and gets no capsule. */
    const val SIDE_HOLE_MAX_DP = 48f

    /** How far in from the left or right edge the centre of a side camera may lie, as a share of the width. */
    private const val SIDE_BAND = 0.15f

    /** Black either side of the hole in the slim capsule. */
    const val SLIM_AROUND_DP = 5f

    /** The slim capsule is never narrower than this, however small the hole. */
    const val SLIM_MIN_WIDTH_DP = 30f

    /** Between the hole and the slot above or below it. Tight, like the icon beside a camera in a pill. */
    const val SLIM_SLOT_GAP_DP = 3f

    /** Between a slot and the round end of the capsule, so a square icon stays inside the curve. */
    const val SLIM_END_PAD_DP = 5f

    /** The least the capsule keeps to the edges of the screen. */
    private const val SLIM_EDGE_DP = 1f

    /**
     * The punch hole camera on the short edge of a phone turned on its side, or null.
     *
     * Null on anything that is not [DisplaySpec.isLandscape], when no cutout has its centre in
     * the left or right [SIDE_BAND] of the display, and when both edges have one. The cutouts
     * on the edge are read the way [classify] reads the top edge of an upright phone, so a hole
     * whose report reaches the edge is found here exactly when it is found there. What is left
     * counts as a hole when it stands at least [SIDE_HOLE_OFF_EDGE_DP] off the edge and is no
     * longer than [SIDE_HOLE_MAX_DP]: a notch, a wide pill and two cameras side by side do not.
     */
    fun sideCutout(display: DisplaySpec): SideCutout? {
        if (!display.isLandscape) return null
        val width = display.widthPx.toFloat()
        val height = display.heightPx.toFloat()
        val usable = display.cutouts.filterNot { it.isEmpty }
        val onLeft = usable.filter { it.centerX <= width * SIDE_BAND }
        val onRight = usable.filter { it.centerX >= width * (1f - SIDE_BAND) }
        if (onLeft.isEmpty() == onRight.isEmpty()) return null
        val left = onLeft.isNotEmpty()
        val bounding = (if (left) onLeft else onRight).reduce(RectPx::union)

        // The same display with the camera edge up, so the one reading of a top cutout serves here.
        fun upright(r: RectPx) = if (left) {
            RectPx(height - r.bottom, r.left, height - r.top, r.right)
        } else {
            RectPx(r.top, width - r.right, r.bottom, width - r.left)
        }
        fun turned(r: RectPx) = if (left) {
            RectPx(r.top, height - r.right, r.bottom, height - r.left)
        } else {
            RectPx(width - r.bottom, r.left, width - r.top, r.right)
        }
        val standing = display.copy(
            widthPx = display.heightPx,
            heightPx = display.widthPx,
            cutouts = listOf(upright(bounding)),
            cutoutPathBounds = display.cutoutPathBounds?.takeUnless { it.isEmpty }?.let(::upright),
        )
        val sensor = refineSensor(standing, upright(bounding))
        if (sensor.isEmpty) return null
        if (sensor.top < display.dp(SIDE_HOLE_OFF_EDGE_DP)) return null
        if (max(sensor.width, sensor.height) > display.dp(SIDE_HOLE_MAX_DP)) return null
        return SideCutout(turned(sensor), if (left) CutoutSide.LEFT else CutoutSide.RIGHT)
    }

    /**
     * True when [layout] gives the slim upright capsule on this display: a phone on its side,
     * [LandscapeMode.SLIM], and a punch hole on the short edge that the capsule fits around.
     */
    fun isSlim(display: DisplaySpec, tuning: GeometryTuning): Boolean =
        display.isLandscape && tuning.landscapeMode == LandscapeMode.SLIM && slimCapsule(display) != null

    /**
     * The slim capsule and the hole it is centred on, or null where there is no such hole or
     * the capsule would not fit on the screen around it. It is never moved to make it fit: a
     * capsule that is not centred on its camera looks broken, so there is none instead.
     */
    private fun slimCapsule(display: DisplaySpec): Pair<RectPx, RectPx>? {
        val hole = sideCutout(display)?.sensor ?: return null
        val d = display.density
        val width = max(hole.width + 2f * SLIM_AROUND_DP * d, SLIM_MIN_WIDTH_DP * d)
        val reach = hole.height / 2f + (SLIM_SLOT_GAP_DP + IslandSizing.ICON_DP + SLIM_END_PAD_DP) * d
        val capsule = RectPx(hole.centerX - width / 2f, hole.centerY - reach, hole.centerX + width / 2f, hole.centerY + reach)
        val edge = SLIM_EDGE_DP * d
        val fits = capsule.left >= edge && capsule.top >= edge &&
            capsule.right <= display.widthPx - edge && capsule.bottom <= display.heightPx - edge
        return if (fits) capsule to hole else null
    }

    /**
     * The slim layout of [LandscapeMode.SLIM], or null where [slimCapsule] has none.
     *
     * An upright stadium centred on the hole: the hole and [SLIM_AROUND_DP] either side wide
     * (at least [SLIM_MIN_WIDTH_DP]), and tall enough for one [IslandSizing.ICON_DP] slot above
     * the hole and one below. Whatever is asked for comes out as this one shape: there is no
     * card, no wing and no bubble beside a side camera, so [IslandLayout.mode] is
     * [IslandPresentation.COMPACT] for every request but the resting one. At rest it is not
     * drawn, and its body is the ring around the hole that the capsule grows out of.
     *
     * The fine adjustment and the size settings do not apply. They were made by eye on the
     * upright phone, and the capsule has one right place: around the hole.
     */
    private fun slim(display: DisplaySpec, request: LayoutRequest): IslandLayout? {
        val (capsule, hole) = slimCapsule(display) ?: return null
        val d = display.density
        val idle = request.mode == IslandPresentation.IDLE
        val pill = if (idle) hole.inset(-2f * d, -2f * d) else capsule
        val gap = SLIM_SLOT_GAP_DP * d
        val slot = IslandSizing.ICON_DP * d
        val radius = min(pill.width, pill.height) / 2f
        return IslandLayout(
            mode = if (idle) IslandPresentation.IDLE else IslandPresentation.COMPACT,
            visible = !idle,
            pill = pill,
            topRadiusPx = radius,
            bottomRadiusPx = radius,
            sensor = hole,
            leading = if (idle) RectPx.Zero else RectPx(pill.left, hole.top - gap - slot, pill.right, hole.top - gap),
            trailing = if (idle) RectPx.Zero else RectPx(pill.left, hole.bottom + gap, pill.right, hole.bottom + gap + slot),
            body = RectPx.Zero,
            bubbles = emptyList(),
            // Nothing along the top edge is wrapped on a phone on its side.
            cutout = classify(display, IslandPlacement.AUTO),
            density = d,
            fontScale = IslandSizing.fontScale(display.fontScale),
            orientation = IslandOrientation.VERTICAL,
        )
    }

    fun layout(display: DisplaySpec, tuning: GeometryTuning, request: LayoutRequest): IslandLayout {
        if (display.isLandscape && tuning.landscapeMode == LandscapeMode.SLIM) {
            // Without a hole to stand around, slim shows nothing: the layout below, hidden.
            slim(display, request)?.let { return it }
        }
        val reported = classify(display, tuning.placement)
        val detached = detachedByOffset(reported, tuning)
        val cutout = if (detached) reported.copy(attachedToTop = false) else reported
        val d = display.density
        val screenW = display.widthPx.toFloat()
        val margin = IslandSizing.SCREEN_MARGIN_DP * d
        val sensor = cutout.sensor
        val attached = cutout.attachedToTop

        // The body keeps a margin to the screen edges, except where the sensor itself sits inside
        // that margin: covering the camera wins.
        val span = if (sensor == null) {
            Span(margin, screenW - margin)
        } else {
            Span(
                min(margin, max(0f, sensor.left)),
                max(screenW - margin, min(screenW, sensor.right)),
            )
        }

        // Vertical extent of the compact body, shared by every mode as the "home" row. The height
        // setting scales the whole row, not just its minimum, so it shows on every display. Around
        // a sensor the row keeps at least 1 dp of black past it however short it is asked to be.
        val minHeight = IslandSizing.MIN_PILL_HEIGHT_DP * d
        val maxHeight = IslandSizing.MAX_PILL_HEIGHT_DP * d
        val rowTop: Float
        val rowHeight: Float
        if (sensor == null) {
            rowHeight = (minHeight * tuning.heightScale).coerceAtMost(maxHeight * max(1f, tuning.heightScale))
            val status = display.statusBarHeightPx.toFloat()
            rowTop = if (status > rowHeight + 2f * d) (status - rowHeight) / 2f + 1f * d else 6f * d
        } else if (attached) {
            val natural = max(sensor.bottom + 4f * d, minHeight)
            rowHeight = max(natural * tuning.heightScale, sensor.bottom + 1f * d)
            rowTop = 0f
        } else {
            val natural = max(sensor.height + 2f * IslandSizing.SENSOR_PAD_DP * d, minHeight)
                .coerceAtMost(max(maxHeight, sensor.height + 2f * d))
            rowHeight = max(natural * tuning.heightScale, sensor.height + 2f * d)
            rowTop = max(1f * d, sensor.centerY - rowHeight / 2f)
        }
        val offsetX = tuning.offsetXDp * d
        // A punch hole moved off the edge it was misreported on goes no further than the status bar.
        val offsetY = when {
            attached -> 0f
            detached && display.statusBarHeightPx > 0 ->
                min(tuning.offsetYDp * d, display.statusBarHeightPx.toFloat())
            else -> tuning.offsetYDp * d
        }
        val hidden = display.isLandscape && tuning.landscapeMode != LandscapeMode.FULL

        fun finish(
            pill: RectPx,
            leading: RectPx = RectPx.Zero,
            trailing: RectPx = RectPx.Zero,
            body: RectPx = RectPx.Zero,
            bubbleCount: Int = 0,
            visible: Boolean = true,
            radius: Float? = null,
            shiftX: Boolean = true,
            clearOf: RectPx? = sensor,
            valueClearOfDot: Boolean = false,
            soften: Boolean = false,
            offers: StatusRequest? = request.status,
            resting: RestingContent? = null,
        ): IslandLayout {
            // The fine adjustment exists for displays that misreport their cutout, so it applies
            // even when a sensor was found. Cards stay centred and only follow it vertically.
            val dx = if (shiftX) offsetX else 0f
            val dy = offsetY
            val shifted = clampToScreen(pill.offset(dx, dy), display, span, attached, horizontal = shiftX)
            val ddx = shifted.left - pill.left
            val ddy = shifted.top - pill.top
            // A body joined to the edge reads as part of the notch, so it keeps a notch-like corner
            // instead of ballooning into a half circle.
            val natural = if (attached) IslandSizing.ATTACHED_RADIUS_DP * d else shifted.height / 2f
            val margin = IslandSizing.SCREEN_MARGIN_DP * d
            val screen = Span(margin, screenW - margin)
            val clear = shortOfIgnoredCamera(screen, shifted, display, tuning)
            fun bubblesIn(room: Span) = bubbles(display, cutout, shifted, room, bubbleCount, request.firstBubbleWidthDp)
            // Off a camera that is not wrapped, but not at the price of hiding that something else is running.
            val beside = bubblesIn(clear).let { kept -> if (clear === screen) kept else bubblesIn(screen).takeIf { it.size > kept.size } ?: kept }
            val slots = when (request.mode) {
                IslandPresentation.IDLE -> {
                    val share = if (resting is RestingClock) IslandSizing.STATUS_CLOCK_SHARE else IslandSizing.STATUS_REST_SHARE
                    statusBeside(display, cutout, tuning, shifted, beside, offers, share, IslandSizing.STATUS_CAPSULE_MIN_PAD_DP)?.copy(resting = resting)
                }
                IslandPresentation.COMPACT, IslandPresentation.MULTIPLE ->
                    statusBeside(display, cutout, tuning, shifted, beside, offers, IslandSizing.STATUS_BESIDE_SHARE)
                else -> null
            }
            // What stands beside the body is already in its place and says how far it may grow.
            val shape = if (soften && !tuning.balancedSides && cutout.side == CutoutSide.CENTER) {
                val centre = (sensor?.centerX ?: (screenW / 2f)) + ddx
                softened(shifted, centre, span, widestSoftened(display, sensor), beside + slots?.capsules.orEmpty(), d)
            } else {
                shifted
            }
            // What is on a side goes out with its edge, so it sits as far from the end as before
            // and the spare room lies beside the camera, as with the sides balanced.
            val outLeft = shape.left - shifted.left
            val outRight = shape.right - shifted.right
            var bottomRadius = min(radius ?: natural, shape.height / 2f)
            if (!attached && clearOf != null) {
                bottomRadius = radiusClearOf(clearOf, shape, bottomRadius, d)
            }
            return IslandLayout(
                mode = request.mode,
                visible = visible && !hidden,
                pill = shape,
                topRadiusPx = if (attached) 0f else bottomRadius,
                bottomRadiusPx = bottomRadius,
                sensor = sensor,
                leading = leading.offset(ddx + outLeft, ddy),
                trailing = trailing.offset(ddx + outRight, ddy).let { if (valueClearOfDot) clearOfDot(it, display) else it },
                body = body.offset(ddx, ddy),
                // Placed against the body's final position, so a nudged body cannot push a bubble
                // off the screen.
                bubbles = beside,
                cutout = cutout,
                density = d,
                fontScale = IslandSizing.fontScale(display.fontScale),
                status = slots,
                middle = when {
                    resting == null -> shifted.centerX
                    sensor != null && leading.right <= sensor.centerX && (trailing.isEmpty || trailing.left >= sensor.centerX) -> sensor.centerX + ddx
                    !trailing.isEmpty -> (leading.right + trailing.left) / 2f + ddx
                    else -> shape.right
                },
            )
        }

        if (request.mode == IslandPresentation.IDLE) {
            val pill = idlePill(display, cutout, tuning, span, rowTop, rowHeight)
            return resting(display, cutout, tuning, request, span, pill) { row, offers, resting ->
                // The pill that carries the clock hugs it, like the icons, with no bubble beside it to stop it from growing.
                finish(row.pill, row.leading, row.trailing, visible = tuning.showIdlePill, soften = resting !is RestingClock, offers = offers, resting = resting)
            }
        }
        if (request.mode == IslandPresentation.COMPACT || request.mode == IslandPresentation.MULTIPLE || request.isWing) {
            // A row too short for what a wing carries grows: evenly around a floating row, and
            // downwards from the edge it is joined to.
            val need = if (request.isWing) request.minRowDp * d else 0f
            val grown = max(rowHeight, need)
            val grownTop = if (attached) rowTop else max(min(rowTop, 1f * d), rowTop - (grown - rowHeight) / 2f)
            val row = compactRow(display, cutout, tuning, request, span, grownTop, grown, need)
            val bubbleCount = if (request.isWing) 0 else request.bubbleCount.coerceIn(0, 2)
            return finish(row.pill, row.leading, row.trailing, bubbleCount = bubbleCount, radius = row.radius, soften = true)
        }

        // The width of a card. A pop up starts from the same span and may give some of it back.
        var centre = screenW / 2f
        var half = min(screenW - 2f * IslandSizing.CARD_MARGIN_DP * d, IslandSizing.CARD_MAX_WIDTH_DP * d) / 2f
        val top = rowTop
        val cardMargin = IslandSizing.CARD_MARGIN_DP * d
        val reachPad = IslandSizing.CARD_SENSOR_PAD_DP * d
        // On a display wider than a card, a camera away from the middle would be left outside.
        // The card slides over until the camera is inside it, so the body never lets go of the
        // camera it grew out of. A phone's card already spans the screen and stays centred, and
        // so does a card under a camera wider than itself: both widen instead, below.
        val roomToSlide = screenW - 2f * cardMargin > 2f * half + 0.5f
        if (sensor != null && roomToSlide && sensor.width + 2f * reachPad <= 2f * half) {
            val over = sensor.right + reachPad - (centre + half)
            val under = centre - half - (sensor.left - reachPad)
            if (over > 0f) {
                // Up to the usual margin, or as far as a camera inside that margin needs.
                val limit = max(screenW - cardMargin, min(screenW, sensor.right))
                centre += min(over, max(0f, limit - (centre + half)))
            } else if (under > 0f) {
                val limit = min(cardMargin, max(0f, sensor.left))
                centre -= min(under, max(0f, centre - half - limit))
            }
        }
        // Centre placement stops the pill from wrapping a corner camera, but a card is wide
        // enough to reach it anyway, so the card still has to know where the lens is.
        val camera = sensor ?: if (tuning.placement == IslandPlacement.CENTER) {
            classify(display, IslandPlacement.AUTO).sensor?.takeIf { it.bottom > top }
        } else {
            null
        }
        val coversSensor = camera != null && camera.right > centre - half && camera.left < centre + half
        if (coversSensor) {
            val reach = max(centre - camera!!.left, camera.right - centre)
            if (reach > half + 0.5f) {
                // A sensor straddling the card's edge would peek out from under it. Widen the
                // card until the sensor is fully underneath, with a little black around it
                // where the screen margin allows.
                val edge = min(centre, screenW - centre)
                val padded = min(reach + 6f * d, edge - margin)
                half = min(edge, max(reach, padded))
            }
        }
        var left = centre - half
        var right = centre + half
        val pad = IslandSizing.cardPadDp(display) * d
        val covered = camera.takeIf { coversSensor }
        val textScale = IslandSizing.fontScale(display.fontScale)
        var header = cardHeader(RectPx(left, top, right, top + rowHeight), covered, pad, d, textScale)
        if (request.hugWidthDp > 0f) {
            val centred = sensor != null && cutout.side == CutoutSide.CENTER && tuning.balancedSides
            // Nothing beside the camera: the name leads the body and takes the live detail with it.
            val bare = header.kind == HeaderKind.SPLIT && request.leadingDp <= 0f && request.trailingDp <= 0f
            val hugged = huggedSpan(request, if (bare) HeaderKind.BARE else header.kind, Span(left, right), covered, centred, pad, d)
            val want = HeaderWant(max(request.trailingDp, IslandSizing.MIN_REGION_DP) * d, header.leading.width, bare)
            val narrow = hugged?.let { cardHeader(RectPx(it.left, top, it.right, top + rowHeight), covered, pad, d, textScale, want) }
            // The header must still be the header it was planned as, with the room it was promised.
            // Measured as it will be drawn: clear of Android's camera and microphone dot.
            fun valueRoom(of: CardHeader) = clearOfDot(of.trailing.offset(0f, offsetY), display).width
            if (hugged != null && narrow != null && (narrow.kind == header.kind || narrow.kind == HeaderKind.BARE) &&
                narrow.leading.width >= min(header.leading.width, request.leadingDp * d) - 0.5f &&
                valueRoom(narrow) >= min(valueRoom(header), request.trailingDp * d) - 0.5f
            ) {
                left = hugged.left
                right = hugged.right
                header = narrow
            }
        }
        val bodyHeight = request.bodyHeightDp * d
        val pill = RectPx(left, top, right, header.bodyTop + bodyHeight + request.bottomPadDp * d)
        val body = RectPx(left + pad, header.bodyTop, right - pad, header.bodyTop + bodyHeight)
        // A card is not a pill: its corners stay well under half its height however short it is.
        val radius = min(IslandSizing.cardRadiusDp(display) * d, IslandSizing.CARD_RADIUS_HEIGHT_SHARE * pill.height)
        return finish(pill, header.leading, header.trailing, body, radius = radius, shiftX = false, clearOf = camera, valueClearOfDot = true)
    }

    /** The dot is far smaller than the room Android reserves for it; this is the most it is taken to be. */
    private const val PRIVACY_DOT_MAX_DP = 24f

    /** Between the dot and the text that moved in for it. */
    private const val PRIVACY_DOT_CLEAR_DP = 4f

    /**
     * Where Android's own camera and microphone dot rests right now, or null while nothing is in
     * use or the phone does not say where its indicator goes.
     *
     * Android reports the most room its indicator may take: a strip as tall as the status bar
     * that also holds the short animation shown when use starts. The dot rests at the outer end
     * of that strip, so this is the square at that end, centred on the strip's own line and no
     * larger than [PRIVACY_DOT_MAX_DP].
     *
     * Android draws the dot itself, above everything, the Island included. Nothing here draws
     * one and nothing hides one. This square is used so that the live detail in the
     * camera row of a card ends [PRIVACY_DOT_CLEAR_DP] before it, so the dot never lands on text.
     * The phone's status bar beside the pill keeps as clear of it.
     * Wings, bubbles, the card itself and every row under its header stay where they are.
     */
    fun privacyDot(display: DisplaySpec): RectPx? {
        if (!display.sensorsInUse) return null
        val bounds = display.privacyIndicator?.takeUnless { it.isEmpty } ?: return null
        val side = min(min(bounds.width, bounds.height), PRIVACY_DOT_MAX_DP * display.density)
        val top = bounds.centerY - side / 2f
        return if (bounds.centerX >= display.widthPx / 2f) {
            RectPx(bounds.right - side, top, bounds.right, top + side)
        } else {
            RectPx(bounds.left, top, bounds.left + side, top + side)
        }
    }

    /**
     * [value], the live detail of a card's header in its final place, cut short where it would
     * run under [privacyDot]. Unchanged when no dot shows, when the two do not meet, and when
     * what would be left is too little to hold anything.
     */
    private fun clearOfDot(value: RectPx, display: DisplaySpec): RectPx {
        if (value.isEmpty) return value
        val dot = privacyDot(display) ?: return value
        val clear = PRIVACY_DOT_CLEAR_DP * display.density
        val keepOut = RectPx(dot.left - clear, dot.top, dot.right + clear, dot.bottom)
        if (!value.intersects(keepOut)) return value
        val cut = if (dot.centerX >= display.widthPx / 2f) {
            value.copy(right = min(value.right, keepOut.left))
        } else {
            value.copy(left = max(value.left, keepOut.right))
        }
        return if (cut.width >= IslandSizing.MIN_REGION_DP * display.density) cut else value
    }

    /** The width the status bar may use: the screen inside its margin, and short of [privacyDot]. */
    private fun clearOfDot(display: DisplaySpec): Span {
        val margin = IslandSizing.SCREEN_MARGIN_DP * display.density
        val screen = Span(margin, display.widthPx - margin)
        val dot = privacyDot(display) ?: return screen
        val clear = PRIVACY_DOT_CLEAR_DP * display.density
        return if (dot.centerX >= display.widthPx / 2f) {
            Span(margin, min(screen.right, dot.left - clear))
        } else {
            Span(max(margin, dot.right + clear), screen.right)
        }
    }

    /** A corner camera that [IslandPlacement.CENTER] leaves unwrapped, where it reaches into the row of [pill]. */
    private fun ignoredCamera(display: DisplaySpec, tuning: GeometryTuning, pill: RectPx): CutoutInfo? {
        if (tuning.placement != IslandPlacement.CENTER) return null
        return classify(display).takeIf { camera ->
            camera.side != CutoutSide.CENTER && camera.sensor?.let { it.bottom > pill.top && it.top < pill.bottom } == true
        }
    }

    /** [span], ended short of the [ignoredCamera] beside [pill], when there is one. */
    private fun shortOfIgnoredCamera(span: Span, pill: RectPx, display: DisplaySpec, tuning: GeometryTuning): Span {
        val camera = ignoredCamera(display, tuning, pill) ?: return span
        val lens = camera.sensor ?: return span
        val gap = IslandSizing.SENSOR_GAP_DP * display.density
        return if (camera.side == CutoutSide.RIGHT) {
            Span(span.left, min(span.right, lens.left - gap))
        } else {
            Span(max(span.left, lens.right + gap), span.right)
        }
    }

    /** How the camera row of a card is shared out. */
    private enum class HeaderKind {
        /** No camera in the row: one strip from edge to edge. */
        OPEN,

        /** The camera in the middle, one half of the header on each side. */
        SPLIT,

        /** The camera at the start of the row, the whole header after it. */
        AFTER,

        /** The camera at the end of the row, the whole header before it. */
        BEFORE,

        /** The camera fills the row: the header hangs in a short row of its own underneath. */
        HANGING,

        /**
         * A pop up whose name leads the body: the camera row holds nothing, so the card is free
         * to be as narrow as the camera and its rows allow.
         */
        BARE,
    }

    /**
     * What a pop up cut to its content asks of its header.
     *
     * @property trail the room the live detail needs at the end of a one strip header
     * @property maxLead the room the name had in the full card. It gets no more than that here,
     * so a name planned to lead the body is not offered the header after all.
     * @property bare true for [HeaderKind.BARE]
     */
    private class HeaderWant(val trail: Float, val maxLead: Float, val bare: Boolean)

    private class CardHeader(val kind: HeaderKind, val leading: RectPx, val trailing: RectPx, val bodyTop: Float)

    /** The share of a one strip header that the name gets; the value gets the rest. */
    private const val STRIP_NAME_SHARE = 0.62f

    /** Black either side of a camera that a pop up cut to its content keeps, so the camera never shows at its edge. */
    private const val BARE_AROUND_DP = 8f

    /** A strip beside a camera has to be this long to carry both halves of the header. */
    private const val LONG_STRIP_DP = 2f * IslandSizing.HEADER_SIDE_DP + IslandSizing.HEADER_GAP_DP + 16f

    /**
     * Splits the camera row of a card into the two halves of its header and says where the content
     * under it starts.
     *
     * A camera in the middle of [row] gets one half on each side. A camera at one end leaves one
     * long strip, which the halves share. A camera so wide that neither side is usable pushes the
     * header into a short row of its own underneath.
     *
     * The header starts and ends [pad] in from the card's edges, exactly where the rows under it
     * do. Its line of text is centred on the camera's own centre line, and the content under it
     * starts [IslandSizing.HEADER_TO_BODY_DP] below that line, or just clear of the camera where
     * the camera reaches lower. With no camera in the row the header sits
     * [IslandSizing.CARD_TOP_PAD_DP] under the top of the card.
     *
     * [want] is what a pop up cut to its content asks: a strip then gives the value exactly its
     * room, and a pop up that asks nothing of the camera row gets [HeaderKind.BARE].
     */
    private fun cardHeader(
        row: RectPx,
        camera: RectPx?,
        pad: Float,
        d: Float,
        textScale: Float,
        want: HeaderWant? = null,
    ): CardHeader {
        val gap = IslandSizing.HEADER_GAP_DP * d
        val inset = min(4f * d, row.height * 0.14f)
        val start = row.left + pad
        val end = row.right - pad
        val side = IslandSizing.HEADER_SIDE_DP * d
        val lineHalf = IslandSizing.HEADER_LINE_SP * textScale * d / 2f
        val drop = IslandSizing.HEADER_TO_BODY_DP * d

        // The name gets the larger share, but the value always keeps room for a clock. A pop up
        // cut to its content knows what both need: the value gets that and the name the rest.
        fun strip(from: Float, to: Float, top: Float, bottom: Float): Pair<RectPx, RectPx> {
            val room = to - from - gap
            val value = if (want != null) {
                room - min(want.maxLead, room - want.trail).coerceAtLeast(0f)
            } else {
                max(side, room * (1f - STRIP_NAME_SHARE))
            }
            return RectPx(from, top, to - value - gap, bottom) to RectPx(to - value, top, to, bottom)
        }

        if (camera == null) {
            // No camera sets the line, so the header keeps the card's own rhythm: as much black
            // above it as under the last row.
            val centre = row.top + IslandSizing.CARD_TOP_PAD_DP * d + lineHalf
            val below = centre + lineHalf + drop
            val half = min(IslandSizing.HANGING_HEADER_DP * d / 2f, centre - row.top)
            val (leading, trailing) = strip(start, end, centre - half, centre + half)
            return CardHeader(HeaderKind.OPEN, leading, trailing, below)
        }

        // The line the header is centred on: the camera's, as far as the row lets it move.
        val slack = max(0f, row.height / 2f - inset - 11f * d)
        val centreY = camera.centerY.coerceIn(row.centerY - slack, row.centerY + slack)
        val bodyTop = max(centreY + lineHalf + drop, camera.bottom + IslandSizing.BODY_DROP_DP * d)
        // The band the header may use: inside the row, and never lower than the content under it.
        val reach = min(min(centreY - row.top, row.bottom - centreY) - inset, bodyTop - centreY)
        val bandTop = centreY - reach
        val bandBottom = centreY + reach

        if (want?.bare == true) {
            return CardHeader(
                HeaderKind.BARE,
                RectPx(row.left, bandTop, row.left, bandBottom),
                RectPx(row.right, bandTop, row.right, bandBottom),
                bodyTop,
            )
        }
        val leftRoom = camera.left - gap - start
        val rightRoom = end - camera.right - gap
        val long = LONG_STRIP_DP * d
        return when {
            // Half a pixel of slack: a pop up cut to exactly this much room must not lose it to rounding.
            leftRoom >= side - 0.5f && rightRoom >= side - 0.5f -> CardHeader(
                HeaderKind.SPLIT,
                RectPx(start, bandTop, camera.left - gap, bandBottom),
                RectPx(camera.right + gap, bandTop, end, bandBottom),
                bodyTop,
            )
            max(leftRoom, rightRoom) >= long -> if (rightRoom >= leftRoom) {
                val (leading, trailing) = strip(camera.right + gap, end, bandTop, bandBottom)
                CardHeader(HeaderKind.AFTER, leading, trailing, bodyTop)
            } else {
                val (leading, trailing) = strip(start, camera.left - gap, bandTop, bandBottom)
                CardHeader(HeaderKind.BEFORE, leading, trailing, bodyTop)
            }
            else -> {
                val hangTop = max(row.bottom, camera.bottom + 4f * d)
                val hangBottom = hangTop + IslandSizing.HANGING_HEADER_DP * d
                val (leading, trailing) = strip(start, end, hangTop, hangBottom)
                CardHeader(HeaderKind.HANGING, leading, trailing, max(hangBottom, (hangTop + hangBottom) / 2f + lineHalf + drop))
            }
        }
    }

    /**
     * The narrowest span inside [full] that still gives a pop up what it asked for: its widest
     * row, and both halves of its header beside the [camera]. Null when that is the whole card.
     *
     * [centred] keeps the span centred on the camera whatever it holds, so the pop up wraps it
     * as evenly as the balanced pill it grew out of: both sides are as wide as the wider one
     * needs. The header's value still ends at the right edge and the rows still start at the
     * left one, so neither half is left empty. Without it each side of the camera is as wide as
     * what it holds. A centred span that the card has no room for on both sides is given up for
     * the whole card. A camera at one end of the card keeps that end where it is and the span
     * gives up the far end, towards the middle of the screen.
     */
    private fun huggedSpan(
        request: LayoutRequest,
        kind: HeaderKind,
        full: Span,
        camera: RectPx?,
        centred: Boolean,
        pad: Float,
        d: Float,
    ): Span? {
        val gap = IslandSizing.HEADER_GAP_DP * d
        val side = IslandSizing.HEADER_SIDE_DP * d
        val lead = max(request.leadingDp * d, side)
        val trail = max(request.trailingDp * d, side)
        val body = request.hugWidthDp * d + 2f * pad
        // What one strip has to be to hold both halves: no more than they need.
        val strip = request.leadingDp * d + gap + max(request.trailingDp, IslandSizing.MIN_REGION_DP) * d
        // Beside a camera the strip has to stay long enough to be a header at all.
        val besideStrip = max(strip, LONG_STRIP_DP * d)
        val around = BARE_AROUND_DP * d
        val middle = (full.left + full.right) / 2f
        var left: Float
        var right: Float
        when {
            kind == HeaderKind.OPEN || camera == null -> {
                val width = max(body, strip + 2f * pad)
                left = middle - width / 2f
                right = middle + width / 2f
            }
            kind == HeaderKind.BARE -> {
                // As wide as the rows need, and never so narrow that the camera shows at an edge.
                val reach = max(body / 2f, camera.width / 2f + around)
                left = camera.centerX - reach
                right = camera.centerX + reach
            }
            kind == HeaderKind.SPLIT -> {
                // The lines start at the left edge, so that edge stays with the header's name.
                left = camera.left - gap - lead - pad
                right = max(camera.right + gap + trail + pad, left + body)
                if (centred) {
                    // Centred on the camera like the pill it grew out of, always: the wider
                    // side sets the reach of both. Where the card has no room for that on both
                    // sides, the pop up is the whole card and never a lopsided cut of it.
                    val reach = max(camera.centerX - left, right - camera.centerX)
                    if (reach > min(camera.centerX - full.left, full.right - camera.centerX) + 0.5f) return null
                    left = camera.centerX - reach
                    right = camera.centerX + reach
                }
            }
            kind == HeaderKind.AFTER -> {
                left = full.left
                right = max(left + body, camera.right + gap + besideStrip + pad)
            }
            kind == HeaderKind.BEFORE -> {
                right = full.right
                left = min(right - body, camera.left - gap - besideStrip - pad)
            }
            else -> {
                val width = max(body, strip + 2f * pad)
                left = min(middle - width / 2f, camera.left - around)
                right = max(middle + width / 2f, camera.right + around)
            }
        }
        left = max(left, full.left)
        right = min(right, full.right)
        // Stopped by one edge of the card, the span takes what it still needs from the other side.
        if (right - left < body) {
            if (right >= full.right) left = max(full.left, right - body) else if (left <= full.left) right = min(full.right, left + body)
        }
        return if (right - left >= full.width - 0.5f) null else Span(left, right)
    }

    /**
     * A camera tucked into the top corner of a card or a hanging row would bulge out past a
     * generous rounding even though its bounding box is covered. Tightens the radius until the
     * round end of the sensor sits inside the outline.
     */
    private fun radiusClearOf(sensor: RectPx, body: RectPx, radius: Float, d: Float): Float {
        // Half a pixel of slack: a card widened to end exactly at the sensor can round either way.
        val covered = sensor.left >= body.left - 0.5f && sensor.right <= body.right + 0.5f &&
            sensor.top >= body.top - 0.5f && sensor.bottom <= body.bottom + 0.5f
        if (!covered) return radius
        val r = min(sensor.width, sensor.height) / 2f
        val cy = if (sensor.width >= sensor.height) sensor.centerY else sensor.top + r
        val leftX = if (sensor.width >= sensor.height) sensor.left + r else sensor.centerX
        val rightX = if (sensor.width >= sensor.height) sensor.right - r else sensor.centerX

        fun clears(candidate: Float): Boolean {
            val ay = body.top + candidate
            if (cy >= ay) return true
            val leftArc = body.left + candidate
            val rightArc = body.right - candidate
            val leftFits = leftX >= leftArc || hypot(leftX - leftArc, cy - ay) + r <= candidate
            val rightFits = rightX <= rightArc || hypot(rightX - rightArc, cy - ay) + r <= candidate
            return leftFits && rightFits
        }

        var candidate = radius
        val floor = min(radius, 4f * d)
        while (candidate > floor && !clears(candidate)) candidate -= d
        return max(candidate, floor)
    }

    /** With less room than this beside a centred sensor, the words of a wing hang under it instead. */
    private const val WING_MIN_ROOM_DP = 96f

    /** The horizontal range the body may occupy. */
    private class Span(val left: Float, val right: Float) {
        val width: Float get() = right - left
    }

    private fun idlePill(
        display: DisplaySpec,
        cutout: CutoutInfo,
        tuning: GeometryTuning,
        span: Span,
        rowTop: Float,
        rowHeight: Float,
    ): RectPx {
        val d = display.density
        val sensor = cutout.sensor
        val minWidth = IslandSizing.IDLE_MIN_WIDTH_DP * d * tuning.widthScale
        if (sensor == null) {
            val cx = display.widthPx / 2f
            return RectPx(cx - minWidth / 2f, rowTop, cx + minWidth / 2f, rowTop + rowHeight)
        }
        // Never narrower than tall, so it always reads as a pill and not as a sliver.
        val half = when (cutout.kind) {
            CutoutKind.CORNER_HOLE -> max(sensor.width / 2f + 6f * d, rowHeight / 2f)
            CutoutKind.WIDE_NOTCH, CutoutKind.NOTCH -> max(sensor.width / 2f + 2f * d, rowHeight / 2f)
            else -> maxOf(sensor.width / 2f + 10f * d, minWidth / 2f, rowHeight / 2f)
        }
        // At a screen edge it slides inward only as far as the sensor allows, so the sensor stays
        // covered.
        val left = (sensor.centerX - half).coerceIn(span.left, max(span.left, span.right - 2f * half))
        return RectPx(left, rowTop, min(span.right, left + 2f * half), rowTop + rowHeight)
    }

    private class CompactRow(
        val pill: RectPx,
        val leading: RectPx,
        val trailing: RectPx,
        /** Corner radius, or null for a full capsule. */
        val radius: Float? = null,
    )

    /**
     * The Island at rest: the idle [pill], with the status bar's two bubbles beside it when it
     * carries one, and then the fullest [StatusRequest.resting] that has room.
     *
     * The two bubbles are chosen around the bare pill, and the app icons leave them as they are.
     * The clock takes the place of the left one, and its extras give way until the other holds
     * the whole connection within [IslandSizing.STATUS_CLOCK_SHARE]. Where not even the clock alone has
     * room beside the camera, it keeps its bubble. The pill hugs what it carries, whatever
     * [GeometryTuning.balancedSides] says: evened out, it would carry an empty half between the
     * camera and the status bubble.
     */
    private fun resting(
        display: DisplaySpec,
        cutout: CutoutInfo,
        tuning: GeometryTuning,
        request: LayoutRequest,
        span: Span,
        pill: RectPx,
        finish: (row: CompactRow, offers: StatusRequest?, resting: RestingContent?) -> IslandLayout,
    ): IslandLayout {
        val bare = finish(CompactRow(pill, RectPx.Zero, RectPx.Zero), request.status, null)
        val offers = request.status ?: return bare
        val beside = bare.status ?: return bare
        for (content in offers.resting) {
            val (leadingDp, trailingDp) = when (content) {
                is AppStack -> content.widthDp to 0f
                is RestingClock -> content.widthDp to (content.extras?.widthDp ?: 0f)
            }
            val row = compactRow(
                display,
                cutout,
                // The width setting stretches an activity. Icons that lie over each other have one width.
                tuning.copy(widthScale = 1f, balancedSides = false),
                LayoutRequest(IslandPresentation.COMPACT, leadingDp = leadingDp, trailingDp = trailingDp),
                span,
                pill.top,
                pill.height,
                // Text and status icons end as far from the round ends as those in the bubble beside them.
                endPadDp = if (content is RestingClock) IslandSizing.STATUS_CAPSULE_PAD_DP else IslandSizing.END_PAD_DP,
            )
            // Cut short, or hung under a notch that leaves no room beside it.
            fun short(slot: RectPx, wantedDp: Float) = slot.width < wantedDp * display.density - 0.5f
            if (row.radius != null || short(row.leading, leadingDp) || short(row.trailing, trailingDp)) continue
            when (content) {
                is AppStack -> {
                    val layout = finish(row, StatusRequest(listOfNotNull(beside.start), listOfNotNull(beside.end)), content)
                    val status = layout.status ?: continue
                    // Not squeezed for the app icons, and not sent round to the other side of the camera.
                    if (status.padPx != beside.padPx) continue
                    val clockStays = (status.startRect.left < layout.pill.left) == (beside.startRect.left < bare.pill.left)
                    if (status.start == beside.start && status.end == beside.end && clockStays) return layout
                }
                is RestingClock -> {
                    val layout = finish(row, StatusRequest(emptyList(), offers.besideClock), content)
                    val status = layout.status ?: continue
                    val camera = bare.pill.centerX
                    val reach = if (cutout.side == CutoutSide.CENTER) 2f * max(layout.bounds.right - camera, camera - layout.bounds.left) else layout.bounds.width
                    val within = reach <= widestGroup(display, cutout, IslandSizing.STATUS_CLOCK_SHARE)
                    val batteryStays = (status.endRect.left < layout.pill.left) == (beside.endRect.left < bare.pill.left)
                    val whole = status.end == offers.besideClock.first() && status.padPx >= beside.padPx
                    if (content.extras == null || (whole && within && batteryStays)) return layout
                }
            }
        }
        return bare
    }

    /**
     * The fullest of these offers that is no wider than [within], the group's share of the screen.
     * Past that share only the least one is left, as long as the screen has [room] for it.
     */
    private inline fun <T> List<T>.pick(within: Float, room: Float, width: (T) -> Float): T? =
        firstOrNull { width(it) <= min(within, room) } ?: lastOrNull()?.takeIf { width(it) <= room }

    /** The most the pill and all that stands beside it take: a [share] of the screen, or a notch wider than that and a little on each side. */
    private fun widestGroup(display: DisplaySpec, cutout: CutoutInfo, share: Float): Float =
        max(display.widthPx * share, (cutout.sensor?.width ?: 0f) + 2f * IslandSizing.STATUS_NOTCH_SIDE_DP * display.density)

    /** The widest [softened] makes a pill: a share of the screen, or around a notch wider than that a little past it. */
    private fun widestSoftened(display: DisplaySpec, sensor: RectPx?): Float = max(
        display.widthPx * IslandSizing.SOFT_PAD_MAX_SHARE,
        (sensor?.width ?: 0f) + 2f * IslandSizing.SOFT_PAD_MIN_SIDE_DP * display.density,
    )

    /**
     * Soft padding, for a pill that is not evened out by [GeometryTuning.balancedSides]: [pill]
     * grown on the side that reaches less far from [centre], the middle of the camera, by
     * [IslandSizing.SOFT_PAD_SHARE] of the difference. What the pill holds on that side moves
     * out with the edge. The other side and what stands beside the pill stay where they are.
     *
     * The grown side stops at the edge of [span], [IslandSizing.BUBBLE_GAP_DP] short of the
     * nearest of [neighbours], and where the pill is [widest] wide. Without room there it does
     * not grow at all, and neither does a pill whose sides differ by less than
     * [IslandSizing.SOFT_PAD_MIN_DIFFERENCE_DP].
     */
    private fun softened(pill: RectPx, centre: Float, span: Span, widest: Float, neighbours: List<RectPx>, d: Float): RectPx {
        val before = centre - pill.left
        val after = pill.right - centre
        val difference = abs(before - after)
        if (difference < IslandSizing.SOFT_PAD_MIN_DIFFERENCE_DP * d) return pill
        val growth = min(difference * IslandSizing.SOFT_PAD_SHARE, widest - pill.width)
        val gap = IslandSizing.BUBBLE_GAP_DP * d
        return if (before < after) {
            val limit = neighbours.filter { it.centerX < pill.left }.maxOfOrNull { it.right + gap } ?: span.left
            pill.copy(left = min(pill.left, maxOf(pill.left - growth, limit, span.left)))
        } else {
            val limit = neighbours.filter { it.centerX > pill.right }.minOfOrNull { it.left - gap } ?: span.right
            pill.copy(right = max(pill.right, minOf(pill.right + growth, limit, span.right)))
        }
    }

    /**
     * The phone's status bar in two capsules outside the [pill] and its [bubbles]: the clock on
     * the left and the battery on the right, or both on the free side of a camera in a corner.
     * Each takes the fullest offer within the group's [share] of the screen. Past that share only
     * the least one is left, as long as the screen has room for it. A notch wider than the share
     * still leaves each side [IslandSizing.STATUS_NOTCH_SIDE_DP].
     */
    private fun statusBeside(
        display: DisplaySpec,
        cutout: CutoutInfo,
        tuning: GeometryTuning,
        pill: RectPx,
        bubbles: List<RectPx>,
        offers: StatusRequest?,
        share: Float,
        minPadDp: Float = IslandSizing.STATUS_CAPSULE_PAD_DP,
    ): StatusSlots? {
        if (offers == null) return null
        val d = display.density
        val gap = IslandSizing.BUBBLE_GAP_DP * d
        val free = shortOfIgnoredCamera(clearOfDot(display), pill, display, tuning)
        val height = min(if (cutout.attachedToTop) pill.height - 4f * d else pill.height, IslandSizing.MAX_PILL_HEIGHT_DP * d)
        val group = bubbles.fold(pill, RectPx::union)
        val most = widestGroup(display, cutout, share)
        val roomLeft = group.left - free.left
        val roomRight = free.right - group.right
        // At rest beside a wide notch the black around the clock and the battery gives way before they do.
        val tight = min(
            offers.starts.lastOrNull()?.let { roomLeft - it.widthDp * d } ?: Float.MAX_VALUE,
            offers.ends.lastOrNull()?.let { roomRight - it.widthDp * d } ?: Float.MAX_VALUE,
        ).let { (it - gap - 0.5f) / 2f }
        val usual = IslandSizing.STATUS_CAPSULE_PAD_DP * d
        val pad = if (cutout.side == CutoutSide.CENTER && tight >= minPadDp * d) min(tight, usual) else usual
        fun taken(widthDp: Float) = gap + widthDp * d + 2f * pad
        fun slot(left: Float, widthDp: Float) =
            RectPx(left + pad, pill.centerY - height / 2f, left + pad + widthDp * d, pill.centerY + height / 2f)

        val start: StatusStart?
        val end: StatusEnd?
        val startRect: RectPx
        val endRect: RectPx
        // A camera that Centre placement leaves unwrapped, or a pill moved by hand, can take all the
        // room on one side. Both bubbles then go to the other, as beside a corner camera that is wrapped.
        val side = when {
            cutout.side != CutoutSide.CENTER -> cutout.side
            offers.starts.isNotEmpty() && offers.starts.none { taken(it.widthDp) <= roomLeft } -> CutoutSide.LEFT
            offers.ends.isNotEmpty() && offers.ends.none { taken(it.widthDp) <= roomRight } -> CutoutSide.RIGHT
            else -> CutoutSide.CENTER
        }
        if (side == CutoutSide.CENTER) {
            val half = most / 2f
            start = offers.starts.pick(half - (pill.centerX - group.left), roomLeft) { taken(it.widthDp) }
            end = offers.ends.pick(half - (group.right - pill.centerX), roomRight) { taken(it.widthDp) }
            startRect = start?.let { slot(group.left - taken(it.widthDp), it.widthDp) } ?: RectPx.Zero
            endRect = end?.let { slot(group.right + gap, it.widthDp) } ?: RectPx.Zero
        } else {
            val onRight = side == CutoutSide.LEFT
            val room = if (onRight) roomRight else roomLeft
            // The clock comes first: the icons give way until the least start still fits beside them.
            val clock = offers.starts.lastOrNull()?.let { taken(it.widthDp) } ?: 0f
            end = offers.ends.pick(most - group.width - clock, room - clock) { taken(it.widthDp) }
                ?: offers.ends.pick(most - group.width, room) { taken(it.widthDp) }
            val used = end?.let { taken(it.widthDp) } ?: 0f
            start = offers.starts.pick(most - group.width - used, room - used) { taken(it.widthDp) }
            val both = used + (start?.let { taken(it.widthDp) } ?: 0f)
            val from = if (onRight) group.right + gap else group.left - both
            startRect = start?.let { slot(from, it.widthDp) } ?: RectPx.Zero
            endRect = end?.let { slot(if (start == null) from else from + taken(start.widthDp), it.widthDp) } ?: RectPx.Zero
        }
        return if (start == null && end == null) null else StatusSlots(start, startRect, end, endRect, pad)
    }

    /**
     * Shrinks the two content widths to share [available], never taking either below [floor]
     * while there is room for both. A side that asked for nothing gets nothing.
     */
    private fun fit(lead: Float, trail: Float, available: Float, floor: Float): Pair<Float, Float> {
        if (trail <= 0f) return min(lead, max(available, 0f)) to 0f
        if (lead + trail <= available) return lead to trail
        if (available <= 2f * floor) return available / 2f to available / 2f
        val scale = available / (lead + trail)
        val scaledLead = lead * scale
        val scaledTrail = trail * scale
        return when {
            scaledLead < floor -> floor to available - floor
            scaledTrail < floor -> available - floor to floor
            else -> scaledLead to scaledTrail
        }
    }

    /**
     * The one row pill of a compact activity or a wing. Each side of the sensor is exactly as
     * wide as its own content, so the body is never wider than what it shows, unless
     * [GeometryTuning.balancedSides] evens the two sides out around a centred sensor.
     */
    private fun compactRow(
        display: DisplaySpec,
        cutout: CutoutInfo,
        tuning: GeometryTuning,
        request: LayoutRequest,
        span: Span,
        rowTop: Float,
        rowHeight: Float,
        minRow: Float = 0f,
        endPadDp: Float = IslandSizing.END_PAD_DP,
    ): CompactRow {
        val d = display.density
        val screenW = display.widthPx.toFloat()
        val margin = IslandSizing.SCREEN_MARGIN_DP * d
        val endPad = endPadDp * d
        val gap = IslandSizing.SENSOR_GAP_DP * d
        val minRegion = IslandSizing.MIN_REGION_DP * d
        // The width setting stretches the icon and detail of an activity, not the words of a wing.
        val widthScale = if (request.isWing) 1f else tuning.widthScale
        val leadW = max(request.leadingDp, IslandSizing.MIN_REGION_DP) * d * widthScale
        val trailW = if (request.trailingDp > 0f) max(request.trailingDp, IslandSizing.MIN_REGION_DP) * d * widthScale else 0f
        // A narrower Island setting may take content below the usual minimum, but nothing else may.
        val floor = minRegion * min(1f, widthScale)
        val sensor = cutout.sensor
        val contentInset = min(4f * d, rowHeight * 0.14f)
        val cTop = rowTop + contentInset
        val cBottom = rowTop + rowHeight - contentInset
        val between = if (trailW > 0f) IslandSizing.CONTENT_GAP_DP * d else 0f

        /** The trailing region, or a zero wide marker at [left] when there is nothing to show. */
        fun trailing(left: Float, width: Float, top: Float = cTop, bottom: Float = cBottom) =
            RectPx(left, top, left + width, bottom)

        if (sensor == null) {
            // Centre placement leaves a corner camera unwrapped. The pill stops short of it
            // where its content can give way that far.
            val ignored = if (tuning.placement == IslandPlacement.CENTER) classify(display, IslandPlacement.AUTO).sensor else null
            val reach = ignored?.takeIf { it.bottom > rowTop && it.top < rowTop + rowHeight }
                ?.let { 2f * (max(it.left - screenW / 2f, screenW / 2f - it.right) - gap) }
            val least = 2f * endPad + between + floor * if (trailW > 0f) 2f else 1f
            val room = if (reach == null) span.width else min(span.width, max(reach, least))
            val (lead, trail) = fit(leadW, trailW, room - 2f * endPad - between, floor)
            val width = min(room, endPad + lead + between + trail + endPad)
            val left = (screenW - width) / 2f
            val pill = RectPx(left, rowTop, left + width, rowTop + rowHeight)
            return CompactRow(
                pill,
                RectPx(left + endPad, cTop, left + endPad + lead, cBottom),
                trailing(pill.right - endPad - trail, trail),
            )
        }

        // The sensor leaves no usable room beside it: hang the content row underneath.
        fun underRow(): CompactRow {
            val rowH = max(IslandSizing.MIN_PILL_HEIGHT_DP * d, minRow)
            // Balanced, the row reaches no further on one side of the sensor than the screen
            // lets it reach on the other.
            val balanced = tuning.balancedSides && cutout.side == CutoutSide.CENTER
            val widest = if (balanced) {
                max(sensor.width, 2f * min(sensor.centerX - span.left, span.right - sensor.centerX))
            } else {
                span.width
            }
            val (lead, trail) = fit(leadW, trailW, widest - 2f * endPad - between, floor)
            val width = min(widest, max(sensor.width, endPad + lead + between + trail + endPad))
            val left = (sensor.centerX - width / 2f).coerceIn(span.left, max(span.left, span.right - width))
            val top = sensor.bottom
            val pill = RectPx(min(left, sensor.left), rowTop, max(left + width, sensor.right), top + rowH)
            val inset = 4f * d
            return CompactRow(
                pill,
                RectPx(pill.left + endPad, top + inset, pill.left + endPad + lead, top + rowH - inset),
                trailing(pill.right - endPad - trail, trail, top + inset, top + rowH - inset),
                // A full capsule this tall would round the corners away from under the content.
                radius = rowH / 2f + 3f * d,
            )
        }

        // With nothing beside it, the sensor keeps the same black around it as above and below,
        // which is also what lets the round end of the pill run parallel to the lens.
        val bare = max(IslandSizing.SENSOR_PAD_DP * d, (rowHeight - min(sensor.width, sensor.height)) / 2f)

        when (cutout.side) {
            CutoutSide.CENTER -> {
                val room = min(sensor.left - margin, screenW - margin - sensor.right) - gap - endPad
                if (room < minRegion) return underRow()
                // Words cut down to a sliver beside a wide notch say less than a row of their own.
                if (request.isWing && room < min(max(leadW, trailW), WING_MIN_ROOM_DP * d)) return underRow()
                // And a name that would lose a word beside the camera has the whole row under it.
                if (request.isWing && request.leadingDp > IslandSizing.ICON_DP && leadW > room + 0.5f) return underRow()
                val lead = min(leadW, room)
                val trail = min(trailW, room)
                val before = gap + lead + endPad
                val after = if (trail > 0f) gap + trail + endPad else bare
                val hugging = RectPx(sensor.left - before, rowTop, sensor.right + after, rowTop + rowHeight)
                val even = max(before, after)
                val balanced = RectPx(sensor.left - even, rowTop, sensor.right + even, rowTop + rowHeight)
                // Showing that something else is running matters more than symmetry.
                val wanted = if (request.isWing) 0 else request.bubbleCount
                // There is a camera to wrap here, so none is left for the bubbles to keep off.
                val screen = Span(margin, screenW - margin)
                val costsABubble = bubbles(display, cutout, balanced, screen, wanted).size < bubbles(display, cutout, hugging, screen, wanted).size
                return CompactRow(
                    if (tuning.balancedSides && !costsABubble) balanced else hugging,
                    RectPx(sensor.left - gap - lead, cTop, sensor.left - gap, cBottom),
                    trailing(if (trail > 0f) sensor.right + gap else sensor.right + after, trail),
                )
            }

            CutoutSide.LEFT -> {
                val sensorPad = max(6f * d, (rowHeight - sensor.height) / 2f)
                val left = max(span.left, sensor.left - sensorPad)
                val leadLeft = sensor.right + gap
                val available = screenW - margin - endPad - leadLeft - between
                val needed = if (trailW > 0f) 2f * floor else floor
                if (needed > available) return underRow()
                val (lead, trail) = fit(leadW, trailW, available, floor)
                val trailLeft = leadLeft + lead + between
                val pill = RectPx(left, rowTop, trailLeft + trail + endPad, rowTop + rowHeight)
                return CompactRow(
                    pill,
                    RectPx(leadLeft, cTop, leadLeft + lead, cBottom),
                    trailing(trailLeft, trail),
                )
            }

            CutoutSide.RIGHT -> {
                val sensorPad = max(6f * d, (rowHeight - sensor.height) / 2f)
                val right = min(span.right, sensor.right + sensorPad)
                val trailRight = sensor.left - gap
                val available = trailRight - between - endPad - margin
                val needed = if (trailW > 0f) 2f * floor else floor
                if (needed > available) return underRow()
                val (lead, trail) = fit(leadW, trailW, available, floor)
                val leadRight = trailRight - trail - between
                val pill = RectPx(leadRight - lead - endPad, rowTop, right, rowTop + rowHeight)
                return CompactRow(
                    pill,
                    RectPx(leadRight - lead, cTop, leadRight, cBottom),
                    trailing(trailRight - trail, trail),
                )
            }
        }
    }

    /**
     * The width a card's content gets on this display, in dp. It does not depend on what the card
     * holds, so the content can be planned against it before the card is laid out.
     */
    fun cardBodyWidthDp(display: DisplaySpec, tuning: GeometryTuning, mode: IslandPresentation): Float {
        val probe = layout(display, tuning, LayoutRequest(mode, bodyHeightDp = 1f))
        return probe.body.width / display.density
    }

    /**
     * How tall a card's content can be with the whole card on this display, in dp. A taller one is
     * pushed up by [clampToScreen], its header off the screen. Like [cardBodyWidthDp] it does not
     * depend on what the card holds.
     */
    fun cardBodyRoomDp(display: DisplaySpec, tuning: GeometryTuning, mode: IslandPresentation): Float {
        val probe = layout(display, tuning, LayoutRequest(mode, bodyHeightDp = 1f))
        return (display.heightPx - probe.body.top) / display.density - IslandSizing.CARD_BOTTOM_PAD_DP - IslandSizing.CARD_MARGIN_DP
    }

    /**
     * The room the camera row of a card has for the app's icon and name on this display, in dp.
     * Like [cardBodyWidthDp] it does not depend on what the card holds.
     */
    fun cardHeaderWidthDp(display: DisplaySpec, tuning: GeometryTuning, mode: IslandPresentation): Float {
        val probe = layout(display, tuning, LayoutRequest(mode, bodyHeightDp = 1f))
        return probe.leading.width / display.density
    }

    /**
     * The room the camera row of a card has for its live detail on this display, in dp. A little
     * less while Android's camera and microphone dot rests in that row: see [privacyDot].
     */
    fun cardHeaderValueWidthDp(display: DisplaySpec, tuning: GeometryTuning, mode: IslandPresentation): Float {
        val probe = layout(display, tuning, LayoutRequest(mode, bodyHeightDp = 1f))
        return probe.trailing.width / display.density
    }

    /**
     * Where the bubbles go beside [pill]. Circles first: they decide how many activities can be
     * shown, and the body is sized against them alone, so a wider first bubble never moves it.
     * The first bubble then widens to [firstWidthDp] only where that costs no bubble, stays
     * under [IslandSizing.MAX_BUBBLE_CAPSULE_DP] and, beside a centred camera, stays out of the
     * [IslandSizing.STATUS_KEEP_OUT_DP] at either side of the screen.
     */
    private fun bubbles(
        display: DisplaySpec,
        cutout: CutoutInfo,
        pill: RectPx,
        room: Span,
        count: Int,
        firstWidthDp: Float = 0f,
    ): List<RectPx> {
        if (count <= 0) return emptyList()
        val wanted = count.coerceAtMost(2)
        val d = display.density
        // Beside a body joined to the edge, a bubble floats with a little air above and below.
        val fitting = if (cutout.attachedToTop) pill.height - 4f * d else pill.height
        val full = min(fitting, IslandSizing.MAX_PILL_HEIGHT_DP * d)
        val placed = placeBubbles(display, cutout, pill, room, wanted, full)
        // A smaller bubble is better than hiding that another activity is running.
        val small = IslandSizing.MIN_PILL_HEIGHT_DP * display.density
        val circles = if (placed.size == wanted || small >= full) {
            placed
        } else {
            placeBubbles(display, cutout, pill, room, wanted, small).takeIf { it.size > placed.size } ?: placed
        }

        val capsule = firstWidthDp * d
        // Only at the full height, and only where every activity still gets its own bubble.
        // A reading that fits a circle anyway is left to the circle.
        if (capsule <= full + d || firstWidthDp > IslandSizing.MAX_BUBBLE_CAPSULE_DP || placed.size < wanted) return circles
        val widened = placeBubbles(display, cutout, pill, room, wanted, full, firstWidth = capsule)
        if (widened.size < wanted) return circles
        if (cutout.side == CutoutSide.CENTER) {
            val keepOut = IslandSizing.STATUS_KEEP_OUT_DP * d
            val first = widened[0]
            if (first.left < keepOut || first.right > display.widthPx - keepOut) return circles
        }
        return widened
    }

    private fun placeBubbles(
        display: DisplaySpec,
        cutout: CutoutInfo,
        pill: RectPx,
        room: Span,
        count: Int,
        size: Float,
        firstWidth: Float = size,
    ): List<RectPx> {
        val d = display.density
        val gap = IslandSizing.BUBBLE_GAP_DP * d
        val top = pill.centerY - size / 2f
        var rightEdge = pill.right
        var leftEdge = pill.left
        val result = ArrayList<RectPx>(count)

        fun placeRight(width: Float): Boolean {
            if (rightEdge + gap + width > room.right) return false
            result += RectPx(rightEdge + gap, top, rightEdge + gap + width, top + size)
            rightEdge += gap + width
            return true
        }

        fun placeLeft(width: Float): Boolean {
            if (leftEdge - gap - width < room.left) return false
            result += RectPx(leftEdge - gap - width, top, leftEdge - gap, top + size)
            leftEdge -= gap + width
            return true
        }

        repeat(count) { index ->
            val width = if (index == 0) firstWidth else size
            // Centred bodies alternate sides; corner bodies stack inward.
            val preferRight = when (cutout.side) {
                CutoutSide.LEFT -> true
                CutoutSide.RIGHT -> false
                CutoutSide.CENTER -> index % 2 == 0
            }
            if (preferRight) placeRight(width) || placeLeft(width) else placeLeft(width) || placeRight(width)
        }
        return result
    }

    /**
     * Pulls a nudged body back onto the screen. Cards are built centred and inside the screen, so
     * they are only clamped vertically.
     */
    private fun clampToScreen(
        rect: RectPx,
        display: DisplaySpec,
        span: Span,
        attached: Boolean,
        horizontal: Boolean,
    ): RectPx {
        var dx = 0f
        var dy = 0f
        if (horizontal) {
            if (rect.right > span.right) dx = span.right - rect.right
            if (rect.left + dx < span.left) dx = span.left - rect.left
        }
        val minTop = if (attached) 0f else display.density
        if (rect.top < minTop) dy = minTop - rect.top
        if (rect.bottom + dy > display.heightPx) dy = display.heightPx - rect.bottom
        return if (dx == 0f && dy == 0f) rect else rect.offset(dx, dy)
    }
}
