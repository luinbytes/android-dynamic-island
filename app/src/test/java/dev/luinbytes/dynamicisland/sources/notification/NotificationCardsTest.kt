package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCardsTest {
    private val pkg = "com.example.app"
    private val base = NotificationFacts(key = "k", packageName = pkg, title = "Title", text = "Text")
    private val live = Decision.Activity(IslandSourceKind.LIVE_UPDATE, IslandTemplate.STATUS)
    private val progress = Decision.Activity(IslandSourceKind.PROGRESS, IslandTemplate.PROGRESS)
    private val call = Decision.Activity(IslandSourceKind.CALL, IslandTemplate.CALL)

    private fun card(
        decision: Decision.Activity,
        facts: NotificationFacts,
        parts: NotificationParts = NotificationParts(),
        chronometerBase: Long? = null,
    ) = NotificationCards.activity(decision, facts, parts, "Example", null, chronometerBase)

    @Test
    fun progressIsAFractionClampedToTheBar() {
        assertEquals(IslandProgress.Fraction(0.25f), NotificationCards.progressOf(base.copy(progress = 25, progressMax = 100)))
        assertEquals(IslandProgress.Fraction(1f), NotificationCards.progressOf(base.copy(progress = 500, progressMax = 100)))
        assertEquals(IslandProgress.Fraction(0f), NotificationCards.progressOf(base.copy(progress = -3, progressMax = 100)))
        assertEquals(IslandProgress.Indeterminate, NotificationCards.progressOf(base.copy(indeterminate = true, progressMax = 100)))
        assertNull(NotificationCards.progressOf(base))
    }

    @Test
    fun accessoryPrefersCriticalTextThenClockThenRing() {
        val ring = IslandProgress.Fraction(0.5f)
        assertEquals(
            IslandAccessory.Label("5 min"),
            NotificationCards.accessoryOf(base.copy(shortCriticalText = "5 min"), ring, 1_000L),
        )
        assertEquals(IslandAccessory.Stopwatch(1_000L), NotificationCards.accessoryOf(base, ring, 1_000L))
        assertEquals(
            IslandAccessory.Countdown(1_000L),
            NotificationCards.accessoryOf(base.copy(chronometerCountDown = true), ring, 1_000L),
        )
        assertEquals(IslandAccessory.Ring(ring), NotificationCards.accessoryOf(base, ring, null))
        assertEquals(IslandAccessory.None, NotificationCards.accessoryOf(base.copy(shortCriticalText = " "), null, null))
    }

    @Test
    fun liveCardCarriesTextProgressAndButtons() {
        val facts = base.copy(progress = 1, progressMax = 4, hasContentIntent = true, color = 0xFF2196F3.toInt())
        val parts = NotificationParts(
            buttons = listOf(
                NotificationButton(0, "Pause"),
                NotificationButton(2, "Cancel"),
                NotificationButton(3, "Share"),
                NotificationButton(4, "More"),
            ),
        )
        val content = card(progress, facts, parts)
        assertEquals(IslandTemplate.PROGRESS, content.template)
        assertEquals("Title", content.title)
        assertEquals("Text", content.subtitle)
        assertEquals("Example", content.appLabel)
        assertEquals(IslandProgress.Fraction(0.25f), content.progress)
        assertEquals(IslandAccessory.Ring(IslandProgress.Fraction(0.25f)), content.accessory)
        assertEquals(listOf("action:0", "action:2", "action:3"), content.actions.map { it.id })
        assertEquals(listOf("Pause", "Cancel", "Share"), content.actions.map { it.label })
        assertEquals(IslandIcon.App(pkg), content.icon)
        assertTrue(content.canOpen)
        assertTrue(content.sensitive)
    }

    @Test
    fun liveCardFallsBackToAppLabelAndSubText() {
        val content = card(live, base.copy(title = null, text = " ", subText = "Account"))
        assertEquals("Example", content.title)
        assertEquals("Account", content.subtitle)
        assertFalse(content.canOpen)
    }

    @Test
    fun publicNotificationsAreNotSensitive() {
        assertFalse(card(live, base.copy(visibility = Notification.VISIBILITY_PUBLIC)).sensitive)
        assertTrue(card(live, base.copy(visibility = Notification.VISIBILITY_PRIVATE)).sensitive)
    }

    @Test
    fun theUsersLockScreenChoiceMakesAPublicNotificationSensitive() {
        val public = base.copy(visibility = Notification.VISIBILITY_PUBLIC)
        val channel = public.copy(lockscreenVisibilityOverride = Notification.VISIBILITY_PRIVATE)
        assertTrue(card(live, channel).sensitive)
        assertTrue(NotificationCards.popUp(channel, NotificationParts(), "Example", null).sensitive)
        assertFalse(NotificationCards.popUp(public, NotificationParts(), "Example", null).sensitive)
        // The device-wide "hide sensitive content" choice covers every card.
        assertTrue(
            NotificationCards.activity(live, public, NotificationParts(), "Example", null, null, hidePrivateContent = true)
                .sensitive,
        )
        assertTrue(
            NotificationCards.popUp(public, NotificationParts(), "Example", null, hidePrivateContent = true).sensitive,
        )
    }

    @Test
    fun navigationUsesTheNavigationAccent() {
        val navigation = Decision.Activity(IslandSourceKind.NAVIGATION, IslandTemplate.STATUS)
        assertEquals(IslandPalette.NAVIGATION, card(navigation, base.copy(color = 0xFF00FF00.toInt())).accent)
    }

    @Test
    fun callCardShowsAStopwatchOnceConnected() {
        val ringing = card(call, base)
        assertEquals(IslandTemplate.CALL, ringing.template)
        assertEquals(IslandPalette.CALL, ringing.accent)
        assertEquals(IslandIcon.Glyph(IslandGlyph.PHONE), ringing.icon)
        assertEquals(IslandAccessory.Glyph(IslandGlyph.PHONE), ringing.accessory)
        assertEquals(IslandAccessory.Stopwatch(42L), card(call, base, chronometerBase = 42L).accessory)
    }

    @Test
    fun callCardGuessesButtonsWhenThereIsNoCallStyle() {
        val parts = NotificationParts(
            buttons = listOf(
                NotificationButton(0, "Decline", CallActionRole.END),
                NotificationButton(1, "Answer", CallActionRole.ANSWER),
                NotificationButton(2, "Message"),
            ),
        )
        val actions = card(call, base, parts).actions
        assertEquals(listOf("action:0", "action:1"), actions.map { it.id })
        assertEquals(listOf(IslandActionRole.DESTRUCTIVE, IslandActionRole.POSITIVE), actions.map { it.role })
        assertEquals(listOf(IslandGlyph.PHONE_END, IslandGlyph.PHONE), actions.map { it.glyph })
    }

    @Test
    fun callRoleIsGuessedFromTheLabel() {
        assertEquals(CallActionRole.ANSWER, NotificationCards.guessCallRole("Answer"))
        assertEquals(CallActionRole.ANSWER, NotificationCards.guessCallRole("ACCEPT"))
        assertEquals(CallActionRole.END, NotificationCards.guessCallRole("Decline"))
        assertEquals(CallActionRole.END, NotificationCards.guessCallRole("Hang up"))
        assertEquals(CallActionRole.END, NotificationCards.guessCallRole("End call"))
        assertEquals(CallActionRole.OTHER, NotificationCards.guessCallRole("Speaker"))
        // Placing a call is not answering one.
        assertEquals(CallActionRole.OTHER, NotificationCards.guessCallRole("Call back"))
        assertEquals(CallActionRole.OTHER, NotificationCards.guessCallRole("Video"))
    }

    @Test
    fun popUpPrefersConversationTitleAndNewestMessage() {
        val facts = base.copy(conversationTitle = "Family", latestMessage = "Running late", color = 0)
        val content = NotificationCards.popUp(facts, NotificationParts(), "Chat", null)
        assertEquals(IslandTemplate.MESSAGE, content.template)
        assertEquals("Family", content.title)
        assertEquals("Running late", content.subtitle)
        assertEquals("Chat", content.appLabel)
        assertEquals(IslandPalette.WHITE, content.accent)
        assertTrue(content.sensitive)
        assertTrue(content.actions.isEmpty())
    }

    @Test
    fun unsetColourBecomesWhite() {
        assertEquals(IslandPalette.WHITE, NotificationCards.readableOnBlack(0))
    }

    @Test
    fun brightColoursAreKeptAndMadeOpaque() {
        assertEquals(0xFFFF9F0A.toInt(), NotificationCards.readableOnBlack(0x00FF9F0A))
        assertEquals(0xFF30D158.toInt(), NotificationCards.readableOnBlack(0xFF30D158.toInt()))
    }

    @Test
    fun darkColoursAreLiftedUntilReadable() {
        for (dark in listOf(0xFF000000.toInt(), 0xFF1A237E.toInt(), 0xFF3F0000.toInt(), 0xFF202124.toInt(), 0xFF0000FF.toInt())) {
            val lifted = NotificationCards.readableOnBlack(dark)
            assertEquals(0xFF, lifted ushr 24)
            assertTrue("luminance of ${Integer.toHexString(lifted)}", NotificationCards.luminance(lifted) >= 0.22)
        }
    }

    @Test
    fun liftingKeepsTheHue() {
        val lifted = NotificationCards.readableOnBlack(0xFF00008B.toInt())
        val r = (lifted shr 16) and 0xFF
        val b = lifted and 0xFF
        assertTrue(b > r)
    }
}
