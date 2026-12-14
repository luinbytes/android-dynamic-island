package dev.luinbytes.dynamicisland.core

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The debug report: it keeps a bounded number of lines and never repeats what a notification says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IslandLogTest {
    private val engine = IslandStateEngine

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        IslandLog.clear()
    }

    @After
    fun tearDown() {
        IslandInteractor.touch(false)
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
        IslandLog.clear()
    }

    private fun content(title: String, subtitle: String) = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.APP),
        accent = IslandPalette.WHITE,
        title = title,
        subtitle = subtitle,
        appLabel = APP_LABEL,
        accessory = IslandAccessory.Label(ACCESSORY),
        actions = listOf(IslandAction("action:0", BUTTON, IslandGlyph.CHECK)),
    )

    private fun secretSource(id: String, revision: Long = 1L, title: String = TITLE) = IslandSource(
        id = id,
        kind = IslandSourceKind.LIVE_UPDATE,
        lifecycle = IslandLifecycle.ACTIVE,
        revision = revision,
        publisherId = "com.example.chat",
        startedAtMillis = 0L,
        updatedAtMillis = 0L,
        content = content(title, SUBTITLE),
    )

    private fun report() = IslandLog.buildReport(
        header = listOf("test"),
        now = "now",
        snapshot = engine.snapshot,
        settings = IslandSettingsStore.settings,
        display = listOf("display"),
        diagnostics = listOf(DiagnosticLine("Audio outputs", HEADSET, reportValue = "1 connected")),
    )

    private fun assertSilent(text: String) {
        for (secret in listOf(TITLE, SUBTITLE, BUTTON, ACCESSORY, APP_LABEL, DETAIL, SECOND_TITLE, HEADSET, TAG, BLOCKED_APP)) {
            assertFalse("the report repeats \"$secret\"", text.contains(secret))
        }
    }

    @Test
    fun theBufferKeepsOnlyTheNewestLines() {
        val extra = 250
        for (i in 0 until IslandLog.CAPACITY + extra) IslandLog.log("test", "line $i")

        val lines = IslandLog.lines()
        assertEquals(IslandLog.CAPACITY, lines.size)
        assertTrue(lines.first().endsWith("[test] line $extra"))
        assertTrue(lines.last().endsWith("[test] line ${IslandLog.CAPACITY + extra - 1}"))
    }

    @Test
    fun aPartlyFilledBufferReadsOldestFirst() {
        IslandLog.log("a", "first")
        IslandLog.log("b", "second")

        val lines = IslandLog.lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].endsWith("[a] first"))
        assertTrue(lines[1].endsWith("[b] second"))
    }

    @Test
    fun aLineThatRepeatsIsCountedNotStoredAgain() {
        repeat(5) { IslandLog.log("test", "same") }
        IslandLog.log("test", "other")
        IslandLog.log("test", "same")

        val lines = IslandLog.lines()
        assertEquals(3, lines.size)
        assertTrue(lines[0].contains("[test] same (and 4 more the same"))
        assertTrue(lines[2].endsWith("[test] same"))
    }

    @Test
    fun theReportOfASnapshotNeverRepeatsWhatItsSourcesSay() {
        val id = "notif:0|com.example.chat|7|$TAG|10123"
        engine.upsert(secretSource(id))
        engine.postAlert(
            IslandAlert(
                id = "notif-alert:0|com.example.chat|7|$TAG|10123",
                content = content(TITLE, SUBTITLE),
                detail = content(TITLE, DETAIL),
                sourceId = id,
            ),
        )

        val text = report()

        assertSilent(text)
        // What it is for: the source is there, by package, kind and a stand in for its key.
        assertTrue(text.contains("com.example.chat"))
        assertTrue(text.contains("kind=LIVE_UPDATE"))
        assertTrue(text.contains("notif:${IslandLog.keyHash("0|com.example.chat|7|$TAG|10123")}"))
        assertTrue(text.contains("presentation=ALERT"))
        assertTrue(text.contains("Audio outputs: 1 connected"))
    }

    @Test
    fun aSessionOfGesturesAndChangesLeavesNoContentInTheLog() {
        val id = "notif:0|com.example.chat|7|$TAG|10123"
        val alertId = "notif-alert:0|com.example.chat|7|$TAG|10123"
        engine.upsert(secretSource(id))
        engine.upsert(secretSource("other:b"))
        IslandInteractor.touch(true)
        IslandInteractor.tap()
        IslandInteractor.touch(false)
        IslandInteractor.swipe(IslandSwipe.LEFT)
        IslandInteractor.swipe(IslandSwipe.UP)
        IslandInteractor.outsideTouch()
        IslandInteractor.swipe(IslandSwipe.UP)
        // A new title brings a hidden source back, and the log says so without the title.
        engine.setHidden(id, true)
        engine.upsert(secretSource(id, revision = 2L, title = SECOND_TITLE))
        engine.upsert(secretSource(id, revision = 2L, title = SECOND_TITLE))
        engine.postAlert(IslandAlert(alertId, content(TITLE, SUBTITLE), detail = content(TITLE, DETAIL), sourceId = id))
        IslandInteractor.longPress()
        IslandInteractor.action(id, "action:0")
        engine.postAlert(IslandAlert(alertId, content(TITLE, SUBTITLE), detail = content(TITLE, DETAIL)))
        IslandInteractor.swipe(IslandSwipe.DOWN)
        IslandInteractor.touchBeside()
        engine.discard(id)
        engine.transition("other:b", 5L, IslandLifecycle.ENDED)

        val log = IslandLog.lines().joinToString("\n")

        assertSilent(log)
        assertSilent(report())
        assertTrue(log.contains("[gesture] tap on"))
        assertTrue(log.contains("[gesture] swipe LEFT on"))
        assertTrue(log.contains("soft dismiss"))
        assertTrue(log.contains("title changed"))
        assertTrue(log.contains("upsert refused"))
        assertTrue(log.contains("[alert] queued notif-alert:#"))
        assertTrue(log.contains("[alert] opened"))
        assertTrue(log.contains("ended other:b as ENDED"))
    }

    @Test
    fun theReportBuiltOnADeviceIsSilentToo() {
        engine.upsert(secretSource("notif:0|com.example.chat|7|$TAG|10123"))
        IslandSettingsStore.setForTest(IslandSettings(blockedPackages = setOf(BLOCKED_APP)))

        val text = IslandLog.report(RuntimeEnvironment.getApplication())

        assertSilent(text)
        assertTrue(text.contains("== Display and layout =="))
        assertTrue(text.contains("blockedPackages=1 apps"))
    }

    @Test
    fun settingsChangesNameTheKeyAndBothValuesButOnlyCountApps() {
        val before = IslandSettings()
        val after = before.copy(
            enabled = true,
            popUpSeconds = 9,
            layer = IslandLayer.ACCESSIBILITY,
            blockedPackages = setOf(BLOCKED_APP, "com.example.other"),
        )

        val change = IslandLog.describeChange(before, after)

        assertTrue(change.contains("enabled false to true"))
        assertTrue(change.contains("popUpSeconds 6 to 9"))
        assertTrue(change.contains("layer OVERLAY to ACCESSIBILITY"))
        assertTrue(change.contains("blockedPackages 0 apps to 2 apps"))
        assertFalse(change.contains(BLOCKED_APP))
        assertFalse(change.contains("haptics"))
        assertEquals("", IslandLog.describeChange(before, before))
        assertFalse(IslandLog.describe(after).contains(BLOCKED_APP))
    }

    @Test
    fun aNotificationKeyIsOnlyEverShownAsAHash() {
        val key = "0|com.example.chat|7|$TAG|10123"

        assertEquals(IslandLog.keyHash(key), IslandLog.keyHash(key))
        assertNotEquals(IslandLog.keyHash(key), IslandLog.keyHash(key + "x"))
        assertEquals(9, IslandLog.keyHash(key).length)
        assertFalse(IslandLog.ref("notif:$key").contains(TAG))
        assertFalse(IslandLog.ref("notif-alert:$key").contains(TAG))
        assertTrue(IslandLog.ref("notif-alert:$key").startsWith("notif-alert:#"))
        // IDs this app makes up itself say nothing about anyone and stay readable.
        assertEquals("timer:abc", IslandLog.ref("timer:abc"))
        assertEquals("none", IslandLog.ref(null))
    }

    private companion object {
        const val TITLE = "Mum calling about Friday"
        const val SECOND_TITLE = "Dinner moved to eight"
        const val SUBTITLE = "Bring the blue folder"
        const val DETAIL = "The whole long message nobody else should read"
        const val BUTTON = "Reply to Mum"
        const val ACCESSORY = "4 unread"
        const val APP_LABEL = "Chatterbox"
        const val HEADSET = "Lu's headphones"
        const val TAG = "conversation-with-mum"
        const val BLOCKED_APP = "com.example.blocked"
    }
}
