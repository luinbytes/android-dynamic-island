package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandChronometer
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandDetails
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSegmentedProgress
import dev.luinbytes.dynamicisland.core.IslandSelectionOrigin
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.robolectric.Shadows.shadowOf
import kotlin.math.min
import kotlin.math.roundToInt

/** The test window is 1 px per dp, so a display's pixel sizes can be used directly as dp. */
internal const val WINDOW_QUALIFIERS = "w1900dp-h1000dp-mdpi"

internal typealias SceneRule = AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

internal fun sceneRule(): SceneRule = createAndroidComposeRule<ComponentActivity>()

/** The app manifest does not declare the bare test activity, so tell the fake package manager. */
internal fun SceneRule.registered(): RuleChain = RuleChain.outerRule(object : ExternalResource() {
    override fun before() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }
}).around(this)

internal class RecordingActions : IslandSceneActions {
    val events = ArrayList<String>()
    override fun onTap() { events += "tap"; order += "tap" }
    override fun onClockTap() { events += "clock" }
    override fun onStatusTap() { events += "status" }
    override fun onLongPress() { events += "longPress"; order += "longPress" }
    override fun onBubbleTap(sourceId: String) { events += "bubble:$sourceId" }
    /** False plays a host that drops swipes: what the finger landed on is gone by the time they arrive. */
    var takesSwipes = true
    val droppedSwipes = ArrayList<IslandSwipe>()
    override fun onSwipe(direction: IslandSwipe): Boolean {
        if (!takesSwipes) {
            droppedSwipes += direction
            return false
        }
        events += "swipe:$direction"
        order += "swipe:$direction"
        return true
    }
    override fun onAction(sourceId: String, actionId: String) { events += "action:$sourceId:$actionId" }
    override fun onSeek(sourceId: String, positionMs: Long) { events += "seek:$sourceId" }
    override fun onHold(sourceId: String, actionId: String) { events += "hold:$sourceId:$actionId" }
    override fun onSlider(sourceId: String, sliderId: String, value: Int) { events += "slider:$sourceId:$sliderId:$value" }

    override fun onReply(sourceId: String, actionId: String, text: String, fromChoice: Boolean) { events += "reply:$sourceId:$actionId:$text:$fromChoice" }
    override fun onReplyTyping(hasText: Boolean) { events += "typing:$hasText" }
    override fun onOpen() { events += "open" }
    override fun onDragCommit() { events += "commit" }

    /** Finger down and finger up reports, kept apart from the gestures they belong to. */
    val touches = ArrayList<Boolean>()
    override fun onInteraction(touching: Boolean) {
        touches += touching
        order += if (touching) "down" else "lift"
    }

    /** Touches that landed in the scene but on nothing. */
    var outsides = 0
    override fun onOutside() { outsides++ }

    /** Gestures and finger reports in the order they arrived, to check which came first. */
    val order = ArrayList<String>()

    /** The room asked for when a finger lands on the body, and the null that gives it back. */
    val reaches = ArrayList<RectPx?>()
    override fun onReach(bounds: RectPx?) { reaches += bounds }
}

/** The test window is this tall, see [WINDOW_QUALIFIERS]. */
private const val WINDOW_HEIGHT_PX = 1000

/**
 * How much of the display the frame shows, from the top. A phone on its side is shown down to
 * the bottom of the test window, since its camera sits half way down the edge.
 */
internal fun topAreaHeight(display: DisplaySpec): Int =
    if (display.isLandscape) minOf(display.heightPx, WINDOW_HEIGHT_PX) else (display.heightPx * 0.3f).roundToInt()

/** How much of the display the frame shows, from the left: all of it, or the camera end of a phone on its side. */
internal fun leftAreaWidth(display: DisplaySpec): Int =
    if (display.isLandscape) (display.widthPx * 0.3f).roundToInt() else display.widthPx

/** The scene over a wallpaper, with the camera drawn on top so anything hidden by it shows. */
@Composable
internal fun SceneFrame(
    display: DisplaySpec,
    snapshot: IslandSnapshot,
    settings: IslandSettings,
    actions: IslandSceneActions,
    locked: Boolean = false,
    backdrop: Boolean = true,
    fontScale: Float = 1f,
    status: BarFacts? = null,
    heightPx: Int = topAreaHeight(display),
    onSettled: (IslandLayout) -> Unit = {},
) = CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
    // The display reports the text scale, as the probe does on a phone, so the layout is sized for it.
    val scaled = display.copy(fontScale = fontScale)
    val target = IslandLayouts.target(snapshot, scaled, settings, locked, status = status)
    val home = IslandLayouts.home(scaled, settings, status)
    val reach = IslandLayouts.reach(snapshot, scaled, settings, locked, status = status)
    Box(
        Modifier
            .size(leftAreaWidth(display).dp, heightPx.dp)
            .drawBehind {
                if (!backdrop) return@drawBehind
                drawRect(
                    Brush.linearGradient(
                        listOf(Color(0xFF16324A), Color(0xFF3B2A55), Color(0xFF14181F)),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                )
            },
    ) {
        IslandScene(snapshot, target, home, settings, Offset.Zero, locked, actions, reach = reach, onSettled = onSettled, status = status)
        if (backdrop) {
            val sensor = IslandGeometry.classify(display, settings.placement).sensor ?: IslandGeometry.sideCutout(display)?.sensor
            Canvas(Modifier.fillMaxSize()) {
                if (sensor == null) return@Canvas
                val attached = sensor.top <= 1.5f * display.density
                val radius = if (attached) min(sensor.height * 0.45f, 14f * display.density) else min(sensor.width, sensor.height) / 2f
                val topLeft = Offset(sensor.left, sensor.top)
                val size = Size(sensor.width, sensor.height)
                drawRoundRect(Color(0xFF26262B), topLeft, size, CornerRadius(radius))
                drawRoundRect(Color(0xFF4A4A52), topLeft, size, CornerRadius(radius), style = Stroke(2f))
            }
        }
    }
}

