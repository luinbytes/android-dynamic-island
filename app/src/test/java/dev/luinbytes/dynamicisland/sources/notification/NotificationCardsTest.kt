package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandChronometer
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSegmentedProgress
import dev.luinbytes.dynamicisland.core.IslandSegmentedProgress.Point
import dev.luinbytes.dynamicisland.core.IslandSegmentedProgress.Segment
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.core.redactedForLock
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        lockScreen: LockScreenFacts = LockScreenFacts(),
    ) = NotificationCards.activity(decision, facts, parts, "Example", NotificationImages(), chronometerBase, lockScreen)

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
        val hidden = LockScreenFacts(allowPrivateContent = false)
        assertTrue(card(live, public, lockScreen = hidden).sensitive)
        assertTrue(NotificationCards.popUp(public, NotificationParts(), "Example", null, hidden).sensitive)
    }

    @Test
    fun liveCardCarriesTheShadeDetails() {
        val facts = base.copy(
            subText = "Account",
            bigText = "Text, and then a good deal more of it",
            showChronometer = true,
            chronometerCountDown = true,
            whenMillis = 5_000L,
            shortCriticalText = "5 min",
        )
        val content = card(live, facts, chronometerBase = 900L)
        val details = content.details!!
        assertEquals("Text", content.subtitle)
        assertEquals("Text, and then a good deal more of it", details.longText)
        assertEquals("Account", details.headerText)
        assertEquals(IslandIcon.App(pkg), details.appIcon)
        // The pill shows what the app calls critical; the card still has the clock.
        assertEquals(IslandAccessory.Label("5 min"), content.accessory)
        assertEquals(IslandChronometer(900L, countsDown = true), details.chronometer)
        assertNull(details.largeIcon)
        assertNull(details.segmentedProgress)
    }

    @Test
    fun plainCardHasNoClockLongTextOrBar() {
        val details = card(live, base).details!!
        assertNull(details.headerText)
        assertNull(details.longText)
        assertNull(details.chronometer)
        assertNull(details.segmentedProgress)
    }

    @Test
    fun subTextIsNotSaidTwice() {
        val details = card(live, base.copy(text = null, subText = "Account")).details!!
        assertNull(details.headerText)
    }

    @Test
    fun bigTextStandsInForMissingText() {
        val content = card(live, base.copy(text = null, bigText = "All of it", subText = "Account"))
        assertEquals("All of it", content.subtitle)
        assertEquals("All of it", content.details!!.longText)
        assertEquals("Account", content.details!!.headerText)
    }

    @Test
    fun aLockedDeviceGetsNoDetailsForASensitiveCard() {
        val style = base.copy(bigText = "More", subText = "Account", progressStyle = ProgressStyleFacts(), progressMax = 100)
        val locked = LockScreenFacts(locked = true)
        assertNull(card(progress, style, lockScreen = locked).details)
        assertNull(NotificationCards.popUp(style, NotificationParts(), "Example", null, locked).details)
        // Unlocked, the same card has them, and the renderer redacts by the sensitive flag as before.
        assertNotNull(card(progress, style).details)
        assertTrue(card(progress, style).sensitive)
    }

    @Test
    fun aLockedDeviceKeepsDetailsOnlyWhenAppAndUserBothAllowThem() {
        val public = base.copy(visibility = Notification.VISIBILITY_PUBLIC, bigText = "More")
        assertEquals("More", card(live, public, lockScreen = LockScreenFacts(locked = true)).details?.longText)
        assertNull(card(live, public, lockScreen = LockScreenFacts(locked = true, allowPrivateContent = false)).details)
        val channel = public.copy(lockscreenVisibilityOverride = Notification.VISIBILITY_PRIVATE)
        assertNull(card(live, channel, lockScreen = LockScreenFacts(locked = true)).details)
    }

    @Test
    fun popUpCarriesHeaderAndLongText() {
        val facts = base.copy(bigText = "Text and more", subText = "Work")
        val details = NotificationCards.popUp(facts, NotificationParts(), "Mail", null).details!!
        assertEquals("Text and more", details.longText)
        assertEquals("Work", details.headerText)
        assertEquals(IslandIcon.App(pkg), details.appIcon)
    }

    // region Segmented progress

    private val accent = 0xFF2196F3.toInt()
    private val red = 0xFFFF453A.toInt()
    private val green = 0xFF30D158.toInt()

    private fun styled(
        segments: List<ProgressSegmentFacts> = emptyList(),
        points: List<ProgressPointFacts> = emptyList(),
        progress: Int = 0,
        max: Int = segments.sumOf { it.length }.takeIf { it > 0 } ?: 100,
        indeterminate: Boolean = false,
        styledByProgress: Boolean = true,
    ) = base.copy(
        template = NotificationFacts.TEMPLATE_PROGRESS,
        progress = progress,
        progressMax = max,
        indeterminate = indeterminate,
        progressStyle = ProgressStyleFacts(segments, points, styledByProgress),
    )

    private fun bar(facts: NotificationFacts): IslandSegmentedProgress = NotificationCards.segmentedProgressOf(facts, accent)!!

    @Test
    fun onlyProgressStyleGetsASegmentedBar() {
        assertNull(NotificationCards.segmentedProgressOf(base.copy(progress = 3, progressMax = 10), accent))
        // The plain bar is still there for it.
        assertEquals(IslandProgress.Fraction(0.3f), card(progress, base.copy(progress = 3, progressMax = 10)).progress)
    }

    @Test
    fun segmentsKeepTheirOrderLengthsAndColours() {
        val facts = styled(
            segments = listOf(ProgressSegmentFacts(30, red), ProgressSegmentFacts(50), ProgressSegmentFacts(20, green)),
            points = listOf(ProgressPointFacts(30, green), ProgressPointFacts(80)),
            progress = 45,
            styledByProgress = false,
        )
        val bar = bar(facts)
        assertEquals(listOf(Segment(30, red), Segment(50, accent), Segment(20, green)), bar.segments)
        assertEquals(listOf(Point(30, green), Point(80, accent)), bar.points)
        assertEquals(45, bar.progress)
        assertEquals(100, bar.max)
        assertEquals(0.45f, bar.fraction, 1e-6f)
        assertFalse(bar.indeterminate)
        assertFalse(bar.styledByProgress)
    }

    @Test
    fun theCardCarriesTheBarBesideThePlainFraction() {
        val facts = styled(segments = listOf(ProgressSegmentFacts(1), ProgressSegmentFacts(3)), progress = 1)
        val content = card(progress, facts.copy(color = accent))
        assertEquals(IslandProgress.Fraction(0.25f), content.progress)
        assertEquals(IslandAccessory.Ring(IslandProgress.Fraction(0.25f)), content.accessory)
        assertEquals(bar(facts), content.details!!.segmentedProgress)
    }

    @Test
    fun aBarWithoutSegmentsIsOneSegmentOfAHundred() {
        val bar = bar(styled(progress = 40))
        assertEquals(listOf(Segment(100, accent)), bar.segments)
        assertEquals(100, bar.max)
        assertEquals(40, bar.progress)
        assertTrue(bar.styledByProgress)
    }

    @Test
    fun progressIsHeldInsideTheBar() {
        val segments = listOf(ProgressSegmentFacts(10), ProgressSegmentFacts(10))
        assertEquals(20, bar(styled(segments, progress = 999)).progress)
        assertEquals(0, bar(styled(segments, progress = -5)).progress)
        assertEquals(1f, bar(styled(segments, progress = 999)).fraction, 0f)
    }

    @Test
    fun segmentsWithoutLengthAreDropped() {
        val facts = styled(
            segments = listOf(ProgressSegmentFacts(0, red), ProgressSegmentFacts(-4, red), ProgressSegmentFacts(7, green)),
            max = 7,
        )
        assertEquals(listOf(Segment(7, green)), bar(facts).segments)
    }

    @Test
    fun moreThanTenSegmentsBecomeOne() {
        val sameColour = List(11) { ProgressSegmentFacts(10, red) }
        assertEquals(listOf(Segment(110, red)), bar(styled(sameColour)).segments)
        val mixed = sameColour.dropLast(1) + ProgressSegmentFacts(10, green)
        assertEquals(listOf(Segment(110, accent)), bar(styled(mixed)).segments)
        assertEquals(10, bar(styled(List(10) { ProgressSegmentFacts(10, red) })).segments.size)
    }

    @Test
    fun segmentsThatDoNotAddUpToTheBarBecomeOne() {
        val facts = styled(listOf(ProgressSegmentFacts(10, red), ProgressSegmentFacts(10, green)), max = 500, progress = 250)
        val bar = bar(facts)
        assertEquals(listOf(Segment(500, accent)), bar.segments)
        assertEquals(250, bar.progress)
    }

    @Test
    fun pointsAtTheEndsOrOutsideAreDroppedAndOnlyFourCount() {
        val positions = listOf(0, 100, 150, -1, 10, 20, 30, 40, 50)
        val bar = bar(styled(points = positions.map { ProgressPointFacts(it) }))
        assertEquals(listOf(10, 20, 30, 40), bar.points.map { it.position })
    }

    @Test
    fun indeterminateBarIsOneSegmentInTheFirstColour() {
        val facts = styled(
            segments = listOf(ProgressSegmentFacts(30, red), ProgressSegmentFacts(70, green)),
            points = listOf(ProgressPointFacts(30)),
            progress = 45,
            indeterminate = true,
        )
        val bar = bar(facts)
        assertTrue(bar.indeterminate)
        assertEquals(listOf(Segment(100, red)), bar.segments)
        assertTrue(bar.points.isEmpty())
        assertEquals(listOf(Segment(100, accent)), bar(styled(indeterminate = true)).segments)
        assertEquals(IslandProgress.Indeterminate, card(progress, facts).progress)
    }

    @Test
    fun barColoursAreLiftedAndTransparentOnesTakeTheAccent() {
        val facts = styled(
            segments = listOf(ProgressSegmentFacts(1, 0xFF1A237E.toInt()), ProgressSegmentFacts(1, 0x00FF0000)),
            points = listOf(ProgressPointFacts(1, 0xFF000000.toInt())),
        )
        val bar = bar(facts)
        for (color in bar.segments.map { it.color } + bar.points.map { it.color }) {
            assertEquals(0xFF, color ushr 24)
            assertTrue(NotificationCards.luminance(color) >= 0.22)
        }
        assertEquals(accent, bar.segments[1].color)
    }

    @Test
    fun everyBarHoldsTheModelsPromises() {
        val random = java.util.Random(7)
        repeat(2_000) {
            val segments = List(random.nextInt(14)) { ProgressSegmentFacts(random.nextInt(60) - 10, random.nextInt()) }
            val honestMax = segments.filter { it.length > 0 }.sumOf { it.length }.takeIf { it > 0 } ?: 100
            val facts = styled(
                segments = segments,
                points = List(random.nextInt(7)) { ProgressPointFacts(random.nextInt(140) - 20, random.nextInt()) },
                progress = random.nextInt(400) - 100,
                max = if (random.nextInt(5) == 0) random.nextInt(300) - 50 else honestMax,
                indeterminate = random.nextInt(8) == 0,
            )
            val bar = bar(facts)
            assertTrue(bar.segments.isNotEmpty())
            assertTrue(bar.segments.all { it.length > 0 })
            assertTrue(bar.max > 0)
            assertEquals(bar.max, bar.segments.sumOf { it.length })
            assertTrue(bar.segments.size <= 10)
            assertTrue(bar.progress in 0..bar.max)
            assertTrue(bar.points.size <= 4)
            assertTrue(bar.points.all { it.position > 0 && it.position < bar.max })
            assertTrue((bar.segments.map { it.color } + bar.points.map { it.color }).all { it ushr 24 == 0xFF })
            if (bar.indeterminate) assertTrue(bar.segments.size == 1 && bar.points.isEmpty())
        }
    }

    // endregion

    @Test
    fun navigationUsesTheNavigationAccent() {
        val navigation = Decision.Activity(IslandSourceKind.NAVIGATION, IslandTemplate.STATUS)
        assertEquals(IslandPalette.NAVIGATION, card(navigation, base.copy(color = 0xFF00FF00.toInt())).accent)
    }

    @Test
    fun directionsLeadWithTheInstructionAndKeepTheDistanceForThePill() {
        val navigation = Decision.Activity(IslandSourceKind.NAVIGATION, IslandTemplate.STATUS)
        val maps = base.copy(
            title = "200 m",
            text = "Turn left onto Main St",
            subText = "12 min · 10:42",
            bigText = "Turn left onto Main St",
            visibility = Notification.VISIBILITY_PUBLIC,
        )
        val card = card(navigation, maps)
        assertEquals("Turn left onto Main St", card.title)
        assertEquals("12 min · 10:42", card.subtitle)
        assertEquals(IslandAccessory.Label("200 m"), card.accessory)
        // The time of arrival is said once, and nothing is drawn over it.
        assertNull(card.details!!.headerText)
        assertNull(card.details!!.longText)
        // What the app calls critical is the distance when it has one.
        assertEquals(IslandAccessory.Label("150 m"), card(navigation, maps.copy(shortCriticalText = "150 m")).accessory)
        // With no distance to read the pill falls back to the usual rules.
        val rerouting = card(navigation, base.copy(title = "Rerouting", text = null))
        assertEquals("Rerouting", rerouting.title)
        assertEquals(IslandAccessory.None, rerouting.accessory)
    }

    @Test
    fun directionsStayPrivateOnALockedPhone() {
        val navigation = Decision.Activity(IslandSourceKind.NAVIGATION, IslandTemplate.STATUS)
        val maps = base.copy(title = "200 m", text = "Turn left onto Main St", subText = "12 min")
        val locked = card(navigation, maps, lockScreen = LockScreenFacts(locked = true))
        assertTrue(locked.sensitive)
        assertNull(locked.details)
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
    fun aPrivateCallOnALockedPhoneKeepsItsButtonsAndHidesTheCaller() {
        val parts = NotificationParts(
            buttons = listOf(
                NotificationButton(0, "Decline", CallActionRole.END),
                NotificationButton(1, "Answer", CallActionRole.ANSWER),
            ),
        )
        val caller = base.copy(title = "Ana", text = "Mobile")
        val hidden = LockScreenFacts(locked = true, allowPrivateContent = false)

        val private = card(call, caller, parts, lockScreen = hidden)
        assertTrue(private.sensitive)
        val drawn = private.forDisplay(locked = true)
        assertEquals("Example", drawn.title)
        assertNull(drawn.subtitle)
        assertEquals(listOf("action:0", "action:1"), drawn.actions.map { it.id })
        // Unlocked, the same card says who is calling.
        assertEquals("Ana", private.forDisplay(locked = false).title)

        // A call the app marked public still names the caller on a locked phone.
        val public = card(call, caller.copy(visibility = Notification.VISIBILITY_PUBLIC), parts, lockScreen = LockScreenFacts(locked = true))
        assertFalse(public.sensitive)
        assertEquals("Ana", public.forDisplay(locked = true).title)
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
    fun aPopUpPulledOpenGainsItsButtons() {
        val parts = NotificationParts(buttons = List(5) { NotificationButton(it, "Button $it") })
        val glance = NotificationCards.popUp(base.copy(color = 0), parts, "Chat", null)
        val detail = NotificationCards.popUpDetail(glance, parts)!!
        assertEquals(listOf("action:0", "action:1", "action:2"), detail.actions.map { it.id })
        assertEquals("nothing else changes", glance, detail.copy(actions = emptyList()))
    }

    @Test
    fun aPopUpWithTextButNoButtonsStillOpensToShowMoreOfIt() {
        val glance = NotificationCards.popUp(base, NotificationParts(), "Chat", null)
        assertEquals(glance, NotificationCards.popUpDetail(glance, NotificationParts()))
    }

    @Test
    fun aPopUpWithNothingToAddHasNoDetail() {
        val bare = NotificationCards.popUp(base.copy(text = null), NotificationParts(), "Chat", null)
        assertNull(bare.subtitle)
        assertNull(NotificationCards.popUpDetail(bare, NotificationParts()))
    }

    @Test
    fun aPrivatePopUpHasNoDetailWhileLocked() {
        val parts = NotificationParts(buttons = listOf(NotificationButton(0, "Reply")))
        val locked = LockScreenFacts(locked = true)
        val glance = NotificationCards.popUp(base.copy(conversationTitle = "Family", latestMessage = "Hi"), parts, "Chat", null, locked)
        assertTrue(glance.sensitive)
        assertNull(NotificationCards.popUpDetail(glance, parts, locked))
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

    // region The app's own buttons

    private fun buttons(vararg semantic: Int) =
        NotificationParts(buttons = semantic.mapIndexed { index, value -> NotificationButton(index, "Label $index", semantic = value) })

    @Test
    fun aButtonGetsTheDrawingForWhatTheAppSaysItDoes() {
        val expected = mapOf(
            NotificationButton.SEMANTIC_REPLY to IslandGlyph.REPLY,
            NotificationButton.SEMANTIC_MARK_AS_READ to IslandGlyph.CHECK,
            NotificationButton.SEMANTIC_DELETE to IslandGlyph.TRASH,
            NotificationButton.SEMANTIC_ARCHIVE to IslandGlyph.ARCHIVE,
            NotificationButton.SEMANTIC_MUTE to IslandGlyph.BELL_OFF,
            NotificationButton.SEMANTIC_UNMUTE to IslandGlyph.BELL,
            NotificationButton.SEMANTIC_CALL to IslandGlyph.PHONE,
            13 to IslandGlyph.PLAY,
            14 to IslandGlyph.PAUSE,
            15 to IslandGlyph.CLOSE,
        )
        for ((semantic, glyph) in expected) {
            val action = NotificationCards.actionOf(NotificationButton(0, "Label", semantic = semantic), NotificationParts(), pkg)
            assertEquals("semantic $semantic", glyph, action.glyph)
        }
    }

    @Test
    fun anUnknownSemanticNumberGetsNoDrawingAndBreaksNothing() {
        // None, mark as unread, thumbs up and down, numbers that do not exist yet, and nonsense.
        for (semantic in listOf(0, 3, 8, 9, 11, 12, 16, 99, -1, Int.MAX_VALUE, Int.MIN_VALUE)) {
            val action = NotificationCards.actionOf(NotificationButton(4, "Label", semantic = semantic), NotificationParts(), pkg)
            assertNull("semantic $semantic", action.glyph)
            assertEquals("action:4", action.id)
            assertTrue(action.enabled)
        }
    }

    @Test
    fun aButtonSaysExactlyWhatTheAppWroteAndIsNeverEmphasisedOnAGuess() {
        // Labels that an English reader would take for the main, the affirmative and the dangerous button.
        val labels = listOf("Reply", "Answer", "Delete", "Decline", "OK", "  Löschen ", "はい")
        val parts = NotificationParts(buttons = labels.mapIndexed { index, label -> NotificationButton(index, label) })
        val actions = parts.buttons.map { NotificationCards.actionOf(it, parts, pkg) }
        assertEquals(labels, actions.map { it.label })
        assertTrue(actions.all { it.role == IslandActionRole.NORMAL })
        assertTrue("no label is turned into a drawing", actions.all { it.glyph == null })
        assertTrue(actions.none { it.needsUnlock })
    }

    @Test
    fun aLiveCardAndAnOpenedPopUpShowTheSameThreeButtonsInTheAppsOrder() {
        val parts = buttons(NotificationButton.SEMANTIC_MARK_AS_READ, 0, NotificationButton.SEMANTIC_ARCHIVE, NotificationButton.SEMANTIC_DELETE)
        val card = card(live, base, parts)
        assertEquals(listOf("action:0", "action:1", "action:2"), card.actions.map { it.id })
        assertEquals(listOf(IslandGlyph.CHECK, null, IslandGlyph.ARCHIVE), card.actions.map { it.glyph })
        assertEquals(listOf("Label 0", "Label 1", "Label 2"), card.actions.map { it.label })
        val glance = NotificationCards.popUp(base, parts, "Chat", null)
        assertTrue("a pop up has no buttons until it is pulled open", glance.actions.isEmpty())
        assertEquals(card.actions, NotificationCards.popUpDetail(glance, parts)!!.actions)
    }

    @Test
    fun aButtonWithoutAPictureCarriesNone() {
        val action = NotificationCards.actionOf(NotificationButton(0, "Label"), NotificationParts(), pkg)
        assertNull(action.icon)
        // A picture that was promised but is not there, or has no package to load it from, is left out.
        assertNull(NotificationCards.actionOf(NotificationButton(0, "Label", hasIcon = true), NotificationParts(), pkg).icon)
        assertNull(NotificationCards.actionOf(NotificationButton(0, "Label", hasIcon = true), NotificationParts(), null).icon)
    }

    @Test
    fun aLockedPhoneShowsNoButtonsOfAPrivateNotification() {
        val parts = buttons(NotificationButton.SEMANTIC_MARK_AS_READ, NotificationButton.SEMANTIC_DELETE)
        val locked = LockScreenFacts(locked = true)
        // The card keeps its buttons in the model and loses them where it is drawn.
        val card = card(live, base, parts, lockScreen = locked)
        assertTrue(card.sensitive)
        assertTrue(card.redactedForLock().actions.isEmpty())
        assertTrue(card.forDisplay(locked = true).actions.isEmpty())
        assertEquals(2, card.forDisplay(locked = false).actions.size)
        // A pop up cannot even be pulled open.
        val glance = NotificationCards.popUp(base, parts, "Chat", null, locked)
        assertNull(NotificationCards.popUpDetail(glance, parts, locked))
    }

    // endregion

    // region Alarms and clock timers going off

    private val goingOff = Decision.Activity(
        IslandSourceKind.TIMER,
        IslandTemplate.STATUS,
        popUp = true,
        sticky = true,
        priority = dev.luinbytes.dynamicisland.core.IslandPriority.TIMER_FINISHED,
    )

    private fun clockButtons(vararg buttons: Pair<String, Int>) = NotificationParts(
        buttons = buttons.mapIndexed { index, (label, semantic) -> NotificationButton(index, label, semantic = semantic) },
    )

    @Test
    fun anAlarmCardSaysWhatIsRingingInTheClockAppsWords() {
        val card = card(goingOff, base.copy(title = "Wake up", text = "07:00", color = 0xFF2196F3.toInt()))
        assertEquals(IslandTemplate.STATUS, card.template)
        assertEquals("Wake up", card.title)
        assertEquals("07:00", card.subtitle)
        assertEquals("Example", card.appLabel)
        // The timer colour, whatever colour the clock app picked for its notification.
        assertEquals(IslandPalette.TIMER, card.accent)
        assertEquals(IslandAccessory.Glyph(IslandGlyph.BELL), card.accessory)
        assertNull(card.details?.chronometer)
    }

    @Test
    fun aTimerThatRanOutCountsTheTimeSinceItDid() {
        // The clock app counts down to a moment that has passed. Counting up from it still moves.
        val facts = base.copy(showChronometer = true, chronometerCountDown = true, whenMillis = 5L)
        val card = card(goingOff, facts, chronometerBase = 9_000L)
        assertEquals(IslandAccessory.Stopwatch(9_000L), card.accessory)
        assertEquals(IslandChronometer(9_000L, countsDown = false), card.details?.chronometer)
        // The same notification while it was only running keeps its countdown.
        val running = card(Decision.Activity(IslandSourceKind.TIMER, IslandTemplate.STATUS), facts, chronometerBase = 9_000L)
        assertEquals(IslandAccessory.Countdown(9_000L), running.accessory)
        assertEquals(IslandChronometer(9_000L, countsDown = true), running.details?.chronometer)
    }

    @Test
    fun anAlarmKeepsItsButtonsInTheAppsOrderWithTheAppsWords() {
        val parts = clockButtons(
            "Schlummern" to NotificationButton.SEMANTIC_NONE,
            "Beenden" to NotificationButton.SEMANTIC_NONE,
            "+1 Min." to NotificationButton.SEMANTIC_NONE,
            "Fourth" to NotificationButton.SEMANTIC_NONE,
        )
        val card = card(goingOff, base, parts)
        assertEquals(listOf("Schlummern", "Beenden", "+1 Min."), card.actions.map { it.label })
        assertEquals(listOf("action:0", "action:1", "action:2"), card.actions.map { it.id })
        // Nothing the app said, nothing guessed: every button looks the same.
        assertTrue(card.actions.all { it.role == IslandActionRole.NORMAL && it.glyph == null })
    }

    @Test
    fun onlyTheButtonTheAppSaysStopsTheAlarmIsFilled() {
        val said = card(goingOff, base, clockButtons("Snooze" to NotificationButton.SEMANTIC_NONE, "Stop" to NotificationButton.SEMANTIC_STOP))
        assertEquals(listOf(IslandActionRole.NORMAL, IslandActionRole.PRIMARY), said.actions.map { it.role })
        // A label alone is never trusted with that, in English or otherwise.
        val unsaid = card(goingOff, base, clockButtons("Snooze" to NotificationButton.SEMANTIC_NONE, "Stop" to NotificationButton.SEMANTIC_NONE))
        assertEquals(listOf(IslandActionRole.NORMAL, IslandActionRole.NORMAL), unsaid.actions.map { it.role })
        val dismiss = card(goingOff, base, clockButtons("Dismiss" to NotificationButton.SEMANTIC_NONE))
        assertEquals(IslandActionRole.NORMAL, dismiss.actions.single().role)
    }

    @Test
    fun aSnoozeLabelOnlyGetsASmallDrawing() {
        val card = card(goingOff, base, clockButtons("Snooze 10 min" to NotificationButton.SEMANTIC_NONE, "Stop" to NotificationButton.SEMANTIC_NONE))
        assertEquals(IslandGlyph.SNOOZE, card.actions[0].glyph)
        assertEquals(IslandActionRole.NORMAL, card.actions[0].role)
        assertEquals("Snooze 10 min", card.actions[0].label)
        assertNull(card.actions[1].glyph)
        // Only for something that is going off: any other notification's "Snooze" stays plain.
        val other = card(live, base, clockButtons("Snooze" to NotificationButton.SEMANTIC_NONE))
        assertNull(other.actions.single().glyph)
    }

    @Test
    fun aStopButtonIsOnlyFilledOnSomethingThatIsGoingOff() {
        val other = card(live, base, clockButtons("Stop" to NotificationButton.SEMANTIC_STOP))
        assertEquals(IslandActionRole.NORMAL, other.actions.single().role)
    }

    @Test
    fun aPrivateAlarmIsRedactedOnTheLockScreen() {
        val parts = clockButtons("Snooze" to NotificationButton.SEMANTIC_NONE, "Stop" to NotificationButton.SEMANTIC_STOP)
        val locked = LockScreenFacts(locked = true)
        val card = card(goingOff, base.copy(title = "Take the pills", text = "08:00"), parts, lockScreen = locked)
        assertTrue(card.sensitive)
        assertNull(card.details)
        val shown = card.forDisplay(locked = true)
        assertTrue(shown.actions.isEmpty())
        assertFalse(shown.title.contains("pills"))
        // A clock that marks its alarm public keeps the card and its buttons.
        val public = card(goingOff, base.copy(visibility = Notification.VISIBILITY_PUBLIC), parts, lockScreen = locked)
        assertFalse(public.sensitive)
        assertEquals(2, public.forDisplay(locked = true).actions.size)
    }

    // endregion

    // region Activities that stopped updating

    @Test
    fun aCardBuiltWithoutItsClockFallsBackToTheNextThingToShow() {
        // What the adapter does once a countdown has passed zero: it hands in no clock.
        val facts = base.copy(showChronometer = true, chronometerCountDown = true, whenMillis = 5L, progress = 40, progressMax = 100)
        val running = card(progress, facts, chronometerBase = 9_000L)
        assertEquals(IslandAccessory.Countdown(9_000L), running.accessory)
        val passed = card(progress, facts, chronometerBase = null)
        assertEquals(IslandAccessory.Ring(IslandProgress.Fraction(0.4f)), passed.accessory)
        assertNull(passed.details?.chronometer)
        // With nothing else to show, the far side of the pill is simply empty. No frozen 0:00.
        val bare = card(live, base.copy(showChronometer = true, chronometerCountDown = true, whenMillis = 5L), chronometerBase = null)
        assertEquals(IslandAccessory.None, bare.accessory)
    }

    // endregion

    // region The phone's screen recorder

    private val recorder = Decision.Activity(IslandSourceKind.SYSTEM, IslandTemplate.STATUS, recorder = true)
    private val recording = NotificationFacts(
        key = "k",
        packageName = NotificationAdmission.SYSTEM_UI,
        channelId = NotificationAdmission.RECORDER_CHANNEL,
        isOngoing = true,
        title = "Recording screen",
        text = "Tap to stop",
        hasContentIntent = true,
    )

    @Test
    fun theRecorderIsARedDotTheTimeAndItsOwnStopButton() {
        val parts = NotificationParts(buttons = listOf(NotificationButton(0, "Stop")))
        val content = card(recorder, recording, parts, chronometerBase = 42L)
        assertEquals(IslandTemplate.STATUS, content.template)
        assertEquals(IslandIcon.Glyph(IslandGlyph.RECORD), content.icon)
        assertEquals(IslandPalette.DANGER, content.accent)
        assertEquals(NotificationCards.RECORDING_TITLE, content.title)
        assertEquals(IslandAccessory.Stopwatch(42L), content.accessory)
        // The recorder's own button with its own word, and nothing else.
        assertEquals(listOf("action:0" to "Stop"), content.actions.map { it.id to it.label })
        assertEquals(IslandActionRole.NORMAL, content.actions.single().role)
    }

    @Test
    fun theRecorderCardShowsNoneOfTheNotificationsWords() {
        val content = card(recorder, recording, chronometerBase = 42L)
        assertNull(content.subtitle)
        assertNull(content.appLabel)
        assertNull(content.details)
        // Nothing of another app is in it, so there is nothing to hold back on the lock screen.
        assertFalse(content.sensitive)
        assertEquals(content, content.forDisplay(locked = true))
        // Tapping the notification may stop the recording. The card's only control is the button.
        assertFalse(content.canOpen)
    }

    @Test
    fun aRecorderWithoutAButtonGetsNoButton() {
        assertTrue(card(recorder, recording, chronometerBase = 42L).actions.isEmpty())
    }

    @Test
    fun aRecorderWithSeveralButtonsGetsNoneBecauseNoneCanBeToldApart() {
        val parts = NotificationParts(buttons = listOf(NotificationButton(0, "Pause"), NotificationButton(1, "Stop")))
        assertTrue(card(recorder, recording, parts, chronometerBase = 42L).actions.isEmpty())
    }

    @Test
    fun aRecorderWithoutAClockShowsTheDot() {
        assertEquals(IslandAccessory.Glyph(IslandGlyph.RECORD), card(recorder, recording).accessory)
    }

    // endregion
}
