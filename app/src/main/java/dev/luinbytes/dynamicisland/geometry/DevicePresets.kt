package dev.luinbytes.dynamicisland.geometry

/**
 * Representative displays for the in-app preview and for tests. The numbers are typical for each
 * cutout family, not measurements of a named retail device, except [pixel9ProXl].
 */
object DevicePresets {

    private fun spec(
        name: String,
        width: Int,
        height: Int,
        density: Float,
        statusBarDp: Float,
        cutouts: List<RectPx> = emptyList(),
        path: RectPx? = null,
        cornerDp: Float? = null,
    ) = DisplaySpec(
        widthPx = width,
        heightPx = height,
        density = density,
        statusBarHeightPx = (statusBarDp * density).toInt(),
        cutouts = cutouts,
        cutoutPathBounds = path,
        name = name,
        cornerRadiusPx = cornerDp?.let { it * density },
    )

    /** Round hole in the centre, reported precisely. */
    val centerHole = spec(
        "Centre punch hole", 1080, 2400, 2.625f, 34f,
        cutouts = listOf(RectPx(503f, 30f, 577f, 104f)),
        path = RectPx(503f, 30f, 577f, 104f),
        cornerDp = 40f,
    )

    /**
     * The owner's phone, a Pixel 9 Pro XL: 1344 x 2992 at 3.0x with a 199 px status bar and a
     * round hole in the centre. The size and place of the hole and the corner radius are taken
     * from a screenshot, not from the device's own report.
     */
    val pixel9ProXl = DisplaySpec(
        widthPx = 1344,
        heightPx = 2992,
        density = 3f,
        statusBarHeightPx = 199,
        cutouts = listOf(RectPx(626f, 54f, 718f, 146f)),
        cutoutPathBounds = RectPx(626f, 54f, 718f, 146f),
        name = "Pixel 9 Pro XL",
        cornerRadiusPx = 57f * 3f,
    )

    /** Round hole in the centre whose bounding box is stretched up to the display edge. */
    val centerHoleCoarse = spec(
        "Centre punch hole (coarse report)", 1080, 2340, 3f, 30f,
        cutouts = listOf(RectPx(504f, 0f, 576f, 96f)),
    )

    /** Small hole on a tall, narrow, high-density display. */
    val smallCenterHole = spec(
        "Small centre hole", 1440, 3120, 3.5f, 30f,
        cutouts = listOf(RectPx(680f, 28f, 760f, 108f)),
        path = RectPx(684f, 32f, 756f, 104f),
        cornerDp = 32f,
    )

    /** Floating pill-shaped cutout, as on phones with dual front sensors. */
    val centerPill = spec(
        "Centre pill", 1179, 2556, 3f, 54f,
        cutouts = listOf(RectPx(402f, 33f, 777f, 144f)),
        path = RectPx(402f, 33f, 777f, 144f),
        cornerDp = 55f,
    )

    /** Hole near the left corner. */
    val leftHole = spec(
        "Left corner hole", 1080, 2340, 2.75f, 36f,
        cutouts = listOf(RectPx(44f, 34f, 124f, 114f)),
        path = RectPx(44f, 34f, 124f, 114f),
    )

    /** Hole near the right corner. */
    val rightHole = spec(
        "Right corner hole", 1440, 3040, 3.5f, 39f,
        cutouts = listOf(RectPx(1262f, 36f, 1370f, 144f)),
        path = RectPx(1262f, 36f, 1370f, 144f),
    )

    /** Wide dual-camera pill near the right corner. */
    val rightPill = spec(
        "Right corner pill", 1440, 3040, 3.5f, 42f,
        cutouts = listOf(RectPx(1130f, 34f, 1372f, 148f)),
        path = RectPx(1130f, 34f, 1372f, 148f),
    )

    /** Teardrop notch joined to the top edge. */
    val teardrop = spec(
        "Teardrop notch", 1080, 2340, 2.75f, 30f,
        cutouts = listOf(RectPx(470f, 0f, 610f, 82f)),
        path = RectPx(470f, 0f, 610f, 82f),
    )

    /** Wide notch housing a speaker and sensors. */
    val wideNotch = spec(
        "Wide notch", 1170, 2532, 3f, 47f,
        cutouts = listOf(RectPx(267f, 0f, 903f, 96f)),
        path = RectPx(267f, 0f, 903f, 96f),
        cornerDp = 47f,
    )

    /** Tall, very wide notch that leaves little room either side. */
    val tallNotch = spec(
        "Tall wide notch", 1440, 2960, 3.5f, 49f,
        cutouts = listOf(RectPx(300f, 0f, 1140f, 171f)),
        path = RectPx(300f, 0f, 1140f, 171f),
    )

    /** No cutout: a bezel, a pop-up camera or an under-display camera. */
    val noCutout = spec("No cutout", 1080, 2400, 2.75f, 28f)

    /** Small, low-density display. */
    val compactPhone = spec(
        "Small phone", 720, 1600, 2f, 24f,
        cutouts = listOf(RectPx(336f, 14f, 384f, 62f)),
        path = RectPx(336f, 14f, 384f, 62f),
        cornerDp = 24f,
    )

    /** Unfolded foldable inner display with a hole off to the right. */
    val foldableInner = spec(
        "Foldable inner display", 1812, 2176, 2.625f, 32f,
        cutouts = listOf(RectPx(1500f, 28f, 1570f, 98f)),
        path = RectPx(1500f, 28f, 1570f, 98f),
    )

    /** Two holes reported as separate rectangles. */
    val dualHoles = spec(
        "Dual holes", 1080, 2400, 2.75f, 36f,
        cutouts = listOf(RectPx(430f, 34f, 510f, 114f), RectPx(540f, 34f, 620f, 114f)),
    )

    val all: List<DisplaySpec> = listOf(
        centerHole,
        pixel9ProXl,
        centerHoleCoarse,
        smallCenterHole,
        centerPill,
        leftHole,
        rightHole,
        rightPill,
        teardrop,
        wideNotch,
        tallNotch,
        noCutout,
        compactPhone,
        foldableInner,
        dualHoles,
    )

    /**
     * The same display turned the other way, with its cutouts on the right edge, as a phone
     * reports them at `Surface.ROTATION_270`.
     */
    fun landscapeReversed(portrait: DisplaySpec): DisplaySpec {
        fun turn(r: RectPx) = RectPx(portrait.heightPx - r.bottom, r.left, portrait.heightPx - r.top, r.right)
        return portrait.copy(
            widthPx = portrait.heightPx,
            heightPx = portrait.widthPx,
            rotation = 3,
            cutouts = portrait.cutouts.map(::turn),
            cutoutPathBounds = portrait.cutoutPathBounds?.let(::turn),
            // Nothing here says where the indicator goes on a turned phone.
            privacyIndicator = null,
            name = "${portrait.name} (landscape, camera right)",
        )
    }

    /** The same display turned to landscape, with its cutouts moved to the left edge. */
    fun landscape(portrait: DisplaySpec): DisplaySpec = portrait.copy(
        widthPx = portrait.heightPx,
        heightPx = portrait.widthPx,
        rotation = 1,
        cutouts = portrait.cutouts.map { RectPx(it.top, portrait.widthPx - it.right, it.bottom, portrait.widthPx - it.left) },
        cutoutPathBounds = portrait.cutoutPathBounds?.let {
            RectPx(it.top, portrait.widthPx - it.right, it.bottom, portrait.widthPx - it.left)
        },
        name = "${portrait.name} (landscape)",
    )
}
