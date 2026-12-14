package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertIgnored(decide(ongoing { copy(showWhen = true, whenMillis = 1_000L) }))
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
    fun pausedAlarmCategoryNotificationIsNotLive() {
        assertIgnored(decide(ongoing { copy(category = Notification.CATEGORY_ALARM) }))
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
}
