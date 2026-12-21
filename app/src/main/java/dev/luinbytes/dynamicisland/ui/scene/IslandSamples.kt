package dev.luinbytes.dynamicisland.ui.scene

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import androidx.core.graphics.createBitmap
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandDetails
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandReply
import dev.luinbytes.dynamicisland.core.IslandSegmentedProgress
import dev.luinbytes.dynamicisland.core.IslandSelectionOrigin
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.sources.DeviceSource
import dev.luinbytes.dynamicisland.sources.mediaOutputParts
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertPolicy
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertToggles
import dev.luinbytes.dynamicisland.sources.device.DeviceReading
import dev.luinbytes.dynamicisland.sources.device.FocusLevel
import dev.luinbytes.dynamicisland.sources.device.RingerMode
import dev.luinbytes.dynamicisland.sources.device.chargingContent
import dev.luinbytes.dynamicisland.sources.device.toAlert
import dev.luinbytes.dynamicisland.sources.media.MediaOutputSwitcher
import dev.luinbytes.dynamicisland.sources.media.OutputKind
import dev.luinbytes.dynamicisland.sources.media.OutputRoute
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission
import dev.luinbytes.dynamicisland.sources.notification.NotificationFacts
import dev.luinbytes.dynamicisland.sources.notification.NotificationImages
import dev.luinbytes.dynamicisland.sources.notification.NotificationButton
import dev.luinbytes.dynamicisland.sources.notification.NotificationCards
import dev.luinbytes.dynamicisland.sources.notification.NotificationParts
import dev.luinbytes.dynamicisland.sources.notification.OtpCode
import dev.luinbytes.dynamicisland.sources.notification.UnreadStack

/** The states the appearance preview can show. */
enum class SampleState(val label: String, /** Shown as on a locked phone, with private content left out. */ val locked: Boolean = false) {
    IDLE("Resting"),
    COMPACT_TIMER("Timer"),
    COMPACT_MEDIA("Music"),
    COMPACT_LIVE("Live update"),
    MULTIPLE("Several"),
    EXPANDED_MEDIA("Music card"),
    EXPANDED_TIMER("Timer card"),
    EXPANDED_CALL("Call card"),
    EXPANDED_LIVE("Delivery card"),

    /** One line, so the pill just widens. */
    ALERT("Pop up"),

    /** A notification with buttons, which drops a card. */
    ALERT_MESSAGE("Message"),

    /** The same notification on a locked phone: who it is from and nothing else. */
    ALERT_LOCKED("Locked", locked = true),
}

/**
 * Sample snapshots for the appearance preview, where the user tunes the Island without having to
 * start real music or a real call. Never published to the engine, apart from the two things the
 * "Try it" buttons on the home screen show: [testPopUp] and [testActivity].
 */
object IslandSamples {
    /**
     * The pop up the "Test pop up" button on the home screen posts. It lives here so the render
     * gallery draws exactly what the button shows.
     */
    fun testPopUp() = IslandAlert(
        id = "app:test-pop-up",
        content = IslandContent(
            template = IslandTemplate.STATUS,
            icon = IslandIcon.Glyph(IslandGlyph.BELL),
            accent = IslandPalette.INFO,
            title = "Test pop up",
            subtitle = "This is how new alerts appear",
        ),
        durationMillis = 4_000L,
        haptic = IslandHaptic.LIGHT,
    )

    /** How long the test activity lasts before it ends itself. */
    const val TEST_ACTIVITY_MS = 60_000L

    /**
     * The activity the "Show a test activity" button on the home screen starts: a ring that runs
     * for a minute, with one button that ends it. It lives here for the same reason as [testPopUp].
     */
    fun testActivity(now: Long = SystemClock.elapsedRealtime()): IslandContent {
        val progress = IslandProgress.Timed(now, now + TEST_ACTIVITY_MS)
        return IslandContent(
            template = IslandTemplate.PROGRESS,
            icon = IslandIcon.Glyph(IslandGlyph.BELL),
            accent = IslandPalette.INFO,
            title = "Test activity",
            subtitle = "Ends by itself in a minute",
            appLabel = "Island",
            accessory = IslandAccessory.Ring(progress),
            progress = progress,
            actions = listOf(IslandAction("end", "End", IslandGlyph.CLOSE)),
            canOpen = true,
        )
    }

