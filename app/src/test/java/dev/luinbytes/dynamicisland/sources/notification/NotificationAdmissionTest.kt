package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAdmissionTest {
    private val own = "dev.luinbytes.dynamicisland"
    private val settings = IslandSettings()

    private fun facts(
        packageName: String = "com.example.app",
        importance: Int = 3,
        transform: NotificationFacts.() -> NotificationFacts = { this },
    ) = NotificationFacts(
        key = "0|$packageName|1|null|10001",
        packageName = packageName,
        title = "Title",
        text = "Text",
        importance = importance,
    ).transform()

    private fun ongoing(transform: NotificationFacts.() -> NotificationFacts = { this }) = facts {
        copy(isOngoing = true, isClearable = false, flags = Notification.FLAG_ONGOING_EVENT).transform()
    }

    private fun decide(
        facts: NotificationFacts,
        settings: IslandSettings = this.settings,
        isNewPost: Boolean = true,
        lockScreen: LockScreenFacts = LockScreenFacts(),
    ) = NotificationAdmission.decide(facts, settings, isNewPost, own, lockScreen)

    private fun assertIgnored(decision: Decision) =
        assertTrue("expected Ignore but was $decision", decision is Decision.Ignore)

    private fun assertActivity(kind: IslandSourceKind, template: IslandTemplate, decision: Decision) {
        assertTrue("expected Activity but was $decision", decision is Decision.Activity)
        decision as Decision.Activity
        assertEquals(kind, decision.kind)
        assertEquals(template, decision.template)
    }

    // region Always ignored

    @Test
    fun ownNotificationsAreIgnored() {
        assertIgnored(decide(ongoing { copy(packageName = own, progressMax = 100, progress = 5) }))
        assertIgnored(decide(facts(packageName = own, importance = 4)))
    }

    @Test
    fun blockedPackagesAreIgnoredEvenWhenPromoted() {
        val blocked = settings.copy(blockedPackages = setOf("com.example.app"))
        assertIgnored(decide(ongoing { copy(promoted = true) }, blocked))
        assertIgnored(decide(facts(importance = 4), blocked))
        assertIgnored(decide(ongoing { copy(category = Notification.CATEGORY_CALL) }, blocked))
    }

    @Test
    fun groupSummariesAreIgnored() {
        assertIgnored(decide(facts(importance = 4) { copy(isGroupSummary = true) }))
        assertIgnored(decide(ongoing { copy(isGroupSummary = true, progressMax = 10) }))
    }

    @Test
    fun mediaIsLeftToThePlayer() {
        assertIgnored(decide(ongoing { copy(hasMediaSession = true, progressMax = 100) }))
        assertIgnored(decide(ongoing { copy(template = NotificationFacts.TEMPLATE_MEDIA) }))
        assertIgnored(decide(ongoing { copy(template = NotificationFacts.TEMPLATE_DECORATED_MEDIA, promoted = true) }))
        assertIgnored(decide(facts(importance = 4) { copy(hasMediaSession = true) }))
    }

    @Test
    fun playbackControlsWithACustomLayoutAreMediaToo() {
        // "Transport" is the playback controls category, not transit.
        assertIgnored(decide(ongoing { copy(category = Notification.CATEGORY_TRANSPORT) }))
        assertIgnored(decide(ongoing { copy(category = Notification.CATEGORY_TRANSPORT, showChronometer = true, whenMillis = 5_000L) }))
    }

    @Test
    fun secretNotificationsAreIgnored() {
        assertIgnored(decide(facts(importance = 4) { copy(visibility = Notification.VISIBILITY_SECRET) }))
        assertIgnored(decide(ongoing { copy(visibility = Notification.VISIBILITY_SECRET, progressMax = 100) }))
    }

    @Test
    fun channelsHiddenOnTheLockScreenAreHeldBackOnlyWhileLocked() {
        val hidden: NotificationFacts.() -> NotificationFacts = {
            copy(visibility = Notification.VISIBILITY_PUBLIC, lockscreenVisibilityOverride = Notification.VISIBILITY_SECRET)
        }
        val locked = LockScreenFacts(locked = true)
        assertIgnored(decide(facts(importance = 4).hidden(), lockScreen = locked))
        assertIgnored(decide(ongoing { copy(progressMax = 100).hidden() }, lockScreen = locked))
        assertIgnored(decide(ongoing { copy(category = Notification.CATEGORY_CALL).hidden() }, lockScreen = locked))
        assertEquals(Decision.PopUp, decide(facts(importance = 4).hidden()))
        assertActivity(IslandSourceKind.PROGRESS, IslandTemplate.PROGRESS, decide(ongoing { copy(progressMax = 100).hidden() }))
        // A channel the user only redacts is still shown.
        val redacted = facts(importance = 4) { copy(lockscreenVisibilityOverride = Notification.VISIBILITY_PRIVATE) }
        assertEquals(Decision.PopUp, decide(redacted, lockScreen = locked))
    }

    @Test
    fun nothingIsShownWhileLockedWhenLockScreenNotificationsAreOff() {
        val off = LockScreenFacts(locked = true, showNotifications = false)
        val public: NotificationFacts.() -> NotificationFacts = { copy(visibility = Notification.VISIBILITY_PUBLIC) }
        assertIgnored(decide(facts(importance = 4).public(), lockScreen = off))
        assertIgnored(decide(ongoing { copy(progressMax = 100).public() }, lockScreen = off))
        assertEquals(Decision.PopUp, decide(facts(importance = 4).public(), lockScreen = off.copy(locked = false)))
    }

    @Test
    fun theLockScreenHidesTheWordsOfWhatTheUserOrACodeMakesPrivate() {
        val private = facts()
        val public = private.copy(visibility = Notification.VISIBILITY_PUBLIC)
        val parts = NotificationParts()
        val shows = LockScreenFacts(locked = true)
        val hides = shows.copy(allowPrivateContent = false)
        assertTrue(NotificationCards.hiddenOnLockScreen(private, parts, hides))
        assertFalse(NotificationCards.hiddenOnLockScreen(public, parts, hides))
        assertFalse("private is only Android's default", NotificationCards.hiddenOnLockScreen(private, parts, shows))
        assertTrue(
            "the user's choice for the channel",
            NotificationCards.hiddenOnLockScreen(public.copy(lockscreenVisibilityOverride = Notification.VISIBILITY_PRIVATE), parts, shows),
        )
    }

    @Test
    fun effectiveVisibilityIsTheStricterOfAppAndUser() {
        val base = facts()
        assertEquals(Notification.VISIBILITY_PUBLIC, base.copy(visibility = Notification.VISIBILITY_PUBLIC).effectiveVisibility)
        assertEquals(
            Notification.VISIBILITY_PRIVATE,
            base.copy(
                visibility = Notification.VISIBILITY_PUBLIC,
                lockscreenVisibilityOverride = Notification.VISIBILITY_PRIVATE,
            ).effectiveVisibility,
        )
        assertEquals(
            Notification.VISIBILITY_PRIVATE,
            base.copy(
                visibility = Notification.VISIBILITY_PRIVATE,
                lockscreenVisibilityOverride = Notification.VISIBILITY_PUBLIC,
            ).effectiveVisibility,
        )
        val ranked = base.withRanking(RankingFacts(lockscreenVisibilityOverride = Notification.VISIBILITY_SECRET))
        assertEquals(Notification.VISIBILITY_SECRET, ranked.effectiveVisibility)
    }

    @Test
    fun suspendedAppsAreIgnored() {
        assertIgnored(decide(facts(importance = 4) { copy(isSuspended = true) }))
        assertIgnored(decide(ongoing { copy(isSuspended = true, promoted = true) }))
    }

    // endregion

    // region Calls

    @Test
    fun ongoingCallCategoryBecomesACall() {
        val decision = decide(ongoing { copy(category = Notification.CATEGORY_CALL, showChronometer = true, whenMillis = 1L) })
        assertActivity(IslandSourceKind.CALL, IslandTemplate.CALL, decision)
        assertFalse((decision as Decision.Activity).popUp)
    }

    @Test
    fun callStyleBecomesACallEvenWithoutTheCategory() {
        assertActivity(
            IslandSourceKind.CALL,
            IslandTemplate.CALL,
            decide(ongoing { copy(template = NotificationFacts.TEMPLATE_CALL, callType = 2) }),
        )
    }

    @Test
    fun incomingCallAlsoPopsUpOnce() {
        val ringing = ongoing { copy(template = NotificationFacts.TEMPLATE_CALL, callType = NotificationFacts.CALL_TYPE_INCOMING) }
        assertTrue((decide(ringing, isNewPost = true) as Decision.Activity).popUp)
        assertFalse((decide(ringing, isNewPost = false) as Decision.Activity).popUp)
    }

    @Test
    fun answerableCallCountsAsRingingWithoutCallStyle() {
        val ringing = facts(importance = 4) { copy(category = Notification.CATEGORY_CALL, hasAnswerIntent = true) }
        val decision = decide(ringing)
        assertActivity(IslandSourceKind.CALL, IslandTemplate.CALL, decision)
        assertTrue((decision as Decision.Activity).popUp)
    }

    @Test
    fun ringingCallStaysQuietUnderDoNotDisturb() {
        val ringing = ongoing {
            copy(template = NotificationFacts.TEMPLATE_CALL, callType = 1, matchesInterruptionFilter = false)
        }
        val decision = decide(ringing)
        assertActivity(IslandSourceKind.CALL, IslandTemplate.CALL, decision)
        assertFalse((decision as Decision.Activity).popUp)
    }

    @Test
    fun callsCanBeTurnedOff() {
        val off = settings.copy(callsEnabled = false)
        assertIgnored(decide(ongoing { copy(category = Notification.CATEGORY_CALL) }, off))
        assertIgnored(decide(ongoing { copy(template = NotificationFacts.TEMPLATE_CALL, callType = 1) }, off))
    }

    @Test
    fun callsDoNotDependOnTheLiveActivitySwitch() {
        val off = settings.copy(liveNotificationsEnabled = false, notificationAlertsEnabled = false)
        assertActivity(
            IslandSourceKind.CALL,
            IslandTemplate.CALL,
            decide(ongoing { copy(category = Notification.CATEGORY_CALL) }, off),
        )
    }

    @Test
    fun finishedCallReminderIsNotACall() {
        // Clearable, not ringing: a "call ended" or missed-call style reminder.
        val reminder = facts(importance = 4) { copy(category = Notification.CATEGORY_CALL) }
        assertEquals(Decision.PopUp, decide(reminder))
        assertIgnored(decide(reminder.copy(importance = 3)))
    }

    // endregion

    // region Live activities

    @Test
    fun plainOngoingNotificationsAreNotAdmitted() {
        assertIgnored(decide(ongoing()))
        assertIgnored(decide(ongoing { copy(category = Notification.CATEGORY_SERVICE) }))
        assertIgnored(decide(ongoing { copy(category = Notification.CATEGORY_STATUS, importance = 4) }))
        assertIgnored(decide(ongoing { copy(flags = Notification.FLAG_FOREGROUND_SERVICE, category = Notification.CATEGORY_SYSTEM) }))
        // A timestamp alone is not a chronometer.
        assertIgnored(decide(ongoing { copy(whenMillis = 1_000L) }))
        // A chronometer flag with nothing to count from is never drawn by the system either.
        assertIgnored(decide(ongoing { copy(showChronometer = true, whenMillis = 0L) }))
    }

    @Test
    fun determinateProgressIsAProgressActivity() {
        assertActivity(
            IslandSourceKind.PROGRESS,
            IslandTemplate.PROGRESS,
            decide(ongoing { copy(progress = 40, progressMax = 100) }),
        )
    }

    @Test
    fun indeterminateProgressIsAProgressActivity() {
        assertActivity(IslandSourceKind.PROGRESS, IslandTemplate.PROGRESS, decide(ongoing { copy(indeterminate = true) }))
    }

    @Test
    fun progressCategoryWithoutABarIsStillProgress() {
        assertActivity(
            IslandSourceKind.PROGRESS,
            IslandTemplate.PROGRESS,
            decide(ongoing { copy(category = Notification.CATEGORY_PROGRESS) }),
        )
    }

    @Test
    fun navigationWinsOverProgress() {
        assertActivity(
            IslandSourceKind.NAVIGATION,
            IslandTemplate.STATUS,
            decide(ongoing { copy(category = Notification.CATEGORY_NAVIGATION, progress = 1, progressMax = 3) }),
        )
    }

    @Test
    fun anOngoingPostOnAMapsNavigationChannelIsNavigationWithoutACategory() {
        // What Google Maps posts: no category, no bar, no clock, and not promoted.
        val maps = ongoing {
            copy(packageName = "com.google.android.apps.maps", channelId = "navigation_notification_channel", title = "200 m", text = "Turn left")
        }
        assertActivity(IslandSourceKind.NAVIGATION, IslandTemplate.STATUS, decide(maps))
        assertActivity(IslandSourceKind.NAVIGATION, IslandTemplate.STATUS, decide(maps.copy(progress = 1, progressMax = 3)))
        // A channel the system minimised stays out, as it does for any other activity.
        assertIgnored(decide(maps.copy(importance = 1)))
        // A post on the same channel that is not ongoing is not an activity.
        assertIgnored(decide(maps.copy(isOngoing = false, flags = 0)))
    }

    @Test
    fun stopwatchAndAlarmChronometersAreTimers() {
        val running: NotificationFacts.() -> NotificationFacts = { copy(showChronometer = true, whenMillis = 5_000L) }
        assertActivity(
            IslandSourceKind.TIMER,
            IslandTemplate.STATUS,
            decide(ongoing { copy(category = Notification.CATEGORY_STOPWATCH).running() }),
        )
        assertActivity(
            IslandSourceKind.TIMER,
            IslandTemplate.STATUS,
            decide(ongoing { copy(category = Notification.CATEGORY_ALARM, chronometerCountDown = true).running() }),
        )
    }

    @Test
    fun chronometerAndLiveCategoriesAreLiveUpdates() {
        assertActivity(
            IslandSourceKind.LIVE_UPDATE,
            IslandTemplate.STATUS,
            decide(ongoing { copy(showChronometer = true, whenMillis = 5_000L) }),
        )
        for (category in listOf(
            Notification.CATEGORY_STOPWATCH,
            Notification.CATEGORY_WORKOUT,
            Notification.CATEGORY_LOCATION_SHARING,
        )) {
            assertActivity(IslandSourceKind.LIVE_UPDATE, IslandTemplate.STATUS, decide(ongoing { copy(category = category) }))
        }
    }

    @Test
    fun foregroundServiceFlagCountsAsOngoing() {
        val service = facts { copy(isOngoing = true, flags = Notification.FLAG_FOREGROUND_SERVICE, progressMax = 10) }
        assertActivity(IslandSourceKind.PROGRESS, IslandTemplate.PROGRESS, decide(service))
    }

    @Test
    fun alwaysShowAdmitsAnyOngoingNotificationFromThatApp() {
        val favourite = settings.copy(alwaysShowPackages = setOf("com.example.app"))
        assertActivity(IslandSourceKind.LIVE_UPDATE, IslandTemplate.STATUS, decide(ongoing(), favourite))
        // Still only what is ongoing: an ordinary notification from a favourite is not an activity.
        assertIgnored(decide(facts(importance = 3), favourite))
        // The master switch still wins.
        assertIgnored(decide(ongoing(), favourite.copy(liveNotificationsEnabled = false)))
    }

    @Test
    fun ongoingNotificationsThatAlwaysShowWouldAdmitAreMarked() {
        val plain = decide(ongoing())
        assertTrue(plain is Decision.Ignore && plain.canBeForced)
        val minimised = decide(ongoing { copy(progressMax = 2, importance = NotificationFacts.IMPORTANCE_MIN) })
        assertTrue(minimised is Decision.Ignore && minimised.canBeForced)
        for (other in listOf(
            decide(facts(importance = 3)),
            decide(ongoing(), settings.copy(blockedPackages = setOf("com.example.app"))),
            decide(ongoing { copy(isSuspended = true) }),
            decide(ongoing { copy(visibility = Notification.VISIBILITY_SECRET) }),
            decide(ongoing(), settings.copy(liveNotificationsEnabled = false)),
        )) {
            assertTrue("expected a plain Ignore but was $other", other is Decision.Ignore && !other.canBeForced)
        }
    }

    @Test
    fun aRequestForPromotionIsOnlyAHint() {
        val asks: NotificationFacts.() -> NotificationFacts = { copy(requestsPromotion = true) }
        assertActivity(IslandSourceKind.LIVE_UPDATE, IslandTemplate.STATUS, decide(ongoing().asks()))
        // It cannot lift a minimised notification, or turn one that can be swiped away into an activity.
        assertIgnored(decide(ongoing { copy(importance = NotificationFacts.IMPORTANCE_MIN).asks() }))
        assertIgnored(decide(facts(importance = 3).asks()))
        assertEquals(Decision.PopUp, decide(facts(importance = 4).asks()))
    }

    @Test
    fun minimisedNotificationsNeedPromotion() {
        val min: NotificationFacts.() -> NotificationFacts = { copy(importance = NotificationFacts.IMPORTANCE_MIN) }
        assertIgnored(decide(ongoing { copy(progress = 1, progressMax = 2).min() }))
        // The user's "Always show" rule for the app is the other way in.
        assertActivity(
            IslandSourceKind.LIVE_UPDATE,
            IslandTemplate.STATUS,
            decide(ongoing().min(), settings.copy(alwaysShowPackages = setOf("com.example.app"))),
        )
        assertActivity(
            IslandSourceKind.PROGRESS,
            IslandTemplate.PROGRESS,
            decide(ongoing { copy(progress = 1, progressMax = 2, promoted = true).min() }),
        )
    }

    @Test
    fun unknownImportanceDoesNotBlockALiveActivity() {
        assertActivity(
            IslandSourceKind.PROGRESS,
            IslandTemplate.PROGRESS,
            decide(ongoing { copy(progressMax = 10, importance = NotificationFacts.IMPORTANCE_UNKNOWN) }),
        )
    }

    @Test
    fun promotedNotificationsAreAdmittedWithoutAnotherSignal() {
        assertActivity(IslandSourceKind.LIVE_UPDATE, IslandTemplate.STATUS, decide(ongoing { copy(promoted = true) }))
        assertActivity(
            IslandSourceKind.NAVIGATION,
            IslandTemplate.STATUS,
            decide(ongoing { copy(promoted = true, category = Notification.CATEGORY_NAVIGATION) }),
        )
    }

    @Test
    fun liveActivitiesCanBeTurnedOff() {
        val off = settings.copy(liveNotificationsEnabled = false)
        assertIgnored(decide(ongoing { copy(progressMax = 100) }, off))
        assertIgnored(decide(ongoing { copy(promoted = true) }, off))
    }

    @Test
    fun liveActivitiesNeverPopUp() {
        val decision = decide(ongoing { copy(progressMax = 100, importance = 4) }, isNewPost = true)
        assertFalse((decision as Decision.Activity).popUp)
    }

    @Test
    fun liveActivitiesIgnoreDoNotDisturb() {
        assertActivity(
            IslandSourceKind.PROGRESS,
            IslandTemplate.PROGRESS,
            decide(ongoing { copy(progressMax = 100, matchesInterruptionFilter = false) }),
        )
    }

    // endregion

    // region Pop ups

    @Test
    fun newHighImportanceNotificationPopsUp() {
        assertEquals(Decision.PopUp, decide(facts(importance = 4)))
        assertEquals(Decision.PopUp, decide(facts(importance = 5)))
    }

    @Test
    fun ordinaryImportanceDoesNotPopUp() {
        for (importance in listOf(NotificationFacts.IMPORTANCE_UNKNOWN, 0, 1, 2, 3)) {
            assertIgnored(decide(facts(importance = importance)))
        }
    }

    @Test
    fun popUpsRespectDoNotDisturb() {
        assertIgnored(decide(facts(importance = 4) { copy(matchesInterruptionFilter = false) }))
    }

    @Test
    fun onlyNewPostsPopUp() {
        assertIgnored(decide(facts(importance = 4), isNewPost = false))
    }

    @Test
    fun popUpsCanBeTurnedOff() {
        assertIgnored(decide(facts(importance = 4), settings.copy(notificationAlertsEnabled = false)))
    }

    @Test
    fun emptyNotificationsDoNotPopUp() {
        assertIgnored(decide(facts(importance = 4) { copy(title = " ", text = null) }))
        assertEquals(Decision.PopUp, decide(facts(importance = 4) { copy(title = null, text = null, latestMessage = "Hi") }))
    }

    @Test
    fun ongoingNotificationsNeverBecomePopUps() {
        assertIgnored(decide(ongoing { copy(importance = 5) }))
    }

    @Test
    fun ignoreReasonsCarryNoContent() {
        val secretive = facts(importance = 2) { copy(title = "Alice Example", text = "The code is 4821") }
        val reason = (decide(secretive) as Decision.Ignore).reason
        assertFalse(reason.contains("Alice"))
        assertFalse(reason.contains("4821"))
    }

    // endregion

    // region New post detection

    @Test
    fun snapshotIsNeverNews() {
        assertFalse(NotificationAdmission.isNewPost(null, facts(), fromSnapshot = true))
    }

    @Test
    fun unknownKeyIsNews() {
        assertTrue(NotificationAdmission.isNewPost(null, facts(), fromSnapshot = false))
    }

    @Test
    fun repeatedTextIsNotNews() {
        val first = facts()
        assertFalse(NotificationAdmission.isNewPost(first.alertSignature, first.copy(progress = 9), fromSnapshot = false))
    }

    @Test
    fun changedTextIsNewsUnlessAlertOnce() {
        val first = facts()
        val next = first.copy(text = "Something else")
        assertTrue(NotificationAdmission.isNewPost(first.alertSignature, next, fromSnapshot = false))
        val quiet = next.copy(flags = Notification.FLAG_ONLY_ALERT_ONCE)
        assertFalse(NotificationAdmission.isNewPost(first.alertSignature, quiet, fromSnapshot = false))
    }

    @Test
    fun newMessageInAConversationIsNews() {
        val first = facts { copy(conversationTitle = "Family", latestMessage = "On my way") }
        val next = first.copy(latestMessage = "Running late")
        assertTrue(NotificationAdmission.isNewPost(first.alertSignature, next, fromSnapshot = false))
    }

    // endregion

    // region Alarms and clock timers going off

    private fun alarm(transform: NotificationFacts.() -> NotificationFacts = { this }) = ongoing {
        copy(category = Notification.CATEGORY_ALARM, importance = 4, hasFullScreenIntent = true).transform()
    }

    @Test
    fun anAlarmThatAsksForTheWholeScreenIsGoingOff() {
        val decision = decide(alarm())
        assertActivity(IslandSourceKind.TIMER, IslandTemplate.STATUS, decision)
        decision as Decision.Activity
        assertTrue(decision.sticky)
        assertTrue(decision.popUp)
        assertEquals(90, decision.priority)
    }

    @Test
    fun anAlarmWhoseWholeScreenRequestWasTakenAwayIsGoingOffToo() {
        val decision = decide(alarm { copy(hasFullScreenIntent = false, fullScreenDenied = true) })
        assertActivity(IslandSourceKind.TIMER, IslandTemplate.STATUS, decision)
        decision as Decision.Activity
        assertTrue(decision.sticky)
        assertTrue(decision.popUp)
        assertEquals(90, decision.priority)
    }

    @Test
    fun anAlarmIsGoingOffOnEveryPostAndNotOnlyOnTheFirst() {
        // Whether the card is raised again is the adapter's rule, see alertStep.
        val repost = decide(alarm(), isNewPost = false) as Decision.Activity
        assertTrue(repost.sticky)
        assertTrue(repost.popUp)
    }

    @Test
    fun anAlarmSilencedByDoNotDisturbKeepsItsPillAndRaisesNoCard() {
        val decision = decide(alarm { copy(matchesInterruptionFilter = false) }) as Decision.Activity
        assertTrue(decision.sticky)
        assertFalse(decision.popUp)
        assertEquals(90, decision.priority)
    }

    @Test
    fun alarmsCanBeTurnedOff() {
        val decision = decide(alarm(), settings.copy(alarmsEnabled = false))
        assertIgnored(decision)
        assertEquals("alarms are turned off", (decision as Decision.Ignore).reason)
    }

    @Test
    fun aBlockedClockAppShowsNoAlarm() {
        assertIgnored(decide(alarm(), settings.copy(blockedPackages = setOf("com.example.app"))))
    }

    @Test
    fun turningLiveActivitiesOffDoesNotSilenceAnAlarm() {
        val decision = decide(alarm(), settings.copy(liveNotificationsEnabled = false))
        assertTrue((decision as Decision.Activity).sticky)
    }

    @Test
    fun aRunningOrPausedTimerOnALoudChannelIsNotGoingOff() {
        // Ongoing, alarm category, high importance, but it never asked for the whole screen.
        val running = alarm { copy(hasFullScreenIntent = false, showChronometer = true, chronometerCountDown = true, whenMillis = 5_000L) }
        assertFalse(NotificationAdmission.isAlarmRinging(running))
        val decision = decide(running)
        assertActivity(IslandSourceKind.TIMER, IslandTemplate.STATUS, decision)
        decision as Decision.Activity
        assertFalse(decision.sticky)
        assertFalse(decision.popUp)
        assertEquals(60, decision.priority)

        // A paused one has no clock at all, so it is what it was before: nothing live to show.
        assertIgnored(decide(alarm { copy(hasFullScreenIntent = false) }))
    }

    @Test
    fun anAlarmNotificationThatIsNotOngoingKeepsTheOrdinaryPopUpRule() {
        // A missed alarm or a "snoozed until" note, even one that still carries the request.
        val note = facts(importance = 4) { copy(category = Notification.CATEGORY_ALARM, hasFullScreenIntent = true) }
        assertFalse(NotificationAdmission.isAlarmRinging(note))
        assertEquals(Decision.PopUp, decide(note))
        assertIgnored(decide(note, isNewPost = false))
        assertIgnored(decide(note.copy(importance = 3)))
    }

    @Test
    fun aWholeScreenRequestAloneIsNotAnAlarm() {
        // An incoming call screen or any other app that asks for the screen.
        assertFalse(NotificationAdmission.isAlarmRinging(ongoing { copy(hasFullScreenIntent = true, category = Notification.CATEGORY_REMINDER) }))
        assertFalse(NotificationAdmission.isAlarmRinging(ongoing { copy(hasFullScreenIntent = true) }))
    }

    @Test
    fun aCallThatAlsoAsksForTheWholeScreenStaysACall() {
        val call = ongoing { copy(category = Notification.CATEGORY_CALL, hasFullScreenIntent = true, callType = 1, importance = 4) }
        assertActivity(IslandSourceKind.CALL, IslandTemplate.CALL, decide(call))
    }

    @Test
    fun theCardForSomethingGoingOffIsRaisedOncePerEpisode() {
        val facts = alarm()
        val decision = decide(facts) as Decision.Activity
        assertTrue(NotificationAdmission.isAlerting(decision, facts))
        // The post where it starts raises the card.
        assertEquals(NotificationAdmission.AlertStep.RAISE_STICKY, NotificationAdmission.alertStep(decision, facts, wasAlerting = false))
        // A clock that posts again every second does not bring back a card that was swiped away.
        repeat(5) {
            assertEquals(NotificationAdmission.AlertStep.NONE, NotificationAdmission.alertStep(decision, facts, wasAlerting = true))
        }
    }

    @Test
    fun theCardGoesWhenTheNextPostIsNoLongerGoingOff() {
        // Stopped: the clock swaps in its running timer under the same key.
        val after = alarm { copy(hasFullScreenIntent = false, showChronometer = true, chronometerCountDown = true, whenMillis = 5_000L) }
        val decision = decide(after) as Decision.Activity
        assertFalse(NotificationAdmission.isAlerting(decision, after))
        assertEquals(NotificationAdmission.AlertStep.DISMISS, NotificationAdmission.alertStep(decision, after, wasAlerting = true))
        assertEquals(NotificationAdmission.AlertStep.NONE, NotificationAdmission.alertStep(decision, after, wasAlerting = false))
    }

    @Test
    fun doNotDisturbComingOnWhileItGoesOffTakesTheCardAway() {
        val facts = alarm { copy(matchesInterruptionFilter = false) }
        val decision = decide(facts) as Decision.Activity
        assertEquals(NotificationAdmission.AlertStep.DISMISS, NotificationAdmission.alertStep(decision, facts, wasAlerting = true))
        // Still going off, so lifting Do Not Disturb does not raise the card a second time.
        assertTrue(NotificationAdmission.isAlerting(decision, facts))
        val lifted = alarm()
        assertEquals(
            NotificationAdmission.AlertStep.NONE,
            NotificationAdmission.alertStep(decide(lifted) as Decision.Activity, lifted, wasAlerting = true),
        )
    }

    @Test
    fun anAlarmSilencedByDoNotDisturbRaisesNothingEvenOnItsFirstPost() {
        val facts = alarm { copy(matchesInterruptionFilter = false) }
        val decision = decide(facts) as Decision.Activity
        assertEquals(NotificationAdmission.AlertStep.NONE, NotificationAdmission.alertStep(decision, facts, wasAlerting = false))
        // It still counts as going off, so lifting Do Not Disturb later does not spring a card.
        assertTrue(NotificationAdmission.isAlerting(decision, facts))
    }

    @Test
    fun doNotDisturbComingOnWhileACallRingsTakesItsBannerAway() {
        val silenced = ongoing {
            copy(category = Notification.CATEGORY_CALL, callType = 1, importance = 4, matchesInterruptionFilter = false)
        }
        assertTrue(silenced.isRinging)
        // A ranking update is not a post, and a quiet repost is not news either.
        val update = decide(silenced, isNewPost = false) as Decision.Activity
        assertEquals(NotificationAdmission.AlertStep.DISMISS, NotificationAdmission.alertStep(update, silenced, wasAlerting = true))
        // The call is still there as an activity, and a silenced call raises nothing on a new post.
        val post = decide(silenced) as Decision.Activity
        assertEquals(NotificationAdmission.AlertStep.DISMISS, NotificationAdmission.alertStep(post, silenced, wasAlerting = true))
        assertEquals(NotificationAdmission.AlertStep.NONE, NotificationAdmission.alertStep(post, silenced, wasAlerting = false))
    }

    @Test
    fun aCallKeepsItsOwnPopUpRule() {
        val ringing = ongoing { copy(category = Notification.CATEGORY_CALL, callType = 1, importance = 4) }
        val news = decide(ringing) as Decision.Activity
        // Every post that is news while it rings shows the pop up, whether or not one was up.
        assertEquals(NotificationAdmission.AlertStep.RAISE_CALL, NotificationAdmission.alertStep(news, ringing, wasAlerting = false))
        assertEquals(NotificationAdmission.AlertStep.RAISE_CALL, NotificationAdmission.alertStep(news, ringing, wasAlerting = true))
        val quiet = decide(ringing, isNewPost = false) as Decision.Activity
        assertEquals(NotificationAdmission.AlertStep.NONE, NotificationAdmission.alertStep(quiet, ringing, wasAlerting = true))
        // Answered: no longer ringing, so the "incoming call" banner goes.
        val answered = ringing.copy(callType = 2)
        val ongoingCall = decide(answered, isNewPost = false) as Decision.Activity
        assertEquals(NotificationAdmission.AlertStep.DISMISS, NotificationAdmission.alertStep(ongoingCall, answered, wasAlerting = true))
    }

    // endregion

    // region Opening on a new stage

    private val t0 = 1_000_000L

    private fun live(transform: NotificationFacts.() -> NotificationFacts = { this }) = ongoing {
        copy(promoted = true, title = "Arriving in 12 min", text = "Marco is 3 stops away", shortCriticalText = "12 min").transform()
    }

    /** The memory an activity has once it has been around long enough for its changes to count. */
    private fun settled(facts: NotificationFacts) =
        NotificationAdmission.updateAlert(null, facts, IslandSourceKind.LIVE_UPDATE, fromSnapshot = false, nowElapsed = t0).memory

    private fun update(
        from: NotificationFacts,
        to: NotificationFacts,
        kind: IslandSourceKind = IslandSourceKind.LIVE_UPDATE,
        fromSnapshot: Boolean = false,
        after: Long = 60_000L,
    ) = NotificationAdmission.updateAlert(settled(from), to, kind, fromSnapshot, t0 + after)

    @Test
    fun theFirstAppearanceNeverOpensTheIsland() {
        val verdict = NotificationAdmission.updateAlert(null, live(), IslandSourceKind.LIVE_UPDATE, fromSnapshot = false, nowElapsed = t0)
        assertFalse(verdict.alert)
        assertEquals(t0, verdict.memory.firstSeenElapsed)
        assertEquals(null, verdict.memory.lastAlertElapsed)
    }

    @Test
    fun tickingNumbersNeverOpenTheIsland() {
        val first = live()
        assertFalse(update(first, first.copy(title = "Arriving in 9 min")).alert)
        assertFalse(update(first, first.copy(shortCriticalText = "9 min")).alert)
        assertFalse(update(first, first.copy(title = "Arriving in  105 min", shortCriticalText = "1 min")).alert)
        assertFalse(update(first, first.copy(text = "Marco is 2 stops away")).alert)
        assertFalse(update(first, first.copy(progressMax = 100, progress = 41)).alert)
    }

    @Test
    fun bodyTextAloneNeverOpensTheIslandWhateverTheAlertOnceFlagSays() {
        val first = live()
        val reworded = first.copy(text = "Marco has picked up your order")
        assertFalse(update(first, reworded).alert)
        assertFalse(update(first, reworded.copy(flags = reworded.flags or Notification.FLAG_ONLY_ALERT_ONCE)).alert)
        assertFalse(update(first.copy(flags = first.flags or Notification.FLAG_ONLY_ALERT_ONCE), reworded).alert)
    }

    @Test
    fun aNewWordingOfTheTitleOpensTheIsland() {
        val first = live { copy(title = "Arriving", shortCriticalText = null) }
        val verdict = update(first, first.copy(title = "Arrived"))
        assertTrue(verdict.alert)
        assertEquals("new stage", verdict.reason)
        assertEquals(t0 + 60_000L, verdict.memory.lastAlertElapsed)
        // The flag most live notifications set is not looked at.
        assertTrue(update(first, first.copy(title = "Arrived", flags = first.flags or Notification.FLAG_ONLY_ALERT_ONCE)).alert)
        // What the app calls critical counts the same way.
        assertTrue(update(live(), live { copy(shortCriticalText = "Here") }).alert)
    }

    private fun staged(progress: Int) = live {
        copy(
            progressMax = 100,
            progress = progress,
            progressStyle = ProgressStyleFacts(
                segments = listOf(ProgressSegmentFacts(30), ProgressSegmentFacts(45), ProgressSegmentFacts(25)),
                points = listOf(ProgressPointFacts(50)),
            ),
        )
    }

    @Test
    fun reachingTheNextPartOfTheBarOrAPointOnItOpensTheIsland() {
        // Inside one part of the bar nothing happens.
        assertFalse(update(staged(5), staged(29)).alert)
        assertFalse(update(staged(31), staged(49)).alert)
        // Into the second part.
        assertTrue(update(staged(29), staged(30)).alert)
        // Past the point at 50, still in the second part.
        assertTrue(update(staged(49), staged(50)).alert)
        // Into the last part.
        assertTrue(update(staged(74), staged(75)).alert)
    }

    @Test
    fun onlyLiveUpdatesAndProgressOpenTheIsland() {
        val first = live { copy(title = "Arriving") }
        val next = first.copy(title = "Arrived")
        assertTrue(update(first, next, IslandSourceKind.LIVE_UPDATE).alert)
        assertTrue(update(first, next, IslandSourceKind.PROGRESS).alert)
        for (kind in IslandSourceKind.entries - setOf(IslandSourceKind.LIVE_UPDATE, IslandSourceKind.PROGRESS)) {
            val verdict = update(first, next, kind)
            assertFalse("$kind", verdict.alert)
            assertEquals("not for this kind of activity", verdict.reason)
        }
    }

    @Test
    fun aQuietSilencedPausedOrOldPostNeverOpensTheIsland() {
        val first = live { copy(title = "Arriving") }
        val next = first.copy(title = "Arrived")
        assertEquals("quiet channel", update(first, next.copy(importance = 2)).reason)
        assertFalse(update(first, next.copy(importance = 2)).alert)
        assertFalse(update(first, next.copy(importance = NotificationFacts.IMPORTANCE_UNKNOWN)).alert)
        assertEquals("silenced by Do Not Disturb", update(first, next.copy(matchesInterruptionFilter = false)).reason)
        assertFalse(update(first, next.copy(matchesInterruptionFilter = false)).alert)
        assertFalse(update(first, next.copy(isSuspended = true)).alert)
        assertEquals("not news", update(first, next, fromSnapshot = true).reason)
        assertFalse(update(first, next, fromSnapshot = true).alert)
    }

    @Test
    fun anActivityThatHasJustAppearedIsStillSettling() {
        val first = live { copy(title = "Arriving") }
        val next = first.copy(title = "Arrived")
        assertFalse(update(first, next, after = NotificationAdmission.UPDATE_SETTLE_MS - 1L).alert)
        assertEquals("just appeared", update(first, next, after = 2_999L).reason)
        assertTrue(update(first, next, after = 3_000L).alert)
    }

    @Test
    fun oneActivityOpensTheIslandAtMostEveryTwentySeconds() {
        val a = live { copy(title = "Arriving") }
        val opened = update(a, a.copy(title = "Almost there"), after = 10_000L)
        assertTrue(opened.alert)
        val b = a.copy(title = "Arrived")
        val soon = NotificationAdmission.updateAlert(opened.memory, b, IslandSourceKind.LIVE_UPDATE, false, t0 + 10_000L + 19_999L)
        assertFalse(soon.alert)
        assertEquals("opened a moment ago", soon.reason)
        // The stage that was passed over is not replayed once the gap is over.
        val later = NotificationAdmission.updateAlert(soon.memory, b, IslandSourceKind.LIVE_UPDATE, false, t0 + 60_000L)
        assertFalse(later.alert)
        assertEquals("same stage", later.reason)
        // The next real stage opens it again.
        val next = NotificationAdmission.updateAlert(soon.memory, b.copy(title = "Enjoy"), IslandSourceKind.LIVE_UPDATE, false, t0 + 10_000L + 20_000L)
        assertTrue(next.alert)
    }

    @Test
    fun theSameStageNeverOpensTheIslandTwice() {
        val first = live()
        val memory = settled(first)
        val verdict = NotificationAdmission.updateAlert(memory, first.copy(text = "Other"), IslandSourceKind.LIVE_UPDATE, false, t0 + 60_000L)
        assertFalse(verdict.alert)
        assertEquals(memory, verdict.memory)
    }

    @Test
    fun whatIsRememberedAboutAStageHoldsNoText() {
        val memory = settled(live())
        // A number and two times: nothing in it can be read back as words.
        assertFalse(memory.toString().contains("Arriving"))
        assertFalse(memory.toString().contains("Marco"))
    }

    // endregion

    // region Activities that stopped updating

    private val minute = 60_000L

    @Test
    fun aNumberThatGainsOrLosesAPointOrCommaIsStillOnlyANumber() {
        for ((a, b) in listOf("1.5 km" to "1 km", "9.5% done" to "10% done", "999 left" to "1,000 left", "2.10.1" to "3")) {
            assertEquals("$a and $b", skeletonHash(a), skeletonHash(b))
        }
        for ((a, b) in listOf("Stop 5." to "Stop 5", "5 min" to "5 km", "1. Pack" to "1 Pack")) {
            assertNotEquals("$a and $b", skeletonHash(a), skeletonHash(b))
        }
    }

    private fun countdown(end: Long, transform: NotificationFacts.() -> NotificationFacts = { this }) = ongoing {
        copy(showChronometer = true, chronometerCountDown = true, whenMillis = 1L).transform()
    } to end

    private fun stale(
        facts: NotificationFacts,
        kind: IslandSourceKind = IslandSourceKind.PROGRESS,
        countdownEnd: Long? = null,
        lastChange: Long = t0,
        now: Long,
    ) = NotificationAdmission.staleness(facts, kind, countdownEnd, lastChange, now)

    @Test
    fun aCountdownLosesItsClockAtZeroAndGoesStaleTwoMinutesLater() {
        val (facts, end) = countdown(t0)
        val running = stale(facts, IslandSourceKind.TIMER, end, now = t0 - 1L)
        assertFalse(running.clockPassed)
        assertFalse(running.stale)
        assertEquals(t0, running.recheckAtElapsed)

        val atZero = stale(facts, IslandSourceKind.TIMER, end, now = t0)
        assertTrue(atZero.clockPassed)
        assertFalse(atZero.stale)
        assertEquals(t0 + 120_000L, atZero.recheckAtElapsed)

        val almost = stale(facts, IslandSourceKind.TIMER, end, now = t0 + 119_000L)
        assertTrue(almost.clockPassed)
        assertFalse(almost.stale)

        val past = stale(facts, IslandSourceKind.TIMER, end, now = t0 + 121_000L)
        assertTrue(past.clockPassed)
        assertTrue(past.stale)
        assertEquals(null, past.recheckAtElapsed)
    }

    @Test
    fun aStopwatchIsNeverStale() {
        val watch = ongoing { copy(showChronometer = true, chronometerCountDown = false, whenMillis = 1L) }
        // Its time is in the past by nature. Handing that time in as a countdown end changes nothing.
        for (end in listOf(null, t0)) {
            val verdict = stale(watch, IslandSourceKind.TIMER, end, now = t0 + 10 * 60 * minute)
            assertEquals(NotificationAdmission.Staleness.FRESH, verdict)
        }
    }

    @Test
    fun aBarThatHasNotMovedForHalfAnHourIsStale() {
        val bar = ongoing { copy(progressMax = 100, progress = 40) }
        val fresh = stale(bar, now = t0 + 29 * minute)
        assertFalse(fresh.stale)
        assertFalse(fresh.clockPassed)
        assertEquals(t0 + 30 * minute, fresh.recheckAtElapsed)
        assertTrue(stale(bar, now = t0 + 31 * minute).stale)
        assertTrue(stale(bar, now = t0 + 30 * minute).stale)
        // A change in between starts the half hour again.
        assertFalse(stale(bar, lastChange = t0 + 20 * minute, now = t0 + 31 * minute).stale)
    }

    @Test
    fun barsOfUnknownLengthFullBarsAndActivitiesWithoutABarAreNeverStale() {
        val long = t0 + 24 * 60 * minute
        assertEquals(NotificationAdmission.Staleness.FRESH, stale(ongoing { copy(indeterminate = true) }, now = long))
        assertEquals(NotificationAdmission.Staleness.FRESH, stale(ongoing { copy(indeterminate = true, progressMax = 100, progress = 40) }, now = long))
        assertEquals(NotificationAdmission.Staleness.FRESH, stale(ongoing { copy(progressMax = 100, progress = 100) }, now = long))
        assertEquals(NotificationAdmission.Staleness.FRESH, stale(ongoing(), IslandSourceKind.LIVE_UPDATE, now = long))
    }

    @Test
    fun callsAndNavigationAreNeverStale() {
        val long = t0 + 24 * 60 * minute
        val bar = ongoing { copy(progressMax = 100, progress = 40) }
        val (clock, end) = countdown(t0)
        for (kind in listOf(IslandSourceKind.CALL, IslandSourceKind.NAVIGATION)) {
            assertEquals(NotificationAdmission.Staleness.FRESH, stale(bar, kind, now = long))
            assertEquals(NotificationAdmission.Staleness.FRESH, stale(clock, kind, end, now = long))
        }
    }

    @Test
    fun aLiveUpdateIsOnlyStaleByItsCountdown() {
        // The system keeps showing a promoted notification itself, so a still bar is not second guessed.
        val bar = ongoing { copy(promoted = true, progressMax = 100, progress = 40) }
        assertEquals(NotificationAdmission.Staleness.FRESH, stale(bar, IslandSourceKind.LIVE_UPDATE, now = t0 + 24 * 60 * minute))
        val (clock, end) = countdown(t0) { copy(promoted = true, progressMax = 100, progress = 40) }
        val verdict = stale(clock, IslandSourceKind.LIVE_UPDATE, end, now = t0 + 121_000L)
        assertTrue(verdict.stale)
        assertTrue(verdict.clockPassed)
    }

    @Test
    fun theEarlierOfTwoMomentsIsTheOneToLookAgainAt() {
        val (facts, end) = countdown(t0 + 45 * minute) { copy(progressMax = 100, progress = 40) }
        // The bar's half hour comes before the countdown's end.
        assertEquals(t0 + 30 * minute, stale(facts, IslandSourceKind.PROGRESS, end, now = t0 + minute).recheckAtElapsed)
        val (soon, soonEnd) = countdown(t0 + 5 * minute) { copy(progressMax = 100, progress = 40) }
        assertEquals(t0 + 5 * minute, stale(soon, IslandSourceKind.PROGRESS, soonEnd, now = t0 + minute).recheckAtElapsed)
        val dimmed = stale(facts, IslandSourceKind.PROGRESS, end, now = t0 + 31 * minute)
        assertTrue(dimmed.stale)
        assertEquals("a dimmed one still has its countdown to look at", end, dimmed.recheckAtElapsed)
    }

    @Test
    fun repostingTheSameThingIsNotAChange() {
        val bar = ongoing { copy(progressMax = 100, progress = 40, showChronometer = true, whenMillis = 77L) }
        assertEquals(bar.freshnessSignature, bar.copy(flags = 0, color = 5, importance = 2).freshnessSignature)
        assertTrue(bar.freshnessSignature != bar.copy(progress = 41).freshnessSignature)
        assertTrue(bar.freshnessSignature != bar.copy(text = "Other").freshnessSignature)
        assertTrue(bar.freshnessSignature != bar.copy(title = "Other").freshnessSignature)
        assertTrue(bar.freshnessSignature != bar.copy(shortCriticalText = "2 min").freshnessSignature)
        assertTrue(bar.freshnessSignature != bar.copy(whenMillis = 78L).freshnessSignature)
    }

    // endregion

    // region The phone's screen recorder

    private fun recorder(transform: NotificationFacts.() -> NotificationFacts = { this }) =
        facts(packageName = NotificationAdmission.SYSTEM_UI) {
            copy(
                isOngoing = true,
                isClearable = false,
                flags = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE,
                channelId = NotificationAdmission.RECORDER_CHANNEL,
                showChronometer = true,
                whenMillis = 1_000L,
            ).transform()
        }

    @Test
    fun theScreenRecorderBecomesItsOwnActivity() {
        val decision = decide(recorder())
        assertActivity(IslandSourceKind.SYSTEM, IslandTemplate.STATUS, decision)
        decision as Decision.Activity
        assertTrue(decision.recorder)
        assertFalse(decision.popUp)
        assertFalse(decision.sticky)
        // Behind a call, a route and a clock; ahead of a download.
        assertEquals(dev.luinbytes.dynamicisland.core.IslandPriority.LIVE_UPDATE, decision.priority)
    }

    @Test
    fun theRecorderShowsEvenWhenLiveActivitiesAreOffAndOnAQuietChannel() {
        val decision = decide(recorder { copy(importance = 1) }, settings.copy(liveNotificationsEnabled = false))
        assertTrue((decision as Decision.Activity).recorder)
    }

    @Test
    fun aLookAlikeFromAnotherAppIsNotTheRecorder() {
        val other = recorder().copy(packageName = "com.example.recorder")
        assertFalse(NotificationAdmission.isScreenRecorder(other))
        // It is an ordinary ongoing notification with a clock.
        val decision = decide(other)
        assertActivity(IslandSourceKind.LIVE_UPDATE, IslandTemplate.STATUS, decision)
        assertFalse((decision as Decision.Activity).recorder)
    }

    @Test
    fun onlyTheRecordingItselfIsRecognised() {
        assertTrue(NotificationAdmission.isScreenRecorder(recorder()))
        // Another channel of the system's interface.
        assertFalse(NotificationAdmission.isScreenRecorder(recorder { copy(channelId = "ALR") }))
        assertFalse(NotificationAdmission.isScreenRecorder(recorder { copy(channelId = null) }))
        // "Saving" and "saved" on the same channel: no running clock, or no longer ongoing.
        assertFalse(NotificationAdmission.isScreenRecorder(recorder { copy(showChronometer = false) }))
        assertFalse(NotificationAdmission.isScreenRecorder(recorder { copy(isOngoing = false) }))
        assertFalse(NotificationAdmission.isScreenRecorder(recorder { copy(chronometerCountDown = true) }))
    }

    @Test
    fun withTheSwitchOffTheRecorderIsANotificationLikeAnyOther() {
        val off = settings.copy(recordingActivity = false)
        val decision = decide(recorder(), off)
        assertActivity(IslandSourceKind.LIVE_UPDATE, IslandTemplate.STATUS, decision)
        assertFalse((decision as Decision.Activity).recorder)
        assertIgnored(decide(recorder(), off.copy(liveNotificationsEnabled = false)))
    }

    @Test
    fun theRecorderStillFollowsTheRulesNothingMayBreak() {
        assertIgnored(decide(recorder(), settings.copy(blockedPackages = setOf(NotificationAdmission.SYSTEM_UI))))
        assertIgnored(decide(recorder(), lockScreen = LockScreenFacts(locked = true, showNotifications = false)))
        // A call that is going on is still a call, whatever channel it is on.
        assertActivity(IslandSourceKind.CALL, IslandTemplate.CALL, decide(recorder { copy(category = Notification.CATEGORY_CALL) }))
    }

    @Test
    fun aDevicePolicyNarrowsWhatTheUserAllowsOnTheLockScreen() {
        val open = LockScreenFacts(locked = true)
        assertEquals(open, open.under(0))
        assertEquals(open.copy(allowPrivateContent = false), open.under(android.app.admin.DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS))
        assertEquals(open.copy(showNotifications = false), open.under(android.app.admin.DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS))
        assertEquals(open.copy(showNotifications = false, allowPrivateContent = false), open.under(LockScreenFacts.POLICY_UNREADABLE))
        val strict = LockScreenFacts(locked = true, showNotifications = false, allowPrivateContent = false)
        assertEquals("a policy never widens the user's choice", strict, strict.under(0))
    }

    // endregion
}
