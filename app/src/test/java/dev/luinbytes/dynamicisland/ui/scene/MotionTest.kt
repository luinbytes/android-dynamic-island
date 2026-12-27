package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandDetails
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.sources.notification.NotificationShade
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What happens between two states, frame by frame: how much work a frame is, and that nothing jumps. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class MotionTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private val display = DevicePresets.pixel9ProXl
    private val idle = IslandSamples.snapshot(SampleState.IDLE)
    private val apps = BarFacts("0:38", BarBattery(48), signal = 4, wifi = 3, apps = listOf("com.chat", "com.mail"))
    private var snapshot: IslandSnapshot by mutableStateOf(idle)
    private var bar: BarFacts by mutableStateOf(apps)

    private fun start() {
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, snapshot, IslandSettings(), RecordingActions(), backdrop = false, status = bar, heightPx = 900) }
        rest()
    }

    private fun rest() {
        compose.mainClock.advanceTimeBy(2_000L)
        compose.waitForIdle()
    }

    private fun <T> frames(count: Int, look: () -> T): List<T> = List(count) {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        look()
    }

    private fun notifications(count: Int): IslandSnapshot {
        val shade = NotificationShade()
        shade.show(
            List(count) {
                val content = IslandContent(
                    template = IslandTemplate.MESSAGE,
                    icon = IslandIcon.App("com.app$it"),
                    accent = IslandPalette.INFO,
                    title = "Sender $it",
                    subtitle = "Running late",
                    appLabel = "App $it",
                    details = IslandDetails(appIcon = IslandIcon.App("com.app$it"), postedAtMillis = 1L),
                )
                NotificationShade.Item("key$it", "com.app$it", "group$it", summary = false, postedAt = 1L, clearable = true, private = false, content = content, open = content)
            },
            false,
        )
        val source = IslandSource("notif:all", IslandSourceKind.SYSTEM, IslandLifecycle.ACTIVE, 1L, "test", 0L, shade.content!!)
        return idle.copy(notifications = source).withRestCard(source)
    }

    @OptIn(InternalComposeTracingApi::class)
    @Test
    fun openingTheNotificationsNeverComposesMoreThanOneCardInAFrame() {
        start()
        var cards = 0
        Composer.setTracer(object : CompositionTracer {
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (info.contains(".NotificationCard (")) cards++
            }
            override fun traceEventEnd() = Unit
            override fun isTraceInProgress() = true
        })
        try {
            snapshot = notifications(12)
            val perFrame = frames(60) { cards.also { cards = 0 } }
            assertTrue("$perFrame", perFrame.max() == 1 && perFrame.sum() >= 12)
        } finally {
            Composer.setTracer(null)
        }
    }

    @Test
    fun aBodySentFurtherMidwayKeepsItsSpeed() {
        fun body(width: Float) = BodyGoal(RectPx(500f - width / 2f, 0f, 500f + width / 2f, 100f), 50f, 50f, 1f)
        val motion = BodyMotion(body(200f))
        var goal by mutableStateOf(body(200f))
        compose.mainClock.autoAdvance = false
        compose.setContent { LaunchedEffect(goal) { motion.animateTo(goal, reduceMotion = false, overshootPx = 0f) } }
        rest()
        goal = body(800f)
        val out = frames(6) { motion.current().width }
        val speed = out[5] - out[4]
        goal = body(900f)
        val steps = (listOf(out.last()) + frames(4) { motion.current().width }).zipWithNext { a, b -> b - a }
        // The first frame still belongs to the old way, and the second is where the new one starts.
        assertTrue("$speed then $steps", speed > 20f && steps.drop(2).min() > speed / 2f)
    }

    @Test
    fun theButtonsOfAPopUpPulledOpenGrowWithIt() {
        snapshot = IslandSamples.snapshot(SampleState.ALERT_MESSAGE)
        start()
        fun left() = compose.onNodeWithContentDescription("Reply").getUnclippedBoundsInRoot().left.value
        val before = left()
        snapshot = snapshot.copy(alertOpened = true)
        val lefts = frames(40, ::left)
        val steps = (listOf(before) + lefts).zipWithNext { a, b -> abs(b - a) }
        assertTrue("$before then $lefts", before - lefts.last() > 40f && steps.max() < (before - lefts.last()) / 3f)
    }

    @Test
    fun theTimeStaysWholeAndNeverJumpsWhileItsBubbleGrowsAndShrinks() {
        val music = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        start()
        val short = IslandLayouts.target(idle, display, IslandSettings(), status = apps).status!!.startCapsule!!
        val long = IslandLayouts.target(music, display, IslandSettings(), status = apps).status!!.startCapsule!!
        for (next in listOf(music, idle)) {
            val before = firstLetter(short.union(long)).first
            snapshot = next
            val digits = frames(40) { firstLetter(short.union(long)) }
            assertEquals("$digits", setOf(digits.last().second), digits.map { it.second }.toSet())
            val way = abs(digits.last().first - before)
            val steps = (listOf(before) + digits.map { it.first }).zipWithNext { a, b -> abs(b - a) }
            assertTrue("$before then $digits", way > 20 && steps.max() < way / 3)
        }
    }

    /** Where the first letter in [area] starts and how wide it is, in pixels. */
    private fun firstLetter(area: RectPx): Pair<Int, Int> {
        val part = Bitmap.createBitmap(area.width.toInt(), area.height.toInt(), Bitmap.Config.ARGB_8888)
        val from = Rect(area.left.toInt(), area.top.toInt(), area.left.toInt() + part.width, area.top.toInt() + part.height)
        PixelCopy.request(compose.activity.window, from, part, {}, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        val lit = (0 until part.width).map { x -> (0 until part.height).any { y -> part.getPixel(x, y) and 0xFF > 128 } }
        val start = lit.indexOf(true)
        return start to lit.drop(start).takeWhile { it }.size
    }
}