    /** A countdown as a clock app runs it. Island has no timers of its own; it shows the ones other apps post. */
    fun timer(now: Long = SystemClock.elapsedRealtime()) = IslandContent(
        template = IslandTemplate.TIMER,
        icon = IslandIcon.Glyph(IslandGlyph.TIMER),
        accent = IslandPalette.TIMER,
        title = "Pasta",
        subtitle = "Running",
        appLabel = "Clock",
        accessory = IslandAccessory.Countdown(now + 8 * 60_000L + 42_000L),
        progress = IslandProgress.Timed(now - 96_000L, now + 8 * 60_000L + 42_000L),
        actions = listOf(
            IslandAction("pause", "Pause", IslandGlyph.PAUSE, IslandActionRole.PRIMARY),
            IslandAction("clear", "Cancel", IslandGlyph.CLOSE),
        ),
        canOpen = true,
    )

    fun media(now: Long = SystemClock.elapsedRealtime()) = IslandContent(
        template = IslandTemplate.MEDIA,
        icon = IslandIcon.Glyph(IslandGlyph.MUSIC),
        accent = IslandPalette.MEDIA,
        title = "Night Drive",
        subtitle = "The Lighthouse Keepers",
        appLabel = "Music",
        accessory = IslandAccessory.Waveform(animating = true),
        progress = IslandProgress.Playback(74_000L, 221_000L, 1f, now, seekable = true),
        actions = listOf(
            IslandAction("previous", "Previous", IslandGlyph.PREVIOUS),
            IslandAction("toggle", "Pause", IslandGlyph.PAUSE, IslandActionRole.PRIMARY),
            IslandAction("next", "Next", IslandGlyph.NEXT),
        ),
        canOpen = true,
    )

    /** The music card with the sound output button, playing on the phone's own speaker. */
    internal fun mediaOutput(now: Long = SystemClock.elapsedRealtime()) =
        mediaOutputParts(media(now), OutputRoute.Phone, MediaOutputSwitcher.Route.DIALOG, volume = null)

    /** The music card while the sound goes to a pair of headphones: their name rides in the camera row. */
    internal fun mediaOnHeadphones(now: Long = SystemClock.elapsedRealtime()) = mediaOutputParts(
        media(now),
        OutputRoute(OutputKind.HEADPHONES, "Pixel Buds Pro"),
        MediaOutputSwitcher.Route.DIALOG,
        volume = null,
    )

    /**
     * The music card while a television or a speaker plays and the phone only steers it. The bars
     * give way to the cast drawing, and that device's volume can be set from the card.
     */
    internal fun mediaCasting(now: Long = SystemClock.elapsedRealtime(), volume: Boolean = true) = mediaOutputParts(
        media(now),
        OutputRoute.Casting,
        MediaOutputSwitcher.Route.DIALOG,
        volume = IslandLevel(12, 20).takeIf { volume },
    )

    /** The flashlight on a phone that lets its brightness be set. */
    internal fun flashlight(level: Int = 27, max: Int = 45) = DeviceSource.torchContent(level, max)

    /**
     * The music card of a player that publishes two buttons of its own, which fills all five
     * places. The pictures here are built in; a real player sends its own.
     */
    fun mediaFiveButtons(now: Long = SystemClock.elapsedRealtime()) = media(now).copy(
        actions = listOf(
            IslandAction("custom:shuffle", "Shuffle", IslandGlyph.REPLAY),
            IslandAction("previous", "Previous", IslandGlyph.PREVIOUS),
            IslandAction("toggle", "Pause", IslandGlyph.PAUSE, IslandActionRole.PRIMARY),
            IslandAction("next", "Next", IslandGlyph.NEXT),
            IslandAction("custom:like", "Like", IslandGlyph.CHECK),
        ),
    )

    /** One button of the player's own: four in the row, with play still on the centre line. */
    fun mediaFourButtons(now: Long = SystemClock.elapsedRealtime()) = media(now).copy(
        actions = mediaFiveButtons(now).actions.drop(1),
    )

