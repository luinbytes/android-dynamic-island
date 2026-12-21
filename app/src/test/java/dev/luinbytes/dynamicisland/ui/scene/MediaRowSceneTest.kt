package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The music card's row of buttons with a player's own buttons in it, and the bars beside the camera. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class MediaRowSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var display by mutableStateOf(DevicePresets.centerHole)
    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var fontScale by mutableStateOf(1f)
    private var generation by mutableStateOf(0)
    private val settings = IslandSettings()
    private val actions = RecordingActions()

    private fun card(content: IslandContent) = Cases.snapshot(IslandPresentation.EXPANDED, listOf(content))

    private fun start(initial: IslandSnapshot, on: DisplaySpec = DevicePresets.centerHole, scale: Float = 1f) {
        compose.mainClock.autoAdvance = false
        display = on
        snapshot = initial
        fontScale = scale
        compose.setContent {
            key(generation) { SceneFrame(display, snapshot, settings, actions, backdrop = false, fontScale = fontScale) }
        }
        rest()
    }

    private fun show(next: IslandSnapshot, on: DisplaySpec, scale: Float = 1f) {
        display = on
        snapshot = next
        fontScale = scale
        generation++
        rest()
    }

    private fun rest(millis: Long = 2_000L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
    }

    /** The left and right edge of a button, in the pixels the layout is worked out in. */
    private fun edges(label: String): Pair<Float, Float> {
        val bounds = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
        return bounds.left to bounds.right
    }

    private fun body() = IslandLayouts.target(snapshot, display.copy(fontScale = fontScale), settings).body

    // ------------------------------------------------------------------ where the buttons go

    @Test
    fun threeButtonsSitWhereTheyAlwaysDid() {
        // The row before a player's own buttons existed: centred, 24 dp between the targets.
        assertEquals(listOf(92f, 164f, 236f), transportOffsets(3, 1, 376f, 48f))
        assertEquals(listOf(128f, 200f), transportOffsets(2, -1, 376f, 48f))
        assertEquals(listOf(164f), transportOffsets(1, 0, 376f, 48f))
        assertEquals(emptyList<Float>(), transportOffsets(0, -1, 376f, 48f))
    }

    @Test
    fun playStaysOnTheCentreLineWhateverStandsBesideIt() {
        for (width in listOf(240f, 268f, 308f, 368f, 376f)) for (count in 1..5) for (primary in 0 until count) {
            // The rows a player can cause: at most two buttons on either side of play.
            if (maxOf(primary, count - 1 - primary) > 2) continue
            val offsets = transportOffsets(count, primary, width, 48f)
            assertEquals("$count buttons, play at $primary, $width wide", width / 2f, offsets[primary] + 24f, 0.001f)
            assertTrue("nothing leaves the body", offsets.first() >= -0.001f && offsets.last() + 48f <= width + 0.001f)
            val pitches = offsets.zipWithNext { a, b -> b - a }
            assertTrue("one even pitch", pitches.all { abs(it - pitches.first()) < 0.001f })
            assertTrue("targets never overlap on a card this wide", pitches.all { it >= 48f - 0.001f })
        }
    }

    @Test
    fun aRowThatCannotKeepItsMainButtonInTheMiddleIsCentredAsAGroup() {
        // No player causes this, but any app may hand the card five buttons with the main one first.
        for (width in listOf(240f, 308f, 376f)) for (count in 4..5) for (primary in listOf(0, count - 1)) {
            val offsets = transportOffsets(count, primary, width, 48f)
            val name = "$count buttons, main at $primary, $width wide: $offsets"
            assertTrue(name, offsets.first() >= -0.001f && offsets.last() + 48f <= width + 0.001f)
            assertTrue("no target overlaps where there is room: $name", offsets.zipWithNext { a, b -> b - a }.all { it >= 48f - 0.001f })
        }
        val group = transportOffsets(5, 0, 308f, 48f)
        assertEquals("centred as a group", 154f, (group.first() + group.last() + 48f) / 2f, 0.001f)
        assertEquals(transportOffsets(5, -1, 308f, 48f), group)
    }

    @Test
    fun aRowWithOneButtonMoreOnOneSideIsSpacedAsIfBothSidesWereFull() {
        val five = transportOffsets(5, 2, 308f, 48f)
        val four = transportOffsets(4, 1, 308f, 48f)
        // Adding or dropping the far left button moves nothing else.
        assertEquals(five.drop(1), four)
    }

    @Test
    fun onABodyTooNarrowForFiveTargetsTheyCloseUpButStayInside() {
        val offsets = transportOffsets(5, 2, 220f, 48f)
        assertTrue(offsets.first() >= 0f && offsets.last() + 48f <= 220f + 0.001f)
        // The 40 dp circles inside the 48 dp targets still do not touch.
        assertTrue(offsets.zipWithNext { a, b -> b - a }.all { it >= 40f })
    }

    @Test
    fun fiveButtonsFitTheBodyOfEveryPhoneAndPlayIsInTheMiddle() {
        start(IslandSamples.snapshot(SampleState.IDLE))
        val labels = listOf("Shuffle", "Previous", "Pause", "Next", "Like")
        for (preset in DevicePresets.all) for (scale in listOf(1f, 1.5f)) {
            show(card(IslandSamples.mediaFiveButtons()), preset, scale)
            val body = body()
            val found = labels.map(::edges)
            val name = "${preset.name} at $scale"
            assertTrue("$name: five 48 dp targets fit", body.width / preset.density >= 240f)
            assertEquals("$name: play is on the centre line", body.centerX, (found[2].first + found[2].second) / 2f, 1f)
            assertTrue("$name: the row starts inside the body", found.first().first >= body.left - 0.5f)
            assertTrue("$name: the row ends inside the body", found.last().second <= body.right + 0.5f)
            found.zipWithNext { a, b -> assertTrue("$name: targets are in order and apart", b.first >= a.second - 0.5f) }
            found.forEach { assertEquals("$name: a full target", 48f * preset.density, it.second - it.first, 1f) }
        }
    }

    @Test
    fun withFourButtonsPlayIsStillInTheMiddle() {
        start(IslandSamples.snapshot(SampleState.IDLE))
        for (preset in listOf(DevicePresets.pixel9ProXl, DevicePresets.compactPhone, DevicePresets.leftHole)) {
            show(card(IslandSamples.mediaFourButtons()), preset)
            val body = body()
            val (left, right) = edges("Pause")
            assertEquals(preset.name, body.centerX, (left + right) / 2f, 1f)
            assertTrue(edges("Like").second <= body.right + 0.5f)
        }
    }

    @Test
    fun aPlayerWithOnlyPlayAndNextKeepsPlayInTheMiddle() {
        val content = IslandSamples.media().copy(actions = IslandSamples.media().actions.drop(1))
        start(card(content))
        val body = body()
        val (left, right) = edges("Pause")
        assertEquals(body.centerX, (left + right) / 2f, 1f)
        assertTrue(edges("Next").first >= right - 0.5f)
    }

    // ------------------------------------------------------------------ what they do

    @Test
    fun aPlayersOwnButtonReportsItsActionAndNeverATap() {
        start(card(IslandSamples.mediaFiveButtons()))
        compose.onNodeWithContentDescription("Like").performTouchInput { click() }
        rest(100L)
        compose.onNodeWithContentDescription("Shuffle").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:custom:like", "action:case:0:custom:shuffle"), actions.events)
    }

    @Test
    fun rewindAndFastForwardReportTheirActions() {
        start(card(IslandSamples.mediaRewind()))
        compose.onNodeWithContentDescription("Rewind").performTouchInput { click() }
        rest(100L)
        compose.onNodeWithContentDescription("Fast forward").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:rewind", "action:case:0:forward"), actions.events)
    }

    @Test
    fun aButtonThatBringsOnlyThePlayersPictureIsDrawnWithItAndStillPresses() {
        // A picture that cannot be loaded must not take the card down with it.
        val broken = IslandIcon.Platform(android.graphics.drawable.Icon.createWithResource("not.an.installed.app", 12345), "not.an.installed.app")
        val own = IslandIcon.Platform(
            android.graphics.drawable.Icon.createWithResource(compose.activity, dev.luinbytes.dynamicisland.R.drawable.ic_island),
            compose.activity.packageName,
        )
        val content = IslandSamples.media().copy(
            actions = listOf(
                IslandAction("custom:0", "Shuffle", icon = own),
                IslandAction("toggle", "Pause", IslandGlyph.PAUSE, IslandActionRole.PRIMARY),
                IslandAction("custom:1", "Like", icon = broken),
            ),
        )
        start(card(content))
        Thread.sleep(40L)
        shadowOf(Looper.getMainLooper()).idle()
        rest(400L)
        compose.onNodeWithContentDescription("Shuffle").performTouchInput { click() }
        rest(100L)
        compose.onNodeWithContentDescription("Like").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:custom:0", "action:case:0:custom:1"), actions.events)
    }

    // ------------------------------------------------------------------ the bars

    private var wave by mutableStateOf(IslandAccessory.Waveform(animating = true))
    private var calm by mutableStateOf(false)
    private val accent = Color(0xFF00C853)

    /** The bars alone, ten times their size on black, so their heights can be read off the pixels. */
    private fun startBars(initial: IslandAccessory.Waveform, reduceMotion: Boolean = false) {
        compose.mainClock.autoAdvance = false
        wave = initial
        calm = reduceMotion
        compose.setContent {
            CompositionLocalProvider(LocalMotion provides if (calm) IslandMotion.REDUCED else IslandMotion.FULL) {
                Box(Modifier.size(300.dp, 200.dp).background(Color.Black)) {
                    Waveform(wave, accent, width = 230.dp, height = 180.dp)
                }
            }
        }
        rest(1_000L)
    }

    /** The height of each of the five bars in pixels, and the colour they are drawn in. */
    private fun bars(): Pair<List<Int>, Int> {
        val bitmap = Bitmap.createBitmap(230, 180, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, 230, 180), bitmap, { }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        var colour = 0
        val heights = (0 until 5).map { i ->
            val x = i * 50 + 15
            (0 until 180).count { y ->
                val pixel = bitmap.getPixel(x, y)
                val lit = (pixel shr 16 and 0xFF) + (pixel shr 8 and 0xFF) + (pixel and 0xFF) > 60
                if (lit && y == 90) colour = pixel
                lit
            }
        }
        bitmap.recycle()
        return heights to colour
    }

    private fun isGreen(pixel: Int) = (pixel shr 8 and 0xFF) > 150 && (pixel shr 16 and 0xFF) < 80 && (pixel and 0xFF) < 140
    private fun isGrey(pixel: Int) = abs((pixel shr 16 and 0xFF) - (pixel shr 8 and 0xFF)) < 12 && abs((pixel shr 8 and 0xFF) - (pixel and 0xFF)) < 12

    @Test
    fun whilePlayingTheBarsMoveInTheAccentColourAndStayInBounds() {
        startBars(IslandAccessory.Waveform(animating = true, seed = 7))
        val seen = HashSet<List<Int>>()
        repeat(8) {
            val (heights, colour) = bars()
            seen += heights
            assertTrue("in the accent colour", isGreen(colour))
            heights.forEach { assertTrue("$heights", it in (180 * WAVE_MIN).toInt() - 1..180) }
            rest(240L)
        }
        assertTrue("the bars moved: $seen", seen.size >= 6)
    }

    @Test
    fun withReducedMotionTheBarsStandStillAtTheirRestingHeights() {
        startBars(IslandAccessory.Waveform(animating = true, seed = 7), reduceMotion = true)
        val (first, colour) = bars()
        rest(700L)
        val (second, _) = bars()
        assertEquals(first, second)
        assertTrue(isGreen(colour))
        (0 until 5).forEach { i -> assertEquals("bar $i", 180f * waveRest(i), first[i].toFloat(), 2f) }
    }

    @Test
    fun aPausedPlayerShowsFiveLowDotsThatDoNotMove() {
        startBars(IslandAccessory.Waveform(animating = false, seed = 7))
        val (first, _) = bars()
        rest(700L)
        val (second, _) = bars()
        assertEquals(first, second)
        first.forEach { assertEquals(180f * 0.2f, it.toFloat(), 2f) }
    }

    @Test
    fun pausingSinksTheBarsAndPlayingRaisesThemAgain() {
        startBars(IslandAccessory.Waveform(animating = true, seed = 7))
        wave = IslandAccessory.Waveform(animating = false, seed = 7)
        rest(1_000L)
        bars().first.forEach { assertEquals(180f * 0.2f, it.toFloat(), 2f) }
        wave = IslandAccessory.Waveform(animating = true, seed = 7)
        rest(1_000L)
        val seen = (0 until 6).map { bars().first.also { rest(240L) } }.toSet()
        assertTrue(seen.size >= 4)
        assertTrue(seen.any { heights -> heights.any { it > 180 * 0.5f } })
    }

    @Test
    fun aWaitingPlayerShowsALowGreyRipple() {
        startBars(IslandAccessory.Waveform(animating = false, busy = true, seed = 7))
        val seen = HashSet<List<Int>>()
        repeat(8) {
            val (heights, colour) = bars()
            seen += heights
            assertTrue("grey, not the accent: ${Integer.toHexString(colour)}", isGrey(colour))
            heights.forEach { assertTrue("$heights", it <= (180 * 0.65f).toInt() + 1 && it >= (180 * 0.25f).toInt() - 1) }
            rest(240L)
        }
        assertTrue("the ripple moved: $seen", seen.size >= 5)
    }

    @Test
    fun aWaitingPlayerWithReducedMotionShowsStillGreyBars() {
        startBars(IslandAccessory.Waveform(animating = false, busy = true), reduceMotion = true)
        val (first, colour) = bars()
        rest(700L)
        assertEquals(first, bars().first)
        assertTrue(isGrey(colour))
    }

    @Test
    fun twoTracksDrawDifferentBarsAtTheSameMoment() {
        startBars(IslandAccessory.Waveform(animating = true, seed = "One".hashCode()))
        rest(500L)
        val one = bars().first
        compose.mainClock.autoAdvance = false
        wave = IslandAccessory.Waveform(animating = true, seed = "Two".hashCode())
        compose.waitForIdle()
        // Same moment, other track: only the seed changed between the two captures.
        compose.mainClock.advanceTimeBy(40L)
        assertNotEquals(one, bars().first)
    }

    @Test
    fun theBarsAreRedrawnAboutThirtyTimesASecondNotOnEveryFrame() {
        startBars(IslandAccessory.Waveform(animating = true, seed = 7))
        // The test clock runs frames 16 ms apart; a new drawing must come on fewer than all of them.
        var changes = 0
        var last = bars().first
        repeat(60) {
            compose.mainClock.advanceTimeByFrame()
            val now = bars().first
            if (now != last) changes++
            last = now
        }
        assertTrue("redrawn on $changes of 60 frames", changes in 15..36)
    }
}
