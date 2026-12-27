package dev.luinbytes.dynamicisland.core

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import dev.luinbytes.dynamicisland.statusbar.BarItem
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
    fun theIconsTakenOffTheStatusBarAreNamedNotCountedAsApps() {
        val after = IslandSettings(statusBarHiddenIcons = setOf(BarItem.VPN.name))

        assertEquals("statusBarHiddenIcons [] to [VPN]", IslandLog.describeChange(IslandSettings(), after))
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

    @Test
    fun aNotificationCategoryIsOnlyLoggedWhenItIsOneOfThePlatformsOwn() {
        // Every CATEGORY_ constant this platform version defines is written out as it is.
        val platform = android.app.Notification::class.java.fields
            .filter { it.name.startsWith("CATEGORY_") && it.type == String::class.java }
            .map { it.get(null) as String }
        assertTrue("found ${platform.size}", platform.size >= 20)
        for (category in platform) assertEquals(category, IslandLog.category(category))

        // Anything an app made up may carry a name, and is not.
        for (made in listOf(TAG, "chat with Mum", "msg ", "MSG", "", "call:+31612345678", "x".repeat(400))) {
            assertEquals("\"$made\"", "custom", IslandLog.category(made))
        }
        assertEquals("none", IslandLog.category(null))
    }

    @Test
    fun anExceptionKeepsItsClassAndOnlyTheStartOfItsMessage() {
        val long = "Unable to add window " + "android.view.ViewRootImpl\$W@1a2b3c ".repeat(20) + TAG
        val text = IslandLog.failure(android.view.WindowManager.BadTokenException(long))

        assertTrue(text, text.startsWith("android.view.WindowManager\$BadTokenException: Unable to add window"))
        assertEquals("the class, a colon, a space and 80 characters", "android.view.WindowManager\$BadTokenException".length + 2 + 80, text.length)
        assertFalse(text.contains(TAG))
        assertEquals("java.lang.IllegalStateException", IslandLog.failure(IllegalStateException()))
        assertEquals("java.lang.SecurityException: short", IslandLog.failure(SecurityException("short")))
    }

    @Test
    fun theStatusWatchIgnoresEveryStateWriteButTheFewItReads() {
        IslandLog.readHost()
        // The state objects behind the settings, to tell a real change from a frame of animation.
        val read = HashSet<Any>()
        Snapshot.observe(readObserver = { read += it }) { IslandSettingsStore.settings }
        assertEquals(1, read.size)

        // What an animation does: a state of its own, written and applied frame after frame.
        val frame = mutableStateOf(0)
        // Whatever was written before this test has been told about, and the new state is old
        // enough for a write to it to count as a change.
        Snapshot.sendApplyNotifications()
        Snapshot.takeSnapshot().dispose()
        var seen = 0
        var hits = 0
        val stop = Snapshot.registerApplyObserver { changed, _ ->
            seen++
            if (IslandLog.hostChanged(changed)) hits++
        }
        try {
            repeat(200) {
                frame.value = it + 1
                Snapshot.sendApplyNotifications()
            }
            assertEquals("every frame is seen", 200, seen)
            assertEquals("and none of them is this log's business", 0, hits)

            IslandSettingsStore.setForTest(IslandSettings(haptics = false, enabled = true))
            Snapshot.sendApplyNotifications()
            assertEquals("a settings change is", 1, hits)
        } finally {
            stop.dispose()
        }
        assertTrue(IslandLog.hostChanged(read))
        assertFalse(IslandLog.hostChanged(emptySet()))
    }

    @Test
    fun theStatusLineIsOnlyWrittenWhenWhatItSaysChanged() {
        fun statusLines() = IslandLog.lines().count { it.contains("[status] ") }
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, layer = IslandLayer.ACCESSIBILITY))
        IslandLog.onHost()
        IslandLog.clear()

        // A setting the line does not mention: checked, and nothing to say.
        IslandSettingsStore.setForTest(IslandSettings(haptics = true, layer = IslandLayer.ACCESSIBILITY, popUpSeconds = 9))
        repeat(50) { IslandLog.onHost() }
        assertEquals(0, statusLines())

        IslandSettingsStore.setForTest(IslandSettings(layer = IslandLayer.OVERLAY))
        repeat(50) { IslandLog.onHost() }
        assertEquals(1, statusLines())
        assertTrue(IslandLog.lines().last().contains("layer=OVERLAY"))
    }

    @Test
    fun anEngineLineIsOnlyWrittenWhenWhatIsShowingChanged() {
        fun engineLines() = IslandLog.lines().count { it.contains("[engine] v") }
        val id = "notif:0|com.example.chat|7|$TAG|10123"
        engine.upsert(secretSource(id))
        IslandLog.onEngine(engine.snapshot)
        IslandLog.clear()

        // A download ticking: a new revision and new words a hundred times, and nothing to say.
        for (revision in 2L..101L) {
            engine.upsert(secretSource(id, revision = revision, title = "$SECOND_TITLE $revision"))
            IslandLog.onEngine(engine.snapshot)
        }
        assertEquals(0, engineLines())

        engine.setExpanded(id, true)
        IslandLog.onEngine(engine.snapshot)
        IslandLog.onEngine(engine.snapshot)
        assertEquals(1, engineLines())
        // The "shows" line for the open card follows it, so look for the engine line itself.
        assertTrue(IslandLog.lines().last { it.contains("[engine] v") }.contains("presentation=EXPANDED"))
        assertTrue(IslandLog.lines().last().contains("[shows] EXPANDED"))
        assertSilent(IslandLog.lines().joinToString("\n"))
    }

    @Test
    fun theQuickComparisonAgreesWithTheLineItStandsInFor() {
        // Every kind of change the engine line can show, and some it cannot. Comparing the
        // snapshots field by field must give the answer that comparing the two lines would.
        val id = "notif:0|com.example.chat|7|$TAG|10123"
        val alertId = "notif-alert:0|com.example.chat|7|$TAG|10123"
        val seen = ArrayList<IslandSnapshot>()
        val stop = engine.addListener { seen += it }
        seen += engine.snapshot
        engine.upsert(secretSource(id))
        engine.upsert(secretSource(id, revision = 2L, title = SECOND_TITLE))
        engine.upsert(secretSource(id, revision = 3L).let { it.copy(content = it.content.copy(actions = emptyList())) })
        engine.upsert(secretSource(id, revision = 4L).let { it.copy(content = it.content.copy(template = IslandTemplate.PROGRESS)) })
        engine.upsert(secretSource(id, revision = 5L).copy(priority = 3))
        engine.upsert(secretSource(id, revision = 6L).copy(publisherId = "com.example.other"))
        engine.upsert(secretSource(id, revision = 7L).copy(lifecycle = IslandLifecycle.STALE))
        engine.upsert(secretSource("other:b"))
        engine.upsert(secretSource("other:b", revision = 2L).copy(kind = IslandSourceKind.TIMER))
        engine.select("other:b")
        engine.setExpanded("other:b", true)
        engine.cycle(1, keepExpanded = true)
        engine.collapse()
        engine.setHidden(id, true)
        engine.restoreHidden()
        engine.postAlert(IslandAlert(alertId, content(TITLE, SUBTITLE), detail = content(TITLE, DETAIL), sourceId = id))
        engine.postAlert(IslandAlert(alertId, content(SECOND_TITLE, SUBTITLE), detail = content(TITLE, DETAIL), sourceId = id))
        engine.postAlert(IslandAlert(alertId, content(TITLE, SUBTITLE), detail = content(TITLE, DETAIL), durationMillis = 9_000L))
        engine.openAlert(alertId)
        engine.postAlert(IslandAlert("second", content(TITLE, SUBTITLE)))
        engine.dismissAlert(alertId)
        engine.clearAlerts()
        engine.discard(id)
        engine.transition("other:b", 9L, IslandLifecycle.ENDED)
        stop()

        assertTrue("a session worth checking: ${seen.size}", seen.size > 20)
        var same = 0
        for (a in seen) {
            for (b in seen) {
                val lines = IslandLog.describe(a, counters = false) == IslandLog.describe(b, counters = false)
                assertEquals("v${a.version} against v${b.version}", lines, IslandLog.sameForLog(a, b))
                if (lines && a !== b) same++
            }
        }
        assertTrue("some pairs differ only in what the line leaves out", same > 0)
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

    @Test
    fun groupingAndTheFullscreenFilterAreLoggedWithoutContent() {
        engine.upsert(secretSource("notif:0|com.example.chat|7|$TAG|10123"))
        engine.upsert(secretSource("notif:0|com.example.chat|8|$TAG|10123"))
        engine.setFloor(IslandPriority.NAVIGATION)
        engine.postAlert(IslandAlert("notif-alert:0|com.example.chat|7|$TAG|10123", content(TITLE, SUBTITLE)))
        engine.setWithheld(setOf("notif:0|com.example.chat|7|$TAG|10123"))
        engine.setFloor(0)

        val log = IslandLog.lines().joinToString("\n")

        assertSilent(log)
        assertTrue(log, log.contains("groups sharing one place: app:com.example.chat=2"))
        assertTrue(log, log.contains("floor 0 to 70"))
        assertTrue(log, log.contains("below the floor 70"))
        assertTrue(log, log.contains("[engine] withheld [notif:#"))
        assertTrue(log, log.contains("floor 70 to 0"))
    }

    @Test
    fun aPressedButtonIsLoggedByItsPlaceNeverByItsLabel() {
        val id = "notif:0|com.example.chat|7|$TAG|10123"
        engine.upsert(secretSource(id))
        // No listener is bound in a test, so the press is refused; the lines are written all the same.
        IslandInteractor.action(id, "action:0")
        engine.markPending(id, "action:0")
        engine.upsert(secretSource(id, revision = 2L).let { it.copy(content = it.content.copy(actions = listOf(IslandAction("action:0", SECOND_TITLE)))) })
        engine.releasePending(id, "action:0")
        engine.markPending(id, "action:0")
        engine.clearPending(id, "action:0")
        engine.markPending(id, "action:0")
        engine.discard(id)

        val log = IslandLog.lines().joinToString("\n")

        assertSilent(log)
        assertTrue(log, log.contains("button action:0 on notif:#"))
        assertTrue(log, log.contains("waits for its app"))
        assertTrue(log, log.contains("free again: its app had answered"))
        assertTrue(log, log.contains("free again: stopped waiting"))
        assertTrue(log, log.contains("free again: the activity is gone"))
    }

    private fun shownLines() = IslandLog.lines().filter { it.contains("[shows] ") }

    @Test
    fun aPopUpIsDescribedByItsShapeAndNeverByItsWords() {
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
        IslandLog.onEngine(engine.snapshot)

        val log = IslandLog.lines().joinToString("\n")

        assertSilent(log)
        val shown = shownLines().last()
        assertTrue(shown, shown.contains("[shows] ALERT notif-alert:#"))
        assertTrue(shown, shown.contains("kind=LIVE_UPDATE from=com.example.chat"))
        assertTrue(shown, shown.contains("template=STATUS"))
        assertTrue(shown, shown.contains("title=yes text=yes appName=yes accessory=label"))
        assertTrue(shown, shown.contains("buttons=[CHECK]"))
        assertTrue(shown, shown.contains("lockRedacted=no"))
    }

    @Test
    fun anActivityAndItsBubblesAreDescribedOnceUntilTheirShapeChanges() {
        val id = "notif:0|com.example.chat|7|$TAG|10123"
        engine.upsert(secretSource(id))
        IslandLog.onEngine(engine.snapshot)
        val before = shownLines().size

        // New words in the same layout are no news to this line.
        engine.upsert(secretSource(id, revision = 2L, title = SECOND_TITLE))
        IslandLog.onEngine(engine.snapshot)
        assertEquals(before, shownLines().size)

        // A button more is.
        engine.upsert(
            secretSource(id, revision = 3L, title = SECOND_TITLE).let {
                it.copy(content = it.content.copy(actions = it.content.actions + IslandAction("action:1", BUTTON, IslandGlyph.REPLY)))
            },
        )
        IslandLog.onEngine(engine.snapshot)

        val lines = shownLines()
        assertEquals(before + 1, lines.size)
        assertTrue(lines.last(), lines.last().contains("buttons=[CHECK, REPLY]"))

        // A second activity shows up as a bubble beside it.
        engine.upsert(secretSource("other:b"))
        IslandLog.onEngine(engine.snapshot)
        assertTrue(shownLines().last(), shownLines().last().contains("bubbles=["))

        // A bubble whose drawing changes, with the same kind and layout, is news too.
        val withBubble = shownLines().size
        engine.upsert(
            secretSource("other:b", revision = 2L).let {
                it.copy(content = it.content.copy(accessory = IslandAccessory.Glyph(IslandGlyph.MUSIC)))
            },
        )
        IslandLog.onEngine(engine.snapshot)
        assertEquals(withBubble + 1, shownLines().size)
        assertTrue(shownLines().last(), shownLines().last().contains("accessory=glyph:MUSIC"))
        assertSilent(shownLines().joinToString("\n"))
    }

    @Test
    fun aPrivateCardOnALockedPhoneSaysTheLockScreenHidItsWords() {
        val secret = content(TITLE, SUBTITLE).copy(sensitive = true)

        val locked = IslandLog.shape(secret, locked = true)
        val open = IslandLog.shape(secret, locked = false)

        assertTrue(locked.redacted)
        assertFalse(locked.text)
        assertTrue(locked.buttons.isEmpty())
        assertFalse(open.redacted)
        assertTrue(open.text)
        assertEquals(listOf("CHECK"), open.buttons)
        assertSilent(locked.toString() + open.toString())
    }

    @Test
    fun anIdleIslandSaysItShowsNothing() {
        IslandLog.onEngine(engine.snapshot)
        assertTrue(shownLines().joinToString(), shownLines().last().endsWith("[shows] IDLE nothing"))
    }

    @Test
    fun anOpenCardListsNoBubblesBecauseItCoversThem() {
        val id = "notif:0|com.example.chat|7|$TAG|10123"
        engine.upsert(secretSource(id))
        engine.upsert(secretSource("other:b"))
        assertTrue(IslandLog.shown(engine.snapshot, locked = false).bubbles.isNotEmpty())

        engine.setExpanded(engine.snapshot.selectedId!!, true)

        val shown = IslandLog.shown(engine.snapshot, locked = false)
        assertEquals(IslandPresentation.EXPANDED, shown.presentation)
        assertTrue(shown.bubbles.toString(), shown.bubbles.isEmpty())
    }

    @Test
    fun anOpenReplyFieldIsShownInPlaceOfTheButtons() {
        val withReply = content(TITLE, SUBTITLE).copy(reply = IslandReply("action:0"))
        engine.postAlert(IslandAlert("notif-alert:0|com.example.chat|7|$TAG|10123", withReply, detail = withReply))
        val typing = engine.snapshot.copy(alertOpened = true, composing = true)

        val open = IslandLog.shown(typing, locked = false)
        assertTrue(open.replyField)
        assertEquals(emptyList<String>(), open.main?.buttons)
        assertTrue(open.toString(), open.toString().contains("replyField=open"))
        assertSilent(open.toString())

        assertFalse(IslandLog.shown(typing, locked = true).replyField)
        assertFalse(IslandLog.shown(typing.copy(composing = false), locked = false).replyField)
    }

    @Test
    fun theReportEndsWithTheLinesThatWereLoggedAndNotWithItself() {
        IslandLog.log("gesture", "a line only the log holds")
        val report = IslandLog.report(RuntimeEnvironment.getApplication())
        val log = report.substringAfter("== Log, oldest first (")
        assertTrue(report, log.startsWith("1 lines"))
        assertTrue(report, log.contains("[gesture] a line only the log holds"))
        assertFalse("the report must not be printed again as its own log", log.contains("== Now =="))
    }
}