    /** An audiobook player with no tracks to skip between: rewind and fast forward take the side places. */
    fun mediaRewind(now: Long = SystemClock.elapsedRealtime()) = media(now).copy(
        title = "Chapter 12",
        subtitle = "The Long Way Home",
        appLabel = "Audiobooks",
        actions = listOf(
            IslandAction("rewind", "Rewind", IslandGlyph.REWIND),
            IslandAction("toggle", "Pause", IslandGlyph.PAUSE, IslandActionRole.PRIMARY),
            IslandAction("forward", "Fast forward", IslandGlyph.FAST_FORWARD),
        ),
    )

    /** The player is waiting for data: the bars ripple in grey and the position stands still. */
    fun mediaBuffering(now: Long = SystemClock.elapsedRealtime()) = media(now).copy(
        accessory = IslandAccessory.Waveform(animating = false, busy = true),
        progress = IslandProgress.Playback(74_000L, 221_000L, 0f, now, seekable = true),
    )

    fun call(now: Long = SystemClock.elapsedRealtime()) = IslandContent(
        template = IslandTemplate.CALL,
        icon = IslandIcon.Glyph(IslandGlyph.PHONE),
        accent = IslandPalette.CALL,
        title = "Sam Rivera",
        subtitle = "Mobile",
        appLabel = "Phone",
        accessory = IslandAccessory.Stopwatch(now - 83_000L),
        actions = listOf(IslandAction("hangup", "End", IslandGlyph.PHONE_END, IslandActionRole.DESTRUCTIVE)),
        canOpen = true,
    )

    fun download() = IslandContent(
        template = IslandTemplate.PROGRESS,
        icon = IslandIcon.Glyph(IslandGlyph.DOWNLOAD),
        accent = IslandPalette.INFO,
        title = "Holiday photos.zip",
        subtitle = "870 MB of 1.4 GB",
        appLabel = "Files",
        accessory = IslandAccessory.Ring(IslandProgress.Fraction(0.62f)),
        progress = IslandProgress.Fraction(0.62f),
    )

