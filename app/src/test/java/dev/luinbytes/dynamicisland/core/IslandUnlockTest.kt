package dev.luinbytes.dynamicisland.core

import android.app.Application
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.sources.DeviceSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * "Unlock to continue" and the routing of a reply, with a stand in for the unlock prompt: what
 * a tap on a locked phone asks for, and that nothing opens until the phone really is unlocked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IslandUnlockTest {
    private val engine = IslandStateEngine
    private val snapshot get() = engine.snapshot

    /** An adapter that records what reaches it. */
    private class Owner : IslandAdapter {
        override val idPrefix = "case"
        val opened = ArrayList<String>()
        val replies = ArrayList<String>()
        var deferPresses = false
        override fun start(context: android.content.Context) = Unit
        override fun performAction(sourceId: String, actionId: String): Boolean {
            if (!deferPresses) return true
            IslandRuntime.requestUnlock("button") {}
            return false
        }
        override fun open(sourceId: String): Boolean {
            opened += sourceId
            return true
        }
        override fun reply(sourceId: String, actionId: String, text: String, fromChoice: Boolean): Boolean {
            replies += "$sourceId/$actionId/$fromChoice"
            return true
        }
    }

    private val owner = Owner()
    private var prompts = 0
    private var promptStarts = true

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandLog.clear()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        IslandRuntime.adaptersForTest = listOf(owner)
        IslandRuntime.lockedForTest = true
        IslandRuntime.unlockPromptForTest = {
            prompts++
            promptStarts
        }
    }

    @After
    fun tearDown() {
        IslandRuntime.onUnlockResult(false, "test over")
        IslandRuntime.adaptersForTest = null
        IslandRuntime.lockedForTest = null
        IslandRuntime.unlockPromptForTest = null
        IslandInteractor.touch(false)
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
    }

    private fun pass(millis: Long) = ShadowLooper.idleMainLooper(millis, TimeUnit.MILLISECONDS)

    private fun content(title: String, canOpen: Boolean = true) = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.APP),
        accent = IslandPalette.WHITE,
        title = title,
        subtitle = "Subtitle",
        canOpen = canOpen,
    )

    private fun start(id: String) = engine.upsert(
        IslandSource(id, IslandSourceKind.OTHER, IslandLifecycle.ACTIVE, 1L, "test", 0L, content(id)),
    )

    private fun popUp(id: String, sourceId: String?, reply: IslandReply? = null) = engine.postAlert(
        IslandAlert(id, content(id), sourceId = sourceId, detail = content("$id in full").copy(reply = reply)),
    )

    private fun unlocked() {
        IslandRuntime.lockedForTest = false
        IslandRuntime.onUnlockPromptShown()
        IslandRuntime.onUnlockResult(true, "unlocked")
    }

    // region Opening

    @Test
    fun aTapOnAPopUpOnALockedPhoneAsksForTheUnlockAndOpensOnlyAfterIt() {
        popUp("alert", "case:chat")
        IslandInteractor.tap()
        assertEquals(1, prompts)
        assertTrue("nothing opens behind the lock screen", owner.opened.isEmpty())
        assertNotNull("the pop up waits", snapshot.alert)
        assertTrue(IslandRuntime.awaitingUnlock)

        unlocked()
        assertEquals(listOf("case:chat"), owner.opened)
        assertNull("dismissed with the open", snapshot.alert)
        assertFalse(IslandRuntime.awaitingUnlock)
    }

    @Test
    fun backingOutOfThePromptOpensNothingEverAgain() {
        popUp("alert", "case:chat")
        IslandInteractor.tap()
        IslandRuntime.onUnlockPromptShown()
        IslandRuntime.onUnlockResult(false, "the user backed out")
        assertTrue(owner.opened.isEmpty())
        assertNotNull(snapshot.alert)
        // A late success with nothing waiting does nothing.
        IslandRuntime.onUnlockResult(true, "unlocked")
        pass(60_000L)
        assertTrue(owner.opened.isEmpty())
    }

    @Test
    fun anUnlockedPhoneOpensAtOnceAndAsksForNothing() {
        IslandRuntime.lockedForTest = false
        popUp("alert", "case:chat")
        IslandInteractor.tap()
        assertEquals(0, prompts)
        assertEquals(listOf("case:chat"), owner.opened)
        assertNull(snapshot.alert)
    }

    @Test
    fun anOpenCardAndAPillSetToOpenItsAppAskForTheUnlockToo() {
        start("case:a")
        assertTrue(engine.setExpanded("case:a", true))
        IslandInteractor.tap()
        assertEquals(1, prompts)
        assertTrue(owner.opened.isEmpty())
        unlocked()
        assertEquals(listOf("case:a"), owner.opened)

        IslandRuntime.lockedForTest = true
        engine.collapse()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, tapAction = IslandTapAction.OPEN_APP))
        IslandInteractor.tap()
        assertEquals(2, prompts)
        assertEquals("not yet", 1, owner.opened.size)
        assertNull("and the pill did not open into its card instead", snapshot.expandedSourceId)
        unlocked()
        assertEquals(listOf("case:a", "case:a"), owner.opened)
    }

    @Test
    fun aPopUpWithNothingBehindItJustGoesAndAsksForNothing() {
        popUp("alert", null)
        IslandInteractor.tap()
        assertEquals(0, prompts)
        assertNull(snapshot.alert)
    }

    @Test
    fun whereThePromptCannotBeStartedTheAppOpensAsItUsedTo() {
        promptStarts = false
        popUp("alert", "case:chat")
        IslandInteractor.tap()
        assertEquals(listOf("case:chat"), owner.opened)
        assertFalse(IslandRuntime.awaitingUnlock)
    }

    @Test
    fun aTapSetToOpenTheAppDoesNotAlsoExpandThePillWhereThePromptCannotBeStarted() {
        promptStarts = false
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, tapAction = IslandTapAction.OPEN_APP))
        start("case:chat")
        IslandInteractor.tap()
        assertEquals("opened, once", listOf("case:chat"), owner.opened)
        assertNull("and not expanded as well", snapshot.expandedSourceId)
    }

    @Test
    fun aPopUpThatWasPulledOpenClosesWhenTheScreenGoesDarkOrThePhoneLocks() {
        IslandRuntime.lockedForTest = false
        popUp("message", null)
        popUp("later", null)
        assertTrue(engine.openAlert("message"))
        assertTrue(snapshot.alertOpened)

        IslandRuntime.closeForDarkOrLockedScreen("test: screen off")

        assertFalse(snapshot.alertOpened)
        assertEquals("what waited behind it is not held up", "later", snapshot.alert?.id)
        // One in its short form is left to run its time.
        IslandRuntime.closeForDarkOrLockedScreen("test: screen off")
        assertEquals("later", snapshot.alert?.id)
    }

    @Test
    fun whereThePromptNeverAppearsTheAppOpensAsItUsedToAndOnlyOnce() {
        popUp("alert", "case:chat")
        IslandInteractor.tap()
        pass(IslandRuntime.UNLOCK_NO_SHOW_MS + 100L)
        assertEquals(listOf("case:chat"), owner.opened)
        IslandRuntime.onUnlockResult(true, "unlocked")
        pass(IslandRuntime.UNLOCK_TIMEOUT_MS)
        assertEquals(1, owner.opened.size)
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, log.contains("did not appear"))
    }

    @Test
    fun aPromptThatIsOnScreenButNeverAnsweredIsDroppedAfterHalfAMinute() {
        popUp("alert", "case:chat")
        IslandInteractor.tap()
        IslandRuntime.onUnlockPromptShown()
        pass(IslandRuntime.UNLOCK_TIMEOUT_MS + 100L)
        assertFalse(IslandRuntime.awaitingUnlock)
        assertTrue(owner.opened.isEmpty())
    }

    @Test
    fun aNewerRequestReplacesTheOneThatWaited() {
        val ran = ArrayList<String>()
        assertTrue(IslandRuntime.unlockThen("first") { ran += "first" })
        assertTrue(IslandRuntime.unlockThen("second") { ran += "second" })
        unlocked()
        assertEquals(listOf("second"), ran)
    }

    @Test
    fun unlockThenRunsAtOnceOnAnUnlockedPhone() {
        IslandRuntime.lockedForTest = false
        var ran = false
        assertTrue(IslandRuntime.unlockThen("now") { ran = true })
        assertTrue(ran)
        assertEquals(0, prompts)
    }

    @Test
    fun aButtonThatWaitsForTheUnlockIsNeitherPressedNorLeftWaitingForItsApp() {
        engine.upsert(
            IslandSource(
                "case:a", IslandSourceKind.OTHER, IslandLifecycle.ACTIVE, 1L, "test", 0L,
                content("case:a").copy(actions = listOf(IslandAction("action:0", "Pay"))),
            ),
        )
        owner.deferPresses = true
        assertFalse(IslandInteractor.action("case:a", "action:0"))
        assertFalse(snapshot.isPending("case:a", "action:0"))
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, log.contains("waits for the phone to be unlocked"))
    }

    // endregion

    // region Replies

    private val reply = IslandReply("action:0", suggestions = listOf("On my way"))

    @Test
    fun anAnswerIsRoutedToTheOwnerOfThePopUpThatShowsIt() {
        IslandRuntime.lockedForTest = false
        popUp("alert", "case:chat", reply)
        assertTrue(engine.openAlert("alert"))
        assertTrue(IslandInteractor.reply("case:chat", "action:0", "On my way", fromChoice = true))
        assertEquals(listOf("case:chat/action:0/true"), owner.replies)
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, log.contains("via choice sent=true"))
        assertFalse("never the words", log.contains("On my way"))
    }

    @Test
    fun noAnswerLeavesALockedPhone() {
        popUp("alert", "case:chat", reply)
        engine.openAlert("alert")
        assertFalse(IslandInteractor.reply("case:chat", "action:0", "On my way", fromChoice = true))
        assertTrue(owner.replies.isEmpty())
        assertEquals("and no prompt comes up for it", 0, prompts)
    }

    @Test
    fun noAnswerGoesToAPopUpThatIsGoneOrNotOpenOrHasAnotherReplyButton() {
        IslandRuntime.lockedForTest = false
        popUp("alert", "case:chat", reply)
        assertFalse("not pulled open", IslandInteractor.reply("case:chat", "action:0", "On my way", fromChoice = true))
        engine.openAlert("alert")
        assertFalse("another button", IslandInteractor.reply("case:chat", "action:1", "On my way", fromChoice = true))
        assertFalse("another pop up", IslandInteractor.reply("case:other", "action:0", "On my way", fromChoice = true))
        engine.dismissAlert("alert")
        assertFalse("gone", IslandInteractor.reply("case:chat", "action:0", "On my way", fromChoice = true))
        assertTrue(owner.replies.isEmpty())
    }

    // endregion

    @Test
    fun aRequestMadeWhileThePromptIsUpIsServedByThatPrompt() {
        val ran = ArrayList<String>()
        IslandRuntime.unlockThen("first") { ran += "first" }
        IslandRuntime.onUnlockPromptShown()
        assertTrue(IslandRuntime.unlockThen("second", orElse = { ran += "behind the lock screen" }) { ran += "second" })
        assertEquals("the prompt is not started again", 1, prompts)
        pass(IslandRuntime.UNLOCK_NO_SHOW_MS + 5_000L)
        assertTrue("and still waits for a slow PIN", IslandRuntime.awaitingUnlock)
        IslandRuntime.onUnlockResult(true, "unlocked")
        assertEquals(listOf("second"), ran)
    }

    @Test
    fun aPillWithNothingToOpenExpandsInsteadOfAskingForTheUnlock() {
        IslandRuntime.adaptersForTest = listOf(DeviceSource)
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, tapAction = IslandTapAction.OPEN_APP))
        start("system:torch")
        IslandInteractor.tap()
        assertEquals(0, prompts)
        assertEquals("system:torch", snapshot.expandedSourceId)
    }
}