internal object Cases {
    private fun source(id: String, kind: IslandSourceKind, content: IslandContent) = IslandSource(
        id = id,
        kind = kind,
        lifecycle = IslandLifecycle.ACTIVE,
        revision = 1L,
        publisherId = "test",
        startedAtMillis = 0L,
        updatedAtMillis = 0L,
        content = content,
    )

    fun snapshot(
        presentation: IslandPresentation,
        contents: List<IslandContent>,
        alert: IslandAlert? = null,
        queued: Int = 0,
    ): IslandSnapshot {
        val sources = contents.mapIndexed { i, c -> source("case:$i", IslandSourceKind.OTHER, c) }
        return IslandSnapshot(
            version = 1L,
            policyVersion = IslandStateEngine.POLICY_VERSION,
            sourcesById = sources.associateBy { it.id },
            visibleIds = sources.map { it.id },
            selectedId = sources.firstOrNull()?.id,
            selectionOrigin = IslandSelectionOrigin.AUTOMATIC,
            presentation = presentation,
            expandedSourceId = sources.firstOrNull()?.id.takeIf { presentation == IslandPresentation.EXPANDED },
            alert = alert,
            queuedCount = queued,
        )
    }

    fun picture(top: Int, bottom: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { shader = LinearGradient(0f, 0f, 160f, 160f, top, bottom, Shader.TileMode.CLAMP) }
        Canvas(bitmap).drawRect(0f, 0f, 160f, 160f, paint)
        return bitmap
    }

