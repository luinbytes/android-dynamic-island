package dev.luinbytes.dynamicisland.sources.notification

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Process
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.geometry.IslandCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A message that holds a one time code, driven with real notifications through the real
 * extractor and card builder: what its pop up shows, at a glance and pulled open, and what a
 * locked phone keeps of it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationCodePopUpTest {
    private val pkg = "com.example.sms"
    private val app get() = RuntimeEnvironment.getApplication()
    private val unlocked = LockScreenFacts()
    private val locked = LockScreenFacts(locked = true)

    private fun button(label: String) = Notification.Action.Builder(
        null, label, PendingIntent.getBroadcast(app, label.hashCode(), Intent(label).setPackage(pkg), PendingIntent.FLAG_IMMUTABLE),
    ).build()

    private fun notification(
        title: String = "22000",
        text: String = "G-482913 is your Google verification code.",
        actions: List<Notification.Action> = emptyList(),
        category: String? = Notification.CATEGORY_MESSAGE,
        ongoing: Boolean = false,
        findCode: Boolean = true,
    ): ExtractedNotification {
        val notification = Notification.Builder(app, "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(category)
            .setOngoing(ongoing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .apply { actions.forEach { addAction(it) } }
            .build()
        val sbn = StatusBarNotification(pkg, pkg, 1, null, 10_001, 0, 0, notification, Process.myUserHandle(), 1_000L)
        return NotificationExtractor.extract(sbn, RankingFacts(importance = 4), findCode)!!
    }

    private fun glance(extracted: ExtractedNotification): IslandContent =
        NotificationCards.popUp(extracted.facts, extracted.parts, "Messages", null, unlocked)

    private fun detail(extracted: ExtractedNotification, lock: LockScreenFacts = unlocked): IslandContent? =
        NotificationCards.popUpDetail(glance(extracted), extracted.parts, lock)

    @Test
    fun aCodeIsShownBesideTheCameraWithCopyAtAGlance() {
        val shown = glance(notification())
        assertEquals(IslandAccessory.Label("482 913", keep = true), shown.accessory)
        val copy = shown.actions.single()
        assertEquals(NotificationCards.ACTION_COPY_CODE, copy.id)
        assertEquals("Copy", copy.label)
        assertEquals(IslandGlyph.COPY, copy.glyph)
        assertEquals(IslandActionRole.PRIMARY, copy.role)
        assertEquals("the message itself is untouched", "G-482913 is your Google verification code.", shown.subtitle)
    }

    @Test
    fun pulledOpenCopyComesBeforeTheAppsOwnButtons() {
        val opened = detail(notification(actions = listOf(button("Mark as read"), button("Delete"), button("Block"))))!!
        assertEquals(listOf("Copy", "Mark as read", "Delete"), opened.actions.map { it.label })
        assertEquals(IslandAccessory.Label("482 913", keep = true), opened.accessory)
    }

    @Test
    fun aCodePopUpIsPrivateEvenWhereItsAppSaysItIsPublic() {
        val extracted = notification()
        assertTrue(glance(extracted).sensitive)
        assertTrue(NotificationCards.isSensitive(extracted.facts, extracted.parts, unlocked))
        assertFalse("the same message without a code", glance(notification(findCode = false)).sensitive)
    }

    @Test
    fun aLockedPhoneShowsNeitherTheCodeNorCopy() {
        val extracted = notification(actions = listOf(button("Mark as read")))
        val drawn = glance(extracted).forDisplay(locked = true)
        assertEquals(IslandAccessory.None, drawn.accessory)
        assertTrue(drawn.actions.isEmpty())
        assertFalse(drawn.toString(), drawn.toString().contains("482"))
        assertNull("it does not open on a locked phone", detail(extracted, locked))
        assertTrue("Copy would need the unlock", glance(extracted).actions.single().needsUnlock)
    }

    @Test
    fun withTheSwitchOffAPopUpIsWhatItWasBefore() {
        val extracted = notification(actions = listOf(button("Mark as read")), findCode = false)
        assertNull(extracted.parts.otpCode)
        val shown = glance(extracted)
        assertEquals(IslandAccessory.None, shown.accessory)
        assertTrue(shown.actions.isEmpty())
        assertEquals(listOf("Mark as read"), detail(extracted)!!.actions.map { it.label })
    }

    @Test
    fun theSendersShortNumberInTheTitleIsNotTakenForTheCode() {
        val shown = glance(notification(text = "Your code to sign in to Example is 482913"))
        assertEquals(IslandAccessory.Label("482 913", keep = true), shown.accessory)
    }

    @Test
    fun aTitleThatNamesTheCodeStillFindsItInTheMessage() {
        val shown = glance(notification(title = "Your verification code", text = "482913"))
        assertEquals(IslandAccessory.Label("482 913", keep = true), shown.accessory)
    }

    @Test
    fun aCodePastWhereTheCardCutsItsTextIsFoundWhole() {
        val long = "Hello there, ".repeat(17) + "!Your code is 482913"
        assertEquals(IslandAccessory.Label("482 913", keep = true), glance(notification(text = long)).accessory)
    }

    @Test
    fun aMessageWithoutACodeGetsNoCopy() {
        val shown = glance(notification(text = "Running ten minutes late"))
        assertEquals(IslandAccessory.None, shown.accessory)
        assertTrue(shown.actions.isEmpty())
    }

    @Test
    fun noCodeIsReadFromWhatReportsAStateRatherThanTellsSomething() {
        assertNull("ongoing", notification(ongoing = true).parts.otpCode)
        for (category in listOf(
            Notification.CATEGORY_CALL, Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_ALARM,
            Notification.CATEGORY_PROGRESS, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_STATUS, Notification.CATEGORY_STOPWATCH,
            Notification.CATEGORY_WORKOUT, Notification.CATEGORY_PROMO,
        )) {
            assertNull(category, notification(category = category).parts.otpCode)
        }
        assertEquals("482913", notification(category = null).parts.otpCode?.value)
        assertEquals("482913", notification(category = Notification.CATEGORY_EMAIL).parts.otpCode?.value)
    }

    @Test
    fun theCodeStaysBesideTheCameraWhereTheTextSaysItToo() {
        val shown = glance(notification(text = "Use 4829 as your one-time passcode"))
        assertEquals(IslandAccessory.Label("4829", keep = true), IslandCards.plan(shown, IslandPresentation.ALERT, 300f).value)
        val plain = shown.copy(accessory = IslandAccessory.Label("4829"))
        assertEquals("an ordinary value the text says is left out", IslandAccessory.None, IslandCards.plan(plain, IslandPresentation.ALERT, 300f).value)
    }

    @Test
    fun onceCopiedTheButtonSaysSoAndNothingElseChanges() {
        val shown = glance(notification())
        val copied = NotificationCards.copied(shown)
        val button = copied.actions.single()
        assertEquals(NotificationCards.ACTION_COPY_CODE, button.id)
        assertEquals("Copied", button.label)
        assertEquals(IslandGlyph.CHECK, button.glyph)
        assertEquals(shown.copy(actions = emptyList()), copied.copy(actions = emptyList()))
    }
}
