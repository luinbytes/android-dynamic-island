package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as Bounds
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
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
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.sources.notification.LockScreenFacts
import dev.luinbytes.dynamicisland.sources.notification.NotificationCards
import dev.luinbytes.dynamicisland.sources.notification.NotificationFacts
import dev.luinbytes.dynamicisland.sources.notification.NotificationParts
import dev.luinbytes.dynamicisland.sources.notification.NotificationShade
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The notifications card on screen: what a touch and a screen reader can do on each row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1900dp-h1500dp-mdpi", application = Application::class)
class NotificationsSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var display by mutableStateOf(DevicePresets.pixel9ProXl)
    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var fontScale by mutableStateOf(1f)
    private var locked by mutableStateOf(false)
    private var generation by mutableStateOf(0)
    private var settings = IslandSettings()
    private val actions = RecordingActions()
    private var bar by mutableStateOf(BarFacts("0:38", BarBattery(48), signal = 4, apps = listOf("com.chat")))

    private fun start() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            key(generation) { SceneFrame(display, snapshot, settings, actions, locked = locked, status = bar, fontScale = fontScale, heightPx = 1_500) }
        }
        rest()
    }

    private fun rest(millis: Long = 2_000L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    private val minute = 60_000L

    private fun item(
        app: String,
        label: String,
        title: String,
        text: String,
        minutes: Int,
        clearable: Boolean = true,
        photo: Bitmap? = null,
        answers: List<NotificationShade.Answer> = emptyList(),
    ) = NotificationShade.Item(
            key = "$app:$title",
            app = app,
            group = "$app:$title",
            summary = false,
            postedAt = System.currentTimeMillis() - minutes * minute,
            clearable = clearable,
            private = true,
            content = IslandContent(
                template = IslandTemplate.MESSAGE,
                icon = photo?.let { IslandIcon.Image(it, circular = true) } ?: IslandIcon.App(app),
                accent = IslandPalette.INFO,
                title = title,
                subtitle = text,
                appLabel = label,
                details = IslandDetails(appIcon = IslandIcon.App(app), postedAtMillis = System.currentTimeMillis() - minutes * minute),
            ),
            answers = answers,
        )

    private var shade = NotificationShade()

    private fun open(vararg items: NotificationShade.Item, locked: Boolean = false): IslandSnapshot {
        shade.show(items.toList(), locked)
        val content = shade.content!!
        val source = IslandSource("notif:all", IslandSourceKind.SYSTEM, IslandLifecycle.ACTIVE, 1L, "test", 0L, 0L, content)
        return IslandSamples.snapshot(SampleState.IDLE).copy(notifications = source).withRestCard(source)
    }

    /** As a locked phone lists it, where one the user made private for its channel names its app alone. */
    private fun lockedItem(app: String, label: String, title: String, text: String, minutes: Int, public: Boolean) =
        NotificationShade.Item(
            key = "$app:$title",
            app = app,
            group = "$app:$title",
            summary = false,
            postedAt = System.currentTimeMillis() - minutes * minute,
            clearable = true,
            private = !public,
            content = NotificationCards.listed(
                NotificationFacts(
                    key = "$app:$title",
                    packageName = app,
                    title = title,
                    text = text,
                    visibility = if (public) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_PRIVATE,
                    lockscreenVisibilityOverride = if (public) NotificationFacts.VISIBILITY_NO_OVERRIDE else Notification.VISIBILITY_PRIVATE,
                ),
                NotificationParts(postTimeMillis = System.currentTimeMillis() - minutes * minute),
                label,
                image = Cases.picture(0xFFFFB347.toInt(), 0xFFFF5E62.toInt()).takeUnless { public },
                LockScreenFacts(locked = true),
            ),
        )

    private val lockedMessage = lockedItem("com.chat", "Messages", "Mia", "Running late", 2, public = false)
    private val lockedWeather = lockedItem("com.weather", "Weather", "Rain at noon", "Take a coat", 9, public = true)

    private val mia = item("com.chat", "Messages", "Mia", "Running late", 2, photo = Cases.picture(0xFFFFB347.toInt(), 0xFFFF5E62.toInt()))
    private val sync = item("com.sync", "Backup", "Backing up", "42 photos left", 5, clearable = false)
    private val invoice = item("com.mail", "Mail", "Invoice for December", "Your invoice is ready to view", 14)
    private val parcel = item("com.mail", "Mail", "Parcel", "Out for delivery", 9)
    private val answers = listOf(
        NotificationShade.Answer("Reply", ready = false),
        NotificationShade.Answer("No worries", ready = true),
        NotificationShade.Answer("\uD83D\uDC4D", ready = true),
    )
    private val asking = item("com.chat", "Messages", "Mia", "Running late, start without me", 2, photo = Cases.picture(0xFFFFB347.toInt(), 0xFFFF5E62.toInt()), answers = answers)
    private val many = (1..7).map { item("com.app$it", "App $it", "Title $it", "Text $it", it) }

    private fun row(start: String): SemanticsNodeInteraction = compose.onNodeWithContentDescription(start, substring = true)

    private fun after(act: () -> Unit): List<String> {
        rest()
        actions.events.clear()
        act()
        rest(300L)
        return actions.events.toList()
    }

    private fun idOf(title: String) = snapshot.selected!!.content.unread.first { it.content.title == title }

    @Test
    fun aRowOpensClearsAndShowsMore() {
        snapshot = open(mia, sync, parcel, invoice)
        start()
        val mia = "Messages, Mia, Running late, 2m"
        assertEquals(listOf("action:notif:all:${idOf("Mia").id}"), after { row(mia).performTouchInput { click() } })
        assertEquals(listOf("action:notif:all:${idOf("Mia").clearId}"), after { row(mia).performTouchInput { swipeLeft() } })
        assertEquals("not one that must stay", emptyList<String>(), after { row("Backup, Backing up").performTouchInput { swipeLeft() } })
        assertEquals(listOf("action:notif:all:${idOf("Parcel").moreId}"), after { row("Show all 2, Parcel").performTouchInput { click() } })
        assertEquals(listOf("action:notif:all:${idOf("Mia").moreId}"), after { row("Show it all, Mia").performTouchInput { click() } })
        assertEquals(listOf("action:notif:all:shade-clear"), after { compose.onNodeWithContentDescription("Clear all").performTouchInput { click() } })
    }

    private fun bounds(start: String): Bounds = row(start).fetchSemanticsNode().boundsInRoot

    @Test
    fun theTopMessageCarriesItsAnswersAndTheOthersKeepTheirsBehindTheArrow() {
        val sam = item("com.sms", "SMS", "Sam", "Lunch?", 4, answers = answers)
        snapshot = open(sync, asking, sam)
        start()
        val chips = idOf("Mia").content.actions
        assertEquals(listOf("action:notif:all:${chips[0].id}"), after { compose.onNodeWithContentDescription("Reply").performTouchInput { click() } })
        assertEquals(listOf("action:notif:all:${chips[1].id}"), after { compose.onNodeWithContentDescription("Reply No worries").performTouchInput { click() } })
        val card = bounds("Messages, Mia")
        for (chip in listOf("Reply", "Reply No worries")) {
            val at = compose.onNodeWithContentDescription(chip).fetchSemanticsNode().boundsInRoot
            assertTrue("$chip at $at on $card", at.top >= card.top && at.bottom <= card.bottom && at.left >= card.left && at.right <= card.right)
        }
        row("Show it all, Mia").assertExists()
        row("Show it all, Sam").assertExists()
    }

    @Test
    fun aSwipeThatStartsOnAnAnswerClearsAndSendsNothing() {
        snapshot = open(asking)
        start()
        val cleared = after { compose.onNodeWithContentDescription("Reply No worries").performTouchInput { swipe(center, center.copy(x = center.x + 600f), 200L) } }
        assertEquals(listOf("action:notif:all:${idOf("Mia").clearId}"), cleared)
    }

    @Test
    fun aPhoneThatLocksUnderTheCardTakesTheAnswersOff() {
        snapshot = open(asking, sync)
        start()
        compose.onNodeWithContentDescription("Reply No worries").assertExists()
        locked = true
        rest()
        compose.onAllNodesWithContentDescription("Reply", substring = true).assertCountEquals(0)
    }

    @Test
    fun nothingOfACardOnItsWayOutDrawsOutsideTheIsland() {
        snapshot = open(item("com.chat", "Messages", "A long name for a sender", "And a line that runs on to the end of its card", 2), parcel, invoice)
        start()
        val body = IslandLayouts.target(snapshot, display, settings, false, status = bar).pill
        val before = shot(1_400)
        row("Messages, A long name").performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(-90f, 0f)) }
        }
        val during = shot(1_400)
        fun differs(columns: IntRange) = columns.any { x -> (0 until 1_400).any { y -> before.getPixel(x, y) != during.getPixel(x, y) } }
        assertTrue("the card follows the finger", differs(body.left.toInt() + 60..body.right.toInt() - 60))
        assertFalse("left of the Island", differs(0..body.left.toInt() - 2))
        assertFalse("right of the Island", differs(body.right.toInt() + 2 until before.width))
        row("Messages, A long name").performTouchInput { up() }
    }

    @Test
    fun aStackOpensIntoACardForEachAndIsClearedInOneSwipe() {
        snapshot = open(mia, parcel, invoice)
        start()
        compose.onAllNodesWithContentDescription("Invoice for December", substring = true).assertCountEquals(0)
        val stack = idOf("Parcel")
        assertEquals(listOf("action:notif:all:${stack.clearId}"), after { row("Mail, Parcel").performTouchInput { swipeLeft() } })
        assertEquals(listOf("action:notif:all:${stack.moreId}"), after { row("Show all 2, Parcel").performTouchInput { click() } })

        shade.unfold(shade.rows.first { it.items.size == 2 })
        snapshot = open(mia, parcel, invoice)
        rest()
        val cards = listOf("Messages, Mia", "Mail, Parcel", "Mail, Invoice for December").map(::bounds)
        cards.zipWithNext { above, below -> assertTrue("$above over $below", above.bottom < below.top) }
        row("Show it all, Invoice for December").assertExists()
    }

    @Test
    fun onALockedPhoneAPrivateRowNamesItsAppAloneAndStillAnswers() {
        snapshot = open(lockedMessage, lockedWeather, locked = true)
        locked = true
        start()
        for (word in listOf("Mia", "Running late")) compose.onAllNodesWithContentDescription(word, substring = true).assertCountEquals(0)
        row("Weather, Rain at noon, Take a coat").assertExists()
        assertEquals(1, compose.onAllNodesWithContentDescription("Messages").fetchSemanticsNodes().size)
        val private = snapshot.selected!!.content.unread.first()
        assertEquals(listOf("action:notif:all:${private.id}"), after { compose.onNodeWithContentDescription("Messages").performTouchInput { click() } })
        assertEquals(listOf("action:notif:all:${private.moreId}"), after { row("Show it all, Messages").performTouchInput { click() } })
    }

    @Test
    fun aShortDragSideClearsNothing() {
        snapshot = open(mia)
        start()
        assertEquals(emptyList<String>(), after { row("Messages, Mia").performTouchInput { swipe(center, center.copy(x = center.x - width * 0.2f), 600L) } })
    }

    @Test
    fun aScreenReaderFindsWhatASwipeAndTheArrowDo() {
        snapshot = open(mia, sync, parcel, invoice)
        start()
        fun offered(start: String) = row(start).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf("Show it all", "Clear"), offered("Messages, Mia").map { it.label })
        assertEquals(listOf("Show it all"), offered("Backup, Backing up").map { it.label })
        assertEquals(listOf("Show all 2", "Clear"), offered("Mail, Parcel").map { it.label })
        assertEquals(
            listOf("action:notif:all:${idOf("Mia").clearId}"),
            after { compose.runOnIdle { offered("Messages, Mia").last().action() } },
        )
        assertEquals(
            listOf("action:notif:all:${idOf("Mia").id}"),
            after { row("Messages, Mia").performSemanticsAction(SemanticsActions.OnClick) },
        )
    }

    @Test
    fun theListScrollsToTheLastRowAndTheCardStillClosesFromItsHeader() {
        snapshot = open(*many.toTypedArray())
        start()
        val end = compose.onNodeWithContentDescription("Clear all").fetchSemanticsNode().positionInRoot.y
        assertTrue("under the end of the list", row("App 7, Title 7").fetchSemanticsNode().positionInRoot.y > end)
        assertEquals("scrolling is not a swipe on the card", emptyList<String>(), after { row("App 4, Title 4").performTouchInput { swipeUp(endY = -400f) } })
        assertEquals(listOf("action:notif:all:${idOf("Title 7").id}"), after { row("App 7, Title 7").performTouchInput { click() } })
        assertEquals(
            listOf("swipe:UP"),
            after { compose.onNodeWithContentDescription("Clear all").performTouchInput { swipe(center, center.copy(y = center.y - 200f), 100L) } },
        )
    }

    @Test
    fun everyRowThatShowsAndClearAllStayInsideTheBodyOnEveryPhone() {
        snapshot = open(*many.toTypedArray())
        start()
        for (preset in DevicePresets.all) for (scale in listOf(1f, 1.15f)) {
            show(preset, scale)
            val body = IslandLayouts.target(snapshot, display.copy(fontScale = scale), settings, false, status = bar).body
            val end = bounds("Clear all")
            assertTrue("${preset.name} at $scale: $end in $body", end.bottom <= body.bottom + 2f)
            // Unclipped: a card the list cuts would end under the start of the row below it, by more than rounding.
            val shown = (1..7).map { compose.onNodeWithContentDescription("App $it, Title $it", substring = true).fetchSemanticsNode() }
                .map { it.positionInRoot.y to it.positionInRoot.y + it.size.height }.filter { (top, _) -> top < end.top - 1f }
            assertTrue("${preset.name} at $scale: ${shown.size} cards", shown.size >= 3)
            for ((top, bottom) in shown) assertTrue("${preset.name} at $scale: $top to $bottom", top >= body.top - 0.5f && bottom <= end.top + 2f)
        }
    }

    @Test
    fun onAShortPhoneTurnedSidewaysTheWholeCardFitsAndEveryNotificationIsAScrollAway() {
        settings = IslandSettings(landscapeMode = LandscapeMode.FULL)
        snapshot = open(*many.toTypedArray())
        start()
        val short = DevicePresets.compactPhone
        for (turned in listOf(DevicePresets.landscape(short), DevicePresets.landscapeReversed(short))) for (scale in listOf(1f, 1.15f)) {
            show(turned, scale)
            val layout = IslandLayouts.target(snapshot, display.copy(fontScale = scale), settings, false, status = bar)
            val body = layout.body
            assertTrue("${turned.name} at $scale: $body in ${layout.pill} of ${turned.heightPx}", body.bottom <= layout.pill.bottom && layout.pill.bottom <= turned.heightPx)
            assertTrue("the header is there too: ${layout.leading}", layout.leading.top >= 0f && layout.leading.bottom <= body.top)
            val clear = compose.onNodeWithContentDescription("Clear all").fetchSemanticsNode()
            val end = clear.positionInRoot.y
            assertTrue("Clear all from $end in $body", end + clear.size.height <= body.bottom + 2f)
            val first = compose.onNodeWithContentDescription("App 1, Title 1", substring = true).fetchSemanticsNode()
            assertTrue("a whole card at least", first.positionInRoot.y >= body.top && first.positionInRoot.y + first.size.height <= end + 2f)
            after { compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 5_000f) } }
            assertTrue("the last one scrolls into view", bounds("App 7, Title 7").height > 0f)
        }
    }

    private fun show(on: DisplaySpec, scale: Float) {
        display = on
        fontScale = scale
        generation++
        rest()
    }

    @Test
    fun theClockEndOfThePillOpensTheNotificationsAndAScreenReaderCanToo() {
        start()
        val clock = compose.onNodeWithContentDescription("0:38, notifications from 1 apps")
        assertEquals(listOf("clock"), after { clock.performSemanticsAction(SemanticsActions.OnClick) })
        snapshot = open(mia)
        rest()
        compose.onAllNodesWithContentDescription("0:38, notifications from 1 apps").assertCountEquals(0)
    }

    /** For looking at. Run with `-Pisland.gallery` and open `build/island-status-bar/notifications.png`, and `notifications-opened.png` for a stack that was opened. */
    @Test
    fun renderCard() {
        assumeTrue("Pass -Pisland.gallery to render the card", System.getProperty("island.gallery") == "true")
        val packages = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        mapOf("com.chat" to 0xFF25D366, "com.mail" to 0xFFE0457B, "com.sync" to 0xFF4C8DF6, "com.news" to 0xFFF38020, "com.bank" to 0xFF5865F2, "com.maps" to 0xFF62DACF, "com.github" to 0xFF6E7681)
            .forEach { (name, colour) -> packages.setApplicationIcon(name, ColorDrawable(colour.toInt())) }
        val news = item("com.news", "News", "Storm warning for the coast", "Trains are expected to be delayed until noon", 31)
        val bank = item("com.bank", "Bank", "Card payment", "You spent 12.40 at the bakery", 64)
        val maps = item("com.maps", "Maps", "Rate your visit", "How was the bakery?", 180)
        val review = item("com.github", "GitHub", "chatgpt-codex-connector wrote a review", "android-dynamic-island #31", 15)
        val passed = item("com.github", "GitHub", "CI passed", "build in 5m 12s", 22)
        val all = arrayOf(asking, review, passed, sync, news, bank, maps)
        snapshot = open(*all)
        start()
        save("notifications.png", shot(1_400))
        shade.unfold(shade.rows.first { it.items.size > 1 })
        snapshot = open(*all)
        save("notifications-opened.png", shot(1_400))
    }

    /** The locked pill over the card a tap on its clock opens. Open `build/island-status-bar/lock-screen.png`. */
    @Test
    fun renderLockScreen() {
        assumeTrue("Pass -Pisland.gallery to render the lock screen", System.getProperty("island.gallery") == "true")
        val packages = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        mapOf("com.chat" to 0xFF25D366, "com.weather" to 0xFF4C8DF6).forEach { (name, colour) -> packages.setApplicationIcon(name, ColorDrawable(colour.toInt())) }
        locked = true
        bar = BarFacts("0:38", BarBattery(48), signal = 4, network = "5G+", apps = listOf("com.chat", "com.weather"))
        start()
        val pill = shot(220)
        snapshot = open(lockedMessage, lockedWeather, locked = true)
        val card = shot(720)
        val sheet = Bitmap.createBitmap(pill.width, pill.height + card.height, Bitmap.Config.ARGB_8888)
        Canvas(sheet).apply {
            drawBitmap(pill, 0f, 0f, null)
            drawBitmap(card, 0f, pill.height.toFloat(), null)
        }
        save("lock-screen.png", sheet)
    }

    private fun shot(height: Int): Bitmap {
        repeat(4) {
            rest(1_000L)
            Thread.sleep(100)
        }
        val bitmap = Bitmap.createBitmap(display.widthPx, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, bitmap.width, bitmap.height), bitmap, {}, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        return bitmap
    }

    private fun save(name: String, bitmap: Bitmap) {
        val out = File("build/island-status-bar").apply { mkdirs() }
        File(out, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