    fun chargingAlert() = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.BOLT),
        accent = IslandPalette.CHARGE,
        title = "Charging",
        accessory = IslandAccessory.Label("54%"),
    )

    /**
     * Every pop up the phone itself can raise, by a short name, worded and coloured by the same
     * [DeviceAlertPolicy] the app runs: it is walked through each change once. The render gallery
     * and the shape tests draw these, so what they check is what a phone shows.
     *
     * @param modesEra true for the wording of Android 15 and newer, see [DeviceAlertPolicy]
     */
    internal fun devicePopUps(modesEra: Boolean = false): Map<String, IslandAlert> {
        val policy = DeviceAlertPolicy(modesEra)
        val toggles = DeviceAlertToggles(connectivity = true)
        val out = LinkedHashMap<String, IslandAlert>()
        var clock = 0L
        var reading = DeviceReading(
            batteryPercent = 62,
            powered = false,
            batteryFull = false,
            ringer = RingerMode.RING,
            focus = FocusLevel.OFF,
            charging = false,
            airplaneMode = false,
            powerSave = false,
            wifiOn = true,
            bluetoothOn = false,
        )
        policy.onReading(reading, toggles, clock)
        // Far enough apart that nothing counts as the echo of the change before it.
        fun step(name: String, change: DeviceReading.() -> DeviceReading) {
            clock += 60_000L
            reading = reading.change()
            policy.onReading(reading, toggles, clock).singleOrNull()?.let { out[name] = it.toAlert() }
        }
        step("airplane-on") { copy(airplaneMode = true) }
        step("airplane-off") { copy(airplaneMode = false) }
        step("saver-on") { copy(powerSave = true) }
        step("saver-off") { copy(powerSave = false) }
        step("wifi-off") { copy(wifiOn = false) }
        step("wifi-on") { copy(wifiOn = true) }
        step("bluetooth-on") { copy(bluetoothOn = true) }
        step("bluetooth-off") { copy(bluetoothOn = false) }
        step("focus-on") { copy(focus = FocusLevel.PRIORITY) }
        step("focus-alarms") { copy(focus = FocusLevel.ALARMS) }
        step("focus-silence") { copy(focus = FocusLevel.NONE) }
        step("focus-off") { copy(focus = FocusLevel.OFF) }
        step("ringer-vibrate") { copy(ringer = RingerMode.VIBRATE) }
        step("ringer-silent") { copy(ringer = RingerMode.SILENT) }
        step("ringer-ring") { copy(ringer = RingerMode.RING) }
        step("charging") { copy(powered = true, charging = true) }
        step("unplugged") { copy(powered = false, charging = false) }
        // Plugged in and holding: the banner waits for the battery, then says so.
        step("holding") { copy(powered = true, charging = false) }
        clock += DeviceAlertPolicy.SETTLE_MS
        policy.onSettle(toggles, clock)?.let { out["not-charging"] = it.toAlert() }
        step("unplugged") { copy(powered = false) }
        step("low-battery") { copy(batteryPercent = 15) }
        step("full") { copy(batteryPercent = 100, powered = true, charging = true, batteryFull = true) }
        return out
    }

    /** The card "Keep charging visible" shows on a charging pad, with Android's estimate. */
    fun chargingCard(): IslandContent =
        chargingContent(percent = 62, full = false, charging = true, wireless = true, remainingMs = 43 * 60_000L)

    /** The same card on a phone that is plugged in and holding its charge. */
    fun holdingCard(): IslandContent =
        chargingContent(percent = 80, full = false, charging = false, wireless = false, remainingMs = null)

    /** A food delivery as Android 16 shows a live update: stages, stops on the way and the courier. */
    fun delivery() = IslandContent(
        template = IslandTemplate.PROGRESS,
        icon = IslandIcon.Glyph(IslandGlyph.NAVIGATION),
        accent = DELIVERY,
        title = "On the way",
        subtitle = "Marco is two stops from you",
        appLabel = "Dinner",
        accessory = IslandAccessory.Label("12 min"),
        progress = IslandProgress.Fraction(0.58f),
        canOpen = true,
        details = IslandDetails(
            segmentedProgress = IslandSegmentedProgress(
                segments = listOf(
                    IslandSegmentedProgress.Segment(30, DELIVERY),
                    IslandSegmentedProgress.Segment(45, DELIVERY),
                    IslandSegmentedProgress.Segment(25, IslandPalette.CHARGE),
                ),
                points = listOf(
                    IslandSegmentedProgress.Point(30, IslandPalette.WHITE),
                    IslandSegmentedProgress.Point(75, IslandPalette.WHITE),
                ),
                progress = 58,
                trackerIcon = courier,
            ),
        ),
    )

    /** A message with its two buttons, as it pops up when it arrives. */
    fun message() = IslandContent(
        template = IslandTemplate.MESSAGE,
        icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
        accent = IslandPalette.INFO,
        title = "Priya Raman",
        subtitle = "Running ten minutes late, save me a seat",
        appLabel = "Messages",
        actions = listOf(
            IslandAction("reply", "Reply", role = IslandActionRole.PRIMARY),
            IslandAction("read", "Mark as read"),
        ),
        sensitive = true,
        canOpen = true,
        details = IslandDetails(postedAtMillis = System.currentTimeMillis()),
    )

    /**
     * Buttons as another app puts them on its notification, turned into Island buttons by the
     * same code the app runs. Each pair is the app's label and what it says the button does.
     */
    internal fun appButtons(vararg buttons: Pair<String, Int>): List<IslandAction> = buttons.mapIndexed { index, (label, semantic) ->
        NotificationCards.actionOf(NotificationButton(index, label, semantic = semantic), NotificationParts(), null)
    }

    /** A message pop up that can be pulled open to its whole text and the one button its app offers. */
    fun messageWithMarkAsRead(): IslandAlert {
        val glance = message().copy(
            subtitle = "Running ten minutes late, save me a seat near the window if you can and order me a flat white",
            actions = emptyList(),
            sensitive = false,
        )
        return IslandAlert(
            id = "sample:message-read",
            content = glance,
            detail = glance.copy(actions = appButtons("Mark as read" to NotificationButton.SEMANTIC_MARK_AS_READ)),
        )
    }

    /**
     * A text message with a sign in code, as [NotificationCards] builds its pop up: the code
     * beside the camera and Copy under the text, and once pulled open Copy ahead of the app's
     * own button. [copied] is the moment after Copy was pressed.
     */
    fun messageWithCode(copied: Boolean = false): IslandAlert {
        val facts = NotificationFacts(
            key = "sample:code",
            packageName = "com.example.sms",
            title = "22000",
            text = "G-482913 is your Google verification code.",
            visibility = android.app.Notification.VISIBILITY_PUBLIC,
        )
        val parts = NotificationParts(
            otpCode = OtpCode("482913"),
            buttons = listOf(NotificationButton(0, "Mark as read", semantic = NotificationButton.SEMANTIC_MARK_AS_READ)),
        )
        val built = NotificationCards.popUp(facts, parts, "Messages", null)
        val glance = built.copy(
            icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
            accent = IslandPalette.INFO,
            details = built.details?.copy(appIcon = null, postedAtMillis = System.currentTimeMillis()),
        )
        val detail = NotificationCards.popUpDetail(glance, parts)
        return IslandAlert(
            id = "sample:message-code",
            content = if (copied) NotificationCards.copied(glance) else glance,
            detail = if (copied) detail?.let(NotificationCards::copied) else detail,
        )
    }

    /**
     * A message pop up pulled open with ready answers under its text, as [NotificationCards]
     * builds it: the answers in [suggestions], the app's Reply button where it takes typed text
     * ([freeForm]) and its Mark as read button.
     */
    fun messageWithReplies(
        vararg suggestions: String = arrayOf("On my way", "Sounds good", "Can't talk now"),
        freeForm: Boolean = true,
        text: String = "Running ten minutes late, save me a seat",
    ): IslandAlert {
        val glance = message().copy(subtitle = text, actions = emptyList(), sensitive = false)
        val buttons = listOfNotNull(
            IslandAction("action:0", "Reply", IslandGlyph.REPLY).takeIf { freeForm },
            NotificationCards.actionOf(
                NotificationButton(1, "Mark as read", semantic = NotificationButton.SEMANTIC_MARK_AS_READ), NotificationParts(), null,
            ).takeIf { freeForm },
        )
        return IslandAlert(
            id = "sample:message-replies",
            content = glance,
            detail = glance.copy(
                actions = buttons,
                reply = IslandReply(actionId = "action:0", freeForm = freeForm, suggestions = suggestions.toList()),
            ),
        )
    }

    /**
     * A message pop up whose app takes a typed answer, pulled open. With [IslandSnapshot.composing]
     * set its buttons give their row to the reply field. [hint] is what the app wants shown in
     * the empty field, and [editFirst] marks its ready answers as ones to change before sending.
     */
    fun messageToAnswer(
        vararg suggestions: String = arrayOf("On my way", "Sounds good"),
        hint: String? = "Text message",
        editFirst: Boolean = false,
        text: String = "Running ten minutes late, save me a seat",
    ): IslandAlert {
        val base = messageWithReplies(*suggestions, text = text)
        return base.copy(
            id = "sample:message-answer",
            detail = base.detail?.let { detail ->
                detail.copy(reply = detail.reply?.copy(hint = hint, editBeforeSend = editFirst))
            },
        )
    }

    /** A mail pop up whose app offers three buttons and says what each one does. */
    fun mailWithThreeButtons(): IslandAlert {
        val glance = IslandContent(
            template = IslandTemplate.MESSAGE,
            icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
            accent = IslandPalette.DANGER,
            title = "Lena Fischer",
            subtitle = "Layout draft for tomorrow. I left three comments on the second page",
            appLabel = "Mail",
            canOpen = true,
            details = IslandDetails(postedAtMillis = System.currentTimeMillis()),
        )
        return IslandAlert(
            id = "sample:mail",
            content = glance,
            detail = glance.copy(
                actions = appButtons(
                    "Archive" to NotificationButton.SEMANTIC_ARCHIVE,
                    "Delete" to NotificationButton.SEMANTIC_DELETE,
                    "Mark as read" to NotificationButton.SEMANTIC_MARK_AS_READ,
                ),
            ),
        )
    }

    /**
     * A download whose three buttons show the three looks a button has: Pause was just pressed
     * and waits for its app (see [BUTTON_STATES_PENDING]), Cancel is as usual, Open cannot be
     * pressed yet.
     */
    fun downloadWithButtonStates(): IslandContent {
        val buttons = appButtons("Pause" to NotificationButton.SEMANTIC_PAUSE, "Cancel" to NotificationButton.SEMANTIC_NONE, "Open" to NotificationButton.SEMANTIC_NONE)
        return download().copy(actions = buttons.mapIndexed { index, action -> if (index == 2) action.copy(enabled = false) else action })
    }

    /**
     * What a clock app's notification becomes while it is going off, built by the same code the
     * app runs. Each button is the clock's label and what it says the button does.
     */
    private fun goingOff(title: String, text: String, chronometerBase: Long?, vararg buttons: Pair<String, Int>): IslandContent {
        val decision = NotificationAdmission.decide(
            NotificationFacts(
                key = "sample",
                packageName = "com.example.clock",
                isOngoing = true,
                category = "alarm",
                title = title,
                text = text,
                importance = NotificationFacts.IMPORTANCE_HIGH,
                hasFullScreenIntent = true,
                showChronometer = chronometerBase != null,
                chronometerCountDown = chronometerBase != null,
                whenMillis = if (chronometerBase != null) 1L else 0L,
                visibility = android.app.Notification.VISIBILITY_PUBLIC,
            ),
            dev.luinbytes.dynamicisland.core.IslandSettings(),
            isNewPost = true,
            ownPackage = "",
        ) as NotificationAdmission.Decision.Activity
        val parts = NotificationParts(
            buttons = buttons.mapIndexed { index, (label, semantic) -> NotificationButton(index, label, semantic = semantic) },
        )
        val facts = NotificationFacts(
            key = "sample",
            packageName = "com.example.clock",
            title = title,
            text = text,
            showChronometer = chronometerBase != null,
            chronometerCountDown = chronometerBase != null,
            whenMillis = if (chronometerBase != null) 1L else 0L,
            visibility = android.app.Notification.VISIBILITY_PUBLIC,
        )
        val card = NotificationCards.activity(decision, facts, parts, "Clock", NotificationImages(), chronometerBase)
        // The clock app's own small icon stands here on a phone.
        val clockIcon = IslandIcon.Glyph(IslandGlyph.TIMER)
        return card.copy(icon = clockIcon, details = card.details?.copy(appIcon = clockIcon))
    }

    /** An alarm that is going off. This clock says which of its buttons stops it, so that one is filled. */
    fun alarmRinging(): IslandContent = goingOff(
        "Wake up",
        "07:00",
        null,
        "Snooze" to NotificationButton.SEMANTIC_NONE,
        "Stop" to NotificationButton.SEMANTIC_STOP,
    )

    /** A clock app's timer that ran out a moment ago. This clock says nothing about its buttons, so both look alike. */
    fun clockTimerFinished(now: Long = SystemClock.elapsedRealtime()): IslandContent = goingOff(
        "Pasta",
        "Timer finished",
        now - 12_000L,
        "Add 1 min" to NotificationButton.SEMANTIC_NONE,
        "Stop" to NotificationButton.SEMANTIC_NONE,
    )

    /**
     * An answered call whose phone app puts its own buttons beside the one that ends it, built
     * by the same code the app runs. Each label is the phone app's own word.
     */
    fun callWithControls(now: Long = SystemClock.elapsedRealtime(), vararg labels: String = arrayOf("Speaker", "Mute")): IslandContent {
        val buttons = (labels.toList() + "End call").mapIndexed { index, label ->
            NotificationButton(index, label, NotificationCards.guessCallRole(label))
        }
        return NotificationCards.activity(
            NotificationAdmission.Decision.Activity(IslandSourceKind.CALL, IslandTemplate.CALL),
            NotificationFacts(key = "sample", packageName = "com.example.phone", isOngoing = true, category = "call", title = "Sam Rivera", text = "Mobile", hasContentIntent = true),
            NotificationParts(buttons = buttons),
            "Phone",
            NotificationImages(),
            now - 83_000L,
        )
    }

    /** The phone's screen recorder while it records, as its notification is recognised and drawn. */
    fun screenRecording(now: Long = SystemClock.elapsedRealtime(), stop: Boolean = true): IslandContent {
        val facts = NotificationFacts(
            key = "sample",
            packageName = NotificationAdmission.SYSTEM_UI,
            channelId = NotificationAdmission.RECORDER_CHANNEL,
            isOngoing = true,
            title = "Recording screen",
            showChronometer = true,
            whenMillis = 1L,
        )
        val decision = NotificationAdmission.decide(
            facts,
            dev.luinbytes.dynamicisland.core.IslandSettings(),
            isNewPost = true,
            ownPackage = "",
        ) as NotificationAdmission.Decision.Activity
        val parts = NotificationParts(buttons = if (stop) listOf(NotificationButton(0, "Stop")) else emptyList())
        return NotificationCards.activity(decision, facts, parts, "System UI", NotificationImages(), now - 47_000L)
    }

    /** The pop up for something that is going off: it stays until it is dealt with. */
    fun goingOffAlert(content: IslandContent): IslandAlert = IslandAlert(
        id = "sample:going-off",
        content = content,
        haptic = IslandHaptic.NONE,
        sourceId = GOING_OFF_SOURCE,
        urgent = true,
        untilDismissed = true,
    )

    /** The activity behind [goingOffAlert] in a sample snapshot. */
    const val GOING_OFF_SOURCE = "case:0"

    /** The glance the Island opens to when a running activity reaches a new stage: the activity without its buttons. */
    fun updateAlert(content: IslandContent): IslandAlert = IslandAlert(
        id = "sample:update",
        content = content.copy(actions = emptyList()),
        durationMillis = 4_500L,
        haptic = IslandHaptic.NONE,
        sourceId = GOING_OFF_SOURCE,
    )

    /** A ride that has just arrived: one line and what the app calls critical. */
    fun rideArrived() = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.NAVIGATION),
        accent = IslandPalette.INFO,
        title = "Your ride is here",
        appLabel = "Rides",
        accessory = IslandAccessory.Label("Gate 4"),
        sensitive = true,
        canOpen = true,
    )

    /** The ID of the button that is waiting in [downloadWithButtonStates]. */
    const val BUTTON_STATES_PENDING = "action:0"

    private const val DELIVERY: Int = 0xFFFF8A3D.toInt()

    /** The courier that rides along the delivery bar: a white disc with a dot in the delivery colour. */
    private val courier: Bitmap by lazy {
        val size = 64
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = IslandPalette.WHITE
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.color = DELIVERY
        canvas.drawCircle(size / 2f, size / 2f, size * 0.24f, paint)
        bitmap
    }

    /**
     * The unread stack after [names] went by unread, the first the most recent, built by the
     * code the app runs from the pop ups those messages had. The first has a contact photo
     * where [photo] is set; the rest are a letter on a colour. [private] marks every
     * conversation as one the lock screen hides the words of.
     */
    internal fun unreadStack(
        vararg names: String = arrayOf("Mia", "Jordan", "Sam"),
        photo: Boolean = false,
        private: Boolean = false,
    ): IslandContent {
        val lines = listOf("Running 5 late, order me one?", "Sent you the photos", "are we still on for Friday", "Call me back", "Haha yes")
        val stack = UnreadStack()
        names.reversed().forEachIndexed { index, name ->
            val facts = NotificationFacts(
                key = "sample:unread:$name",
                packageName = "com.example.chat",
                title = name,
                text = lines[(names.size - 1 - index) % lines.size],
                category = Notification.CATEGORY_MESSAGE,
                visibility = if (private) Notification.VISIBILITY_PRIVATE else Notification.VISIBILITY_PUBLIC,
            )
            val face = if (photo && index == names.size - 1) unreadPhoto else null
            val built = NotificationCards.popUp(facts, NotificationParts(), "Chat", face)
            // No such app is installed, so its logo is one of the Island's own drawings.
            val logo = IslandIcon.Glyph(if (index % 2 == 0) IslandGlyph.SEND else IslandGlyph.MESSAGE)
            val said = built.copy(icon = if (face == null) logo else built.icon, details = built.details?.copy(appIcon = logo))
            stack.add(facts.key, facts.packageName, facts, said)
        }
        return stack.content()!!
    }

    /** A contact photo for the unread stack: two soft shapes, nobody real. */
    private val unreadPhoto: Bitmap by lazy {
        val size = 96
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFF3A5A8C.toInt()
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.color = 0xFFFFC9A8.toInt()
        canvas.drawCircle(size / 2f, size * 0.4f, size * 0.2f, paint)
        canvas.drawCircle(size / 2f, size * 1.02f, size * 0.38f, paint)
        bitmap
    }

    /**
     * [stack] as the engine places it: riding on the far side of the pill of [beside], or in a
     * pill of its own when there is nothing beside it. [expanded] opens the stack's card.
     */
    internal fun withUnread(stack: IslandContent, beside: IslandContent? = null, expanded: Boolean = false): IslandSnapshot {
        val unread = source("sample:unread", IslandSourceKind.UNREAD, stack)
        val live = beside?.let { source("sample:live", IslandSourceKind.MEDIA, it) }
        val selected = if (expanded || live == null) unread else live
        return IslandSnapshot(
            version = 1L,
            policyVersion = IslandStateEngine.POLICY_VERSION,
            sourcesById = listOfNotNull(live, unread).associateBy { it.id },
            visibleIds = listOfNotNull(selected, live.takeIf { expanded && it != null }).map { it.id },
            selectedId = selected.id,
            selectionOrigin = IslandSelectionOrigin.AUTOMATIC,
            presentation = when {
                expanded -> IslandPresentation.EXPANDED
                else -> IslandPresentation.COMPACT
            },
            expandedSourceId = unread.id.takeIf { expanded },
            alert = null,
            queuedCount = 0,
            unreadId = unread.id.takeIf { !expanded && live != null },
        )
    }

    fun snapshot(state: SampleState, now: Long = SystemClock.elapsedRealtime()): IslandSnapshot {
        val timer = source("sample:timer", IslandSourceKind.TIMER, timer(now))
        val media = source("sample:media", IslandSourceKind.MEDIA, media(now))
        val call = source("sample:call", IslandSourceKind.CALL, call(now))
        val download = source("sample:download", IslandSourceKind.PROGRESS, download())
        val delivery = source("sample:delivery", IslandSourceKind.LIVE_UPDATE, delivery())

        fun build(
            presentation: IslandPresentation,
            visible: List<IslandSource>,
            expanded: Boolean = false,
            alert: IslandAlert? = null,
        ) = IslandSnapshot(
            version = state.ordinal.toLong() + 1L,
            policyVersion = IslandStateEngine.POLICY_VERSION,
            sourcesById = visible.associateBy { it.id },
            visibleIds = visible.map { it.id },
            selectedId = visible.firstOrNull()?.id,
            selectionOrigin = IslandSelectionOrigin.AUTOMATIC,
            presentation = presentation,
            expandedSourceId = if (expanded) visible.firstOrNull()?.id else null,
            alert = alert,
            queuedCount = 0,
        )

        return when (state) {
            SampleState.IDLE -> build(IslandPresentation.IDLE, emptyList())
            SampleState.COMPACT_TIMER -> build(IslandPresentation.COMPACT, listOf(timer))
            SampleState.COMPACT_MEDIA -> build(IslandPresentation.COMPACT, listOf(media))
            SampleState.COMPACT_LIVE -> build(IslandPresentation.COMPACT, listOf(delivery))
            SampleState.MULTIPLE -> build(IslandPresentation.MULTIPLE, listOf(media, timer, download))
            SampleState.EXPANDED_MEDIA -> build(IslandPresentation.EXPANDED, listOf(media), expanded = true)
            SampleState.EXPANDED_TIMER -> build(IslandPresentation.EXPANDED, listOf(timer), expanded = true)
            SampleState.EXPANDED_CALL -> build(IslandPresentation.EXPANDED, listOf(call), expanded = true)
            SampleState.EXPANDED_LIVE -> build(IslandPresentation.EXPANDED, listOf(delivery), expanded = true)
            SampleState.ALERT -> build(
                IslandPresentation.ALERT,
                listOf(media),
                alert = IslandAlert("sample:alert", chargingAlert()),
            )
            SampleState.ALERT_MESSAGE, SampleState.ALERT_LOCKED -> build(
                IslandPresentation.ALERT,
                listOf(media),
                alert = IslandAlert("sample:message", message()),
            )
        }
    }

    private fun source(id: String, kind: IslandSourceKind, content: IslandContent) = IslandSource(
        id = id,
        kind = kind,
        lifecycle = IslandLifecycle.ACTIVE,
        revision = 1L,
        publisherId = "dev.luinbytes.dynamicisland.sample",
        startedAtMillis = 0L,
        updatedAtMillis = 0L,
        content = content,
    )
}