    /**
     * A screenshot as the photo library's thumbnail gives it: upright at a phone's shape, a light
     * screen with a header, two lines of text and a picture, so its crop can be seen.
     */
    fun screenshot(): Bitmap {
        val bitmap = Bitmap.createBitmap(162, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(0xFFE9EEF0.toInt())
        paint.color = 0xFF9FB0B8.toInt()
        canvas.drawRect(14f, 40f, 148f, 56f, paint)
        paint.color = 0xFFC4D0D5.toInt()
        canvas.drawRect(14f, 66f, 108f, 80f, paint)
        paint.color = 0xFF7CC8FF.toInt()
        canvas.drawRoundRect(14f, 96f, 148f, 330f, 14f, 14f, paint)
        return bitmap
    }

    /** A start or end badge as a maps app sends it: a square picture with a dot or a flag on it. */
    fun marker(colour: Int, flag: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = colour
        canvas.drawRect(0f, 0f, 96f, 96f, paint)
        paint.color = 0xFFFFFFFF.toInt()
        if (flag) {
            canvas.drawRect(34f, 24f, 40f, 74f, paint)
            canvas.drawRect(40f, 24f, 68f, 46f, paint)
        } else {
            canvas.drawCircle(48f, 48f, 16f, paint)
        }
        return bitmap
    }

    val downloadWithActions = IslandSamples.download().copy(
        actions = listOf(IslandAction("pause", "Pause", IslandGlyph.PAUSE), IslandAction("cancel", "Cancel", role = IslandActionRole.DESTRUCTIVE)),
    )
    val indeterminate = IslandSamples.download().copy(
        title = "Preparing update",
        subtitle = "This can take a minute",
        progress = IslandProgress.Indeterminate,
        accessory = IslandAccessory.Ring(IslandProgress.Indeterminate),
    )
    val torch = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.FLASHLIGHT),
        accent = IslandPalette.WARNING,
        title = "Torch",
        subtitle = "On",
        accessory = IslandAccessory.Label("On"),
    )
    val torchWithActions = torch.copy(actions = listOf(IslandAction("off", "Turn off", role = IslandActionRole.PRIMARY)))
    val message = IslandContent(
        template = IslandTemplate.MESSAGE,
        icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
        accent = IslandPalette.INFO,
        title = "Priya Raman",
        subtitle = "Running ten minutes late, save me a seat near the window if you can and order me a flat white",
        appLabel = "Messages",
        sensitive = true,
        details = IslandDetails(postedAtMillis = System.currentTimeMillis() - 2 * 60_000L),
    )
    val messageWithActions = message.copy(
        actions = listOf(
            IslandAction("reply", "Reply", role = IslandActionRole.PRIMARY),
            IslandAction("read", "Mark as read"),
        ),
    )
    fun incomingCall() = IslandSamples.call().copy(
        icon = IslandIcon.Image(picture(0xFFFFB347.toInt(), 0xFFFF5E62.toInt()), circular = true),
        title = "Alexandria Montgomery-Whitfield",
        subtitle = "Incoming call",
        accessory = IslandAccessory.None,
        actions = listOf(
            IslandAction("decline", "Decline", IslandGlyph.PHONE_END, IslandActionRole.DESTRUCTIVE),
            IslandAction("answer", "Answer", IslandGlyph.PHONE, IslandActionRole.POSITIVE),
        ),
    )
    fun mediaArtworkNoProgress() = IslandSamples.media().copy(
        artwork = picture(0xFF5B86E5.toInt(), 0xFF36D1DC.toInt()),
        title = "A Very Long Song Title That Will Not Fit On One Line",
        progress = null,
    )
    /** Everything a notification can bring at once: sender, picture, long text, a bar and three buttons. */
    fun richNotification() = IslandContent(
        template = IslandTemplate.MESSAGE,
        icon = IslandIcon.Image(picture(0xFFB06AB3.toInt(), 0xFF4568DC.toInt()), circular = true),
        accent = IslandPalette.FOCUS,
        title = "Design review",
        subtitle = "Lena shared a file",
        appLabel = "Workspace",
        actions = listOf(
            IslandAction("open", "Open", role = IslandActionRole.PRIMARY),
            IslandAction("reply", "Reply"),
            IslandAction("mute", "Mute"),
        ),
        details = IslandDetails(
            appIcon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
            headerText = "lena@studio.example",
            longText = "Lena shared a file with you and left three comments on the second page of the layout draft for tomorrow",
            largeIcon = picture(0xFFF7971E.toInt(), 0xFFFFD200.toInt()),
        ),
    )

    /** A route with traffic: every stretch keeps its colour and only the thumb shows the position. */
    fun route() = IslandSamples.delivery().copy(
        title = "Home in 24 min",
        subtitle = "Heavy traffic on the ring road",
        appLabel = "Maps",
        accent = IslandPalette.NAVIGATION,
        accessory = IslandAccessory.Label("18:42"),
        details = IslandDetails(
            segmentedProgress = IslandSegmentedProgress(
                segments = listOf(
                    IslandSegmentedProgress.Segment(40, IslandPalette.NAVIGATION),
                    IslandSegmentedProgress.Segment(15, IslandPalette.WARNING),
                    IslandSegmentedProgress.Segment(20, IslandPalette.DANGER),
                    IslandSegmentedProgress.Segment(25, IslandPalette.NAVIGATION),
                ),
                progress = 33,
                styledByProgress = false,
                startIcon = marker(0xFF30D158.toInt(), flag = false),
                endIcon = marker(0xFFFF453A.toInt(), flag = true),
            ),
        ),
    )

    /** A live update with a clock of its own and a bar whose amount is not known. */
    fun rideSearch(now: Long = android.os.SystemClock.elapsedRealtime()) = IslandSamples.delivery().copy(
        title = "Finding your driver",
        subtitle = null,
        appLabel = "Ride",
        accessory = IslandAccessory.None,
        details = IslandDetails(
            chronometer = IslandChronometer(now - 75_000L),
            segmentedProgress = IslandSegmentedProgress(
                segments = listOf(IslandSegmentedProgress.Segment(100, IslandPalette.INFO)),
                indeterminate = true,
            ),
        ),
    )

    val messageAlert = IslandAlert("case:alert", message.copy(sensitive = false, accessory = IslandAccessory.None))

    /** A pop up from an app, with a name, a title and a few words: far narrower than a card. */
    val shortAlert = IslandAlert(
        "case:short",
        IslandContent(
            template = IslandTemplate.MESSAGE,
            icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
            accent = IslandPalette.INFO,
            title = "Sam",
            subtitle = "On my way",
            appLabel = "Messages",
        ),
    )
    val shortAlertWithButton = shortAlert.copy(
        id = "case:short-button",
        content = shortAlert.content.copy(actions = listOf(IslandAction("reply", "Reply", role = IslandActionRole.PRIMARY))),
    )

    /** A message pop up as it arrives, with what pulling it open adds: the whole text and the buttons. */
    val messageAlertWithMore = messageAlert.copy(
        id = "case:more",
        sourceId = "case:gone",
        detail = messageWithActions.copy(sensitive = false, accessory = IslandAccessory.None),
    )
    val pausedTimer = IslandSamples.timer().copy(
        accessory = IslandAccessory.Frozen("1:08:42"),
        actions = listOf(
            IslandAction("resume", "Resume", IslandGlyph.PLAY, IslandActionRole.PRIMARY),
            IslandAction("clear", "Cancel", IslandGlyph.CLOSE),
        ),
    )
}
