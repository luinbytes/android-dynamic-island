package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.sources.calendar.CalendarEvent
import dev.luinbytes.dynamicisland.sources.calendar.MeetingLink
import dev.luinbytes.dynamicisland.sources.calendar.MeetingService
import dev.luinbytes.dynamicisland.sources.calendar.NextUp
import dev.luinbytes.dynamicisland.sources.media.SongPeek
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders every sample state on every kind of cutout to PNG, for looking at rather than for
 * asserting on. Off by default; run with `-Pisland.gallery` and open `build/island-gallery`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class IslandSceneGalleryTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private class Shot(
        val name: String,
        val snapshot: IslandSnapshot,
        val settings: IslandSettings = IslandSettings(),
        val locked: Boolean = false,
        val fontScale: Float = 1f,
        /** A camera or the microphone is in use: Android's own dot is drawn where a Pixel puts it. */
        val sensorsInUse: Boolean = false,
    )

    /** The pop up for headphones that connected, as the policy words it, with or without a battery level. */
    private fun headset(name: String, percent: Int?): IslandAlert {
        val policy = dev.luinbytes.dynamicisland.sources.device.DeviceAlertPolicy()
        val toggles = dev.luinbytes.dynamicisland.sources.device.DeviceAlertToggles()
        val kind = dev.luinbytes.dynamicisland.sources.device.AudioOutputKind.HEADPHONES
        val connected = policy.onAudioOutput(name, kind, connected = true, toggles = toggles, nowMs = 0L)!!
        val shown = if (percent == null) connected else policy.onAccessoryBattery(name, percent, toggles, 500L)!!
        return dev.luinbytes.dynamicisland.sources.DeviceSource.spokenAlert(shown)
    }

    /** Camera and microphone in use, and the headphone battery level. */
    private fun indicatorAndBattery(): List<Shot> {
        fun card(name: String, content: dev.luinbytes.dynamicisland.core.IslandContent) =
            Shot(name, Cases.snapshot(IslandPresentation.EXPANDED, listOf(content)), sensorsInUse = true)
        fun popUp(name: String, alert: IslandAlert, fontScale: Float = 1f) =
            Shot(name, Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = alert), fontScale = fontScale)
        return listOf(
            card("o0-dot-call-card", IslandSamples.call()),
            card("o1-dot-music-card-headphones", IslandSamples.mediaOnHeadphones()),
            card("o2-dot-timer-card", IslandSamples.timer()),
            card("o3-dot-download-card", IslandSamples.download()),
            Shot("o4-dot-pill-unmoved", Cases.snapshot(IslandPresentation.COMPACT, listOf(IslandSamples.timer())), sensorsInUse = true),
            Shot("o5-dot-pop-up-opened", opened, sensorsInUse = true),
            popUp("o6-headphones-connected", headset("Pixel Buds", null)),
            popUp("o7-headphones-battery", headset("Pixel Buds", 82)),
            popUp("o8-headphones-battery-full", headset("Pixel Buds Pro", 100)),
            popUp("o9-headphones-battery-long-name-large", headset("Bose QuietComfort Ultra Earbuds", 82), fontScale = 1.15f),
        )
    }

    /** Design standup at 10:30, as Next up shows it 8 minutes before, or a minute after it started. */
    private fun nextUp(
        phase: NextUp.Phase = NextUp.Phase.SOON,
        title: String = "Design standup",
        link: Boolean = true,
        place: String? = null,
        sensitive: Boolean = false,
    ): IslandContent {
        val minute = 60_000L
        val begin = 1_800_000_000_000L
        val meet = MeetingLink("https://meet.google.com/abc-defg-hij", MeetingService.MEET).takeIf { link }
        val event = CalendarEvent(7L, 1L, begin, begin + 15 * minute, title, place, meet)
        val now = if (phase == NextUp.Phase.SOON) begin - 8 * minute else begin + minute
        return NextUp.content(NextUp.Shown(event, phase), now, { "10:${30 + (it - begin) / minute}" }, sensitive)
    }

    /** The unread stack: its faces beside music and on their own, its card, and the lock screen. */
    private fun unread(): List<Shot> {
        val three = IslandSamples.unreadStack(photo = true)
        val five = IslandSamples.unreadStack("Mia", "Jordan", "Sam", "Alex", "Robin", photo = true)
        val one = IslandSamples.unreadStack("Mia")
        val private = IslandSamples.unreadStack(private = true)
        return listOf(
            Shot("k0-unread-beside-music", IslandSamples.withUnread(three, beside = IslandSamples.media())),
            Shot("k1-unread-beside-music-more", IslandSamples.withUnread(five, beside = IslandSamples.media())),
            Shot("k2-unread-beside-timer", IslandSamples.withUnread(three, beside = IslandSamples.timer())),
            Shot("k3-unread-own-pill", IslandSamples.withUnread(three)),
            Shot("k4-unread-own-pill-one", IslandSamples.withUnread(one)),
            Shot("k5-unread-card", IslandSamples.withUnread(five, expanded = true)),
            Shot("k6-unread-card-one", IslandSamples.withUnread(one, expanded = true)),
            Shot("k7-unread-locked-private", IslandSamples.withUnread(private, beside = IslandSamples.media()), locked = true),
            Shot("k8-unread-locked-card", IslandSamples.withUnread(private, expanded = true), locked = true),
            Shot("k9-unread-large-text-card", IslandSamples.withUnread(five, expanded = true), fontScale = 1.15f),
            Shot("k10-unread-large-text-pill", IslandSamples.withUnread(five, beside = IslandSamples.media()), fontScale = 1.5f),
            Shot("k11-unread-still", IslandSamples.withUnread(three, beside = IslandSamples.media()), IslandSettings(motion = IslandMotion.STILL)),
        )
    }

    private var display by mutableStateOf(DevicePresets.centerHole)
    private var shot by mutableStateOf(Shot("idle", IslandSamples.snapshot(SampleState.IDLE)))
    private var generation by mutableStateOf(0)

    private val presets = linkedMapOf(
        "centerHole" to DevicePresets.centerHole,
        "pixel9ProXl" to DevicePresets.pixel9ProXl,
        "centerHoleCoarse" to DevicePresets.centerHoleCoarse,
        "smallCenterHole" to DevicePresets.smallCenterHole,
        "centerPill" to DevicePresets.centerPill,
        "leftHole" to DevicePresets.leftHole,
        "rightHole" to DevicePresets.rightHole,
        "rightPill" to DevicePresets.rightPill,
        "teardrop" to DevicePresets.teardrop,
        "wideNotch" to DevicePresets.wideNotch,
        "tallNotch" to DevicePresets.tallNotch,
        "noCutout" to DevicePresets.noCutout,
        "compactPhone" to DevicePresets.compactPhone,
        "foldableInner" to DevicePresets.foldableInner,
        "dualHoles" to DevicePresets.dualHoles,
    )

    private fun samples(): List<Shot> = SampleState.entries.map {
        Shot("a${it.ordinal.toString().padStart(2, '0')}-${it.name.lowercase()}", IslandSamples.snapshot(it), locked = it.locked)
    }

    /** A message pop up after it was pulled open. */
    private val opened = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.messageAlertWithMore).copy(alertOpened = true)

    /** A pop up pulled open to its detail. */
    private fun appButtons(alert: IslandAlert) = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = alert).copy(alertOpened = true)

    /** The same snapshot with one button of its first activity pressed and waiting for its app. */
    private fun waiting(snapshot: IslandSnapshot, actionId: String) =
        snapshot.copy(pendingActions = setOf(dev.luinbytes.dynamicisland.core.pendingKey("case:0", actionId)))

    /** The same snapshot with the named activities no longer kept up to date by their apps. */
    private fun stale(snapshot: IslandSnapshot, vararg ids: String) = snapshot.copy(
        sourcesById = snapshot.sourcesById.mapValues { (id, source) ->
            if (id in ids) source.copy(lifecycle = dev.luinbytes.dynamicisland.core.IslandLifecycle.STALE) else source
        },
    )

    /** A song with its cover, as the song peek shows it. */
    private val song = IslandSamples.media().copy(
        icon = dev.luinbytes.dynamicisland.core.IslandIcon.Image(Cases.picture(0xFF7C3A8C.toInt(), 0xFFFFD166.toInt())),
        artwork = Cases.picture(0xFF7C3A8C.toInt(), 0xFFFFD166.toInt()),
        title = "Midnight City",
        subtitle = "M83",
    )

    /** A pop up over the activity it belongs to. */
    private fun over(content: dev.luinbytes.dynamicisland.core.IslandContent, alert: IslandAlert) =
        Cases.snapshot(IslandPresentation.ALERT, listOf(content), alert = alert)

    private fun several(vararg contents: dev.luinbytes.dynamicisland.core.IslandContent) =
        Cases.snapshot(IslandPresentation.MULTIPLE, contents.toList())

    private fun extras(): List<Shot> {
        fun card(name: String, content: dev.luinbytes.dynamicisland.core.IslandContent, locked: Boolean = false) =
            Shot(name, Cases.snapshot(IslandPresentation.EXPANDED, listOf(content)), locked = locked)
        fun pill(name: String, content: dev.luinbytes.dynamicisland.core.IslandContent) =
            Shot(name, Cases.snapshot(IslandPresentation.COMPACT, listOf(content)))
        fun device(
            name: String,
            popUp: String,
            settings: IslandSettings = IslandSettings(),
            fontScale: Float = 1f,
            modesEra: Boolean = false,
        ) = Shot(
            name,
            Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.devicePopUps(modesEra).getValue(popUp)),
            settings,
            fontScale = fontScale,
        )
        val next = nextUp()
        val nextPill = Cases.snapshot(IslandPresentation.COMPACT, listOf(next))
        // Do Not Disturb that Island turned on at 14:00 for an hour, 18:30 in.
        fun dnd(endsAt: String): dev.luinbytes.dynamicisland.core.IslandContent {
            val wall = 1_800_000_000_000L
            val session = dev.luinbytes.dynamicisland.sources.device.FocusSession(wall - 1_110_000L, wall + 2_490_000L, seenOn = true)
            return dev.luinbytes.dynamicisland.sources.device.focusContent(session, endsAt, wall, android.os.SystemClock.elapsedRealtime())
        }
        val dndPill = Cases.snapshot(IslandPresentation.COMPACT, listOf(dnd("15:00")))
        return listOf(
            pill("cal0-pill-soon", next),
            pill("cal1-pill-now", nextUp(NextUp.Phase.NOW)),
            card("cal2-card-join", next),
            card("cal3-card-room-no-link", nextUp(link = false, place = "Room 4")),
            pill("cal4-pill-long-title", nextUp(title = "Quarterly planning with the whole design team")),
            Shot("cal5-pill-locked-private", Cases.snapshot(IslandPresentation.COMPACT, listOf(nextUp(sensitive = true))), locked = true),
            card("cal6-card-locked-public", next, locked = true),
            Shot("cal7-pill-still", nextPill, IslandSettings(motion = IslandMotion.STILL)),
            Shot("cal8-bubble-beside-music", several(IslandSamples.media(), next)),
            Shot("cal9-pill-beside-music", several(next, IslandSamples.media())),
            Shot("cal10-card-large-text", Cases.snapshot(IslandPresentation.EXPANDED, listOf(next)), fontScale = 1.15f),
            pill("dnd0-pill", dnd("15:00")),
            card("dnd1-card", dnd("15:00")),
            pill("dnd2-pill-12-hour", dnd("3:00 PM")),
            Shot("dnd3-pill-large-text", dndPill, fontScale = 1.15f),
            Shot("dnd4-pill-still", dndPill, IslandSettings(motion = dev.luinbytes.dynamicisland.core.IslandMotion.STILL)),
            Shot("dnd5-beside-music", Cases.snapshot(IslandPresentation.MULTIPLE, listOf(IslandSamples.media(), dnd("15:00")))),
            card("b0-progress", IslandSamples.download()),
            card("b1-progress-actions", Cases.downloadWithActions),
            card("b2-progress-unknown", Cases.indeterminate),
            card("b3-status", Cases.torch),
            card("b4-status-actions", Cases.torchWithActions),
            card("b5-message", Cases.message),
            card("b6-message-actions", Cases.messageWithActions),
            card("b7-message-locked", Cases.messageWithActions, locked = true),
            card("b8-call-incoming", Cases.incomingCall()),
            card("b8-call-incoming-locked", Cases.incomingCall().copy(sensitive = true), locked = true),
            card("b9-media-artwork", Cases.mediaArtworkNoProgress()),
            card("c0-timer-paused", Cases.pausedTimer),
            Shot("c1-alert-two-lines", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.messageAlert)),
            Shot(
                "c2-several-queued",
                Cases.snapshot(
                    IslandPresentation.MULTIPLE,
                    listOf(IslandSamples.call(), IslandSamples.media(), IslandSamples.download()),
                    queued = 2,
                ),
            ),
            Shot("c3-resting-pill", IslandSamples.snapshot(SampleState.IDLE), IslandSettings(showIdlePill = true)),
            pill("c4-pill-call", IslandSamples.call()),
            pill("c5-pill-ring", IslandSamples.download()),
            pill("c6-pill-label", IslandSamples.chargingAlert()),
            pill("c7-pill-paused", Cases.pausedTimer),
            pill("c8-pill-long-countdown", IslandSamples.timer().copy(accessory = IslandAccessory.Countdown(android.os.SystemClock.elapsedRealtime() + 43_722_000L))),
            pill("c9-pill-spinner", IslandSamples.download().copy(accessory = IslandAccessory.Ring(IslandProgress.Indeterminate))),
            Shot("d0-glow-pill", IslandSamples.snapshot(SampleState.COMPACT_MEDIA), IslandSettings(accentGlow = true)),
            Shot("d1-glow-card", IslandSamples.snapshot(SampleState.EXPANDED_LIVE), IslandSettings(accentGlow = true)),
            Shot("d2-neutral-colours", IslandSamples.snapshot(SampleState.ALERT_MESSAGE), IslandSettings(matchPhoneColours = false)),
            Shot("h0-balanced-timer", IslandSamples.snapshot(SampleState.COMPACT_TIMER)),
            Shot("h1-hugging-timer", IslandSamples.snapshot(SampleState.COMPACT_TIMER), IslandSettings(balancedSides = false)),
            Shot("h2-balanced-wing", IslandSamples.snapshot(SampleState.ALERT)),
            Shot("h3-hugging-wing", IslandSamples.snapshot(SampleState.ALERT), IslandSettings(balancedSides = false)),
            Shot("h4-balanced-several", IslandSamples.snapshot(SampleState.MULTIPLE)),
            Shot("h5-hugging-several", IslandSamples.snapshot(SampleState.MULTIPLE), IslandSettings(balancedSides = false)),
            card("d3-rich-notification", Cases.richNotification()),
            card("d4-rich-locked", Cases.richNotification().copy(sensitive = true), locked = true),
            card("d5-route", Cases.route()),
            card("d6-ride-search", Cases.rideSearch()),
            Shot("d7-alert-rich", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandAlert("case:rich", Cases.richNotification()))),
            Shot("d8-alert-torch", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandAlert("case:torch", Cases.torch))),
            Shot("e0-large-text-media", IslandSamples.snapshot(SampleState.EXPANDED_MEDIA), fontScale = 1.5f),
            Shot("e1-large-text-timer", Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.pausedTimer)), fontScale = 1.5f),
            Shot("e2-large-text-message", Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.messageWithActions)), fontScale = 1.5f),
            Shot("e3-large-text-progress", Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.downloadWithActions)), fontScale = 1.5f),
            Shot("e4-large-text-alert", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.messageAlert), fontScale = 1.5f),
            Shot("e5-large-text-pill", IslandSamples.snapshot(SampleState.COMPACT_TIMER), fontScale = 1.5f),
            Shot("e6-large-text-rich", Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.richNotification())), fontScale = 1.5f),
            Shot("e7-large-text-live", IslandSamples.snapshot(SampleState.EXPANDED_LIVE), fontScale = 1.5f),
            Shot("e8-large-text-wing", IslandSamples.snapshot(SampleState.ALERT), fontScale = 1.5f),
            Shot("e9-large-text-locked", IslandSamples.snapshot(SampleState.ALERT_LOCKED), locked = true, fontScale = 1.5f),
            Shot("f0-small-text-message", IslandSamples.snapshot(SampleState.ALERT_MESSAGE), fontScale = 0.85f),
            Shot("g0-alert-with-more", opened.copy(alertOpened = false)),
            Shot("g1-alert-opened", opened),
            Shot("g2-large-text-alert-opened", opened, fontScale = 1.5f),
            // Exactly what the "Test pop up" button on the home screen posts.
            Shot("i0-test-pop-up", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.testPopUp())),
            Shot("i1-test-pop-up-hugging", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.testPopUp()), IslandSettings(balancedSides = false)),
            Shot("i2-test-pop-up-large-text", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.testPopUp()), fontScale = 1.5f),
            Shot("i3-pop-up-short", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.shortAlert)),
            Shot("i4-pop-up-one-button", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.shortAlertWithButton)),
            Shot("i5-pop-up-glow", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.testPopUp()), IslandSettings(accentGlow = true)),
            // Exactly what the "Show a test activity" button on the home screen starts.
            pill("j0-test-activity-pill", IslandSamples.testActivity()),
            card("j1-test-activity-card", IslandSamples.testActivity()),
            Shot("j2-test-activity-large-text", Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.testActivity())), fontScale = 1.5f),
            // The phone's own pop ups, worded by the policy the app runs.
            device("k0-airplane-on", "airplane-on"),
            device("k1-airplane-off", "airplane-off"),
            device("k2-airplane-large-text", "airplane-on", fontScale = 1.5f),
            device("k3-saver-on", "saver-on"),
            device("k4-wifi-off", "wifi-off"),
            device("k5-bluetooth-on", "bluetooth-on"),
            // The widest wing the phone can raise, at a larger font.
            device("k6-focus-silence", "focus-silence", fontScale = 1.15f),
            device("k7-focus-off", "focus-off"),
            device("k8-mode-on", "focus-on", modesEra = true),
            // One word: the tightest wing there is.
            device("k9-ringer-silent", "ringer-silent"),
            device("l0-ringer-silent-hugging", "ringer-silent", IslandSettings(balancedSides = false)),
            device("l1-ringer-vibrate", "ringer-vibrate"),
            device("l2-not-charging", "not-charging"),
            card("l3-charging-card", IslandSamples.chargingCard()),
            Shot("l4-charging-card-large-text", Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.chargingCard())), fontScale = 1.5f),
            card("l5-holding-card", IslandSamples.holdingCard()),
            pill("l6-charging-pill", IslandSamples.chargingCard()),
            // The other app's own buttons, and a pressed one that waits for its app.
            Shot("p0-message-opened-mark-as-read", appButtons(IslandSamples.messageWithMarkAsRead())),
            Shot("p1-message-opened-large-text", appButtons(IslandSamples.messageWithMarkAsRead()), fontScale = 1.15f),
            Shot("p2-mail-opened-three-buttons", appButtons(IslandSamples.mailWithThreeButtons())),
            Shot("p3-mail-opened-large-text", appButtons(IslandSamples.mailWithThreeButtons()), fontScale = 1.15f),
            Shot("p4-button-states", waiting(Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.downloadWithButtonStates())), IslandSamples.BUTTON_STATES_PENDING)),
            Shot("p5-waiting-wing-button", waiting(Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.torchWithActions)), "off")),
            Shot("p6-waiting-call-button", waiting(Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.incomingCall())), "answer")),
            Shot("p7-waiting-lone-button", waiting(card("", IslandSamples.testActivity()).snapshot, "end")),
            // The buttons a player publishes itself, and the bars while it waits for data.
            card("n0-media-five-buttons", IslandSamples.mediaFiveButtons()),
            card("n1-media-four-buttons", IslandSamples.mediaFourButtons()),
            card("n2-media-rewind", IslandSamples.mediaRewind()),
            Shot("n3-media-five-large-text", Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.mediaFiveButtons())), fontScale = 1.5f),
            pill("n4-pill-buffering", IslandSamples.mediaBuffering()),
            pill("n5-pill-paused-music", IslandSamples.media().copy(accessory = IslandAccessory.Waveform(animating = false))),
            // Something going off: the clock app's own card, which stays until it is dealt with.
            Shot("t0-alarm-ringing", over(IslandSamples.alarmRinging(), IslandSamples.goingOffAlert(IslandSamples.alarmRinging()))),
            Shot("t1-clock-timer-finished", over(IslandSamples.clockTimerFinished(), IslandSamples.goingOffAlert(IslandSamples.clockTimerFinished()))),
            Shot("t2-alarm-large-text", over(IslandSamples.alarmRinging(), IslandSamples.goingOffAlert(IslandSamples.alarmRinging())), fontScale = 1.15f),
            Shot("t3-clock-timer-large-text", over(IslandSamples.clockTimerFinished(), IslandSamples.goingOffAlert(IslandSamples.clockTimerFinished())), fontScale = 1.15f),
            pill("t4-alarm-pill", IslandSamples.alarmRinging()),
            pill("t5-clock-timer-pill", IslandSamples.clockTimerFinished()),
            card("t6-alarm-card", IslandSamples.alarmRinging()),
            Shot("t7-alarm-locked", over(IslandSamples.alarmRinging().copy(sensitive = true), IslandSamples.goingOffAlert(IslandSamples.alarmRinging().copy(sensitive = true))), locked = true),
            // A running activity reached a new stage: the Island opens for a moment, without buttons.
            Shot("u0-update-progress", over(IslandSamples.delivery(), IslandSamples.updateAlert(IslandSamples.delivery()))),
            Shot("u1-update-one-line", over(IslandSamples.rideArrived(), IslandSamples.updateAlert(IslandSamples.rideArrived()))),
            Shot("u2-update-locked", over(IslandSamples.rideArrived(), IslandSamples.updateAlert(IslandSamples.rideArrived())), locked = true),
            Shot("u3-update-download", over(Cases.downloadWithActions, IslandSamples.updateAlert(Cases.downloadWithActions))),
            Shot("u4-update-large-text", over(IslandSamples.delivery(), IslandSamples.updateAlert(IslandSamples.delivery())), fontScale = 1.15f),
            // A new track: the music pill widens for a moment to name it, and settles back.
            Shot("peek0-song", over(song, SongPeek.alert("case:0", song))),
            Shot("peek1-song-no-cover", over(IslandSamples.media(), SongPeek.alert("case:0", IslandSamples.media()))),
            Shot("peek2-song-long-title", over(Cases.mediaArtworkNoProgress(), SongPeek.alert("case:0", Cases.mediaArtworkNoProgress()))),
            Shot("peek3-song-large-text", over(song, SongPeek.alert("case:0", song)), fontScale = 1.15f),
            Shot("peek4-song-hugging", over(song, SongPeek.alert("case:0", song)), IslandSettings(balancedSides = false)),
            pill("peek5-song-settled", song),
            // An activity whose app stopped updating it: dimmed, and nothing written about it.
            Shot("v0-stale-pill", stale(Cases.snapshot(IslandPresentation.COMPACT, listOf(IslandSamples.download())), "case:0")),
            Shot("v1-fresh-pill", Cases.snapshot(IslandPresentation.COMPACT, listOf(IslandSamples.download()))),
            Shot("v2-stale-bubble", stale(Cases.snapshot(IslandPresentation.MULTIPLE, listOf(IslandSamples.media(), IslandSamples.download(), IslandSamples.timer())), "case:1")),
            Shot("v3-stale-card", stale(Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.download())), "case:0")),
            Shot("v4-stale-label-pill", stale(Cases.snapshot(IslandPresentation.COMPACT, listOf(IslandSamples.delivery())), "case:0")),
            Shot("v5-stale-live-card", stale(Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.delivery())), "case:0")),
            // Where the sound goes, the volume of what is cast to, and the flashlight's brightness.
            card("q0-media-output", IslandSamples.mediaOutput()),
            card("q1-media-headphones", IslandSamples.mediaOnHeadphones()),
            card("q2-media-casting", IslandSamples.mediaCasting()),
            card("q3-media-casting-no-volume", IslandSamples.mediaCasting(volume = false)),
            pill("q4-pill-casting", IslandSamples.mediaCasting()),
            card("q5-flashlight-card", IslandSamples.flashlight()),
            Shot("q6-flashlight-large-text", Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.flashlight())), fontScale = 1.5f),
            Shot("q7-casting-large-text", Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.mediaCasting())), fontScale = 1.5f),
            pill("q8-flashlight-pill", IslandSamples.flashlight()),
            card("q9-media-artwork-output", Cases.mediaArtworkNoProgress().copy(output = IslandSamples.mediaOnHeadphones().output, details = IslandSamples.mediaOnHeadphones().details)),
            // The phone app's own call buttons beside Hang up, and the phone's screen recorder.
            card("r0-call-speaker-mute", IslandSamples.callWithControls()),
            card("r1-call-muted", IslandSamples.callWithControls(labels = arrayOf("Speaker", "Unmute"))),
            Shot("r2-call-controls-large-text", Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.callWithControls())), fontScale = 1.15f),
            card("r3-call-controls-photo-long-name", IslandSamples.callWithControls(labels = arrayOf("Keypad", "Hold")).copy(icon = Cases.incomingCall().icon, title = Cases.incomingCall().title)),
            Shot("r4-call-waiting-mute", waiting(Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.callWithControls())), "action:1")),
            pill("r5-recording-pill", IslandSamples.screenRecording()),
            card("r6-recording-card", IslandSamples.screenRecording()),
            Shot("r7-recording-large-text", Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.screenRecording())), fontScale = 1.15f),
            card("r8-recording-no-button", IslandSamples.screenRecording(stop = false)),
            Shot("r9-recording-beside-music", Cases.snapshot(IslandPresentation.MULTIPLE, listOf(IslandSamples.media(), IslandSamples.screenRecording()))),
            // Ready answers under a message that was pulled open.
            Shot("s0-replies-three", appButtons(IslandSamples.messageWithReplies())),
            Shot("s1-replies-one", appButtons(IslandSamples.messageWithReplies("On my way"))),
            Shot("s2-replies-large-text", appButtons(IslandSamples.messageWithReplies()), fontScale = 1.15f),
            Shot("s3-replies-only", appButtons(IslandSamples.messageWithReplies("Yes", "No", "Call me", freeForm = false))),
            Shot(
                "s4-replies-long-text",
                appButtons(
                    IslandSamples.messageWithReplies(
                        text = "Running ten minutes late, save me a seat near the window if you can and order me a flat white. " +
                            "If the queue is long just get whatever is quick and I will sort myself out when I get there, thanks",
                    ),
                ),
            ),
            Shot("s5-replies-locked", appButtons(IslandSamples.messageWithReplies()), locked = true),
            Shot("s6-replies-hugging", appButtons(IslandSamples.messageWithReplies("Yes", "No")), IslandSettings(balancedSides = false)),
            // A message with a one time code: the code beside the camera and Copy, at a glance and pulled open.
            Shot("code0-glance", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.messageWithCode())),
            Shot("code1-opened", appButtons(IslandSamples.messageWithCode())),
            Shot("code2-copied", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.messageWithCode(copied = true))),
            Shot("code3-locked", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.messageWithCode()), locked = true),
            Shot("code4-large-text", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.messageWithCode()), fontScale = 1.15f),
            Shot("code5-hugging", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.messageWithCode()), IslandSettings(balancedSides = false)),
            // The first bubble says what its activity is doing where there is room for it.
            Shot("x0-bubble-countdown", several(IslandSamples.media(), IslandSamples.timer())),
            Shot("x1-bubble-countdown-and-circle", several(IslandSamples.media(), IslandSamples.timer(), IslandSamples.download())),
            Shot("x2-bubble-stopwatch", several(IslandSamples.timer(), IslandSamples.call(), IslandSamples.media())),
            Shot("x3-bubble-label", several(IslandSamples.media(), IslandSamples.delivery().copy(accessory = IslandAccessory.Label("5 min")))),
            Shot("x4-bubble-percent", several(IslandSamples.media(), IslandSamples.download().copy(accessory = IslandAccessory.Label("54%")))),
            Shot("x5-bubble-paused", several(IslandSamples.media(), IslandSamples.timer().copy(accessory = IslandAccessory.Frozen("4:10")))),
            Shot("x6-bubble-long-label-stays-round", several(IslandSamples.media(), IslandSamples.delivery().copy(accessory = IslandAccessory.Label("Gate 12")))),
            Shot("x7-bubble-locked-private", several(IslandSamples.media(), IslandSamples.timer().copy(sensitive = true)), locked = true),
            Shot("x8-bubble-large-text", several(IslandSamples.media(), IslandSamples.timer(), IslandSamples.download()), fontScale = 1.15f),
            Shot("x9-bubble-beside-long-pill", several(IslandSamples.timer(), IslandSamples.call())),
            Shot("y0-bubble-stale", stale(several(IslandSamples.media(), IslandSamples.timer()), "case:1")),
            Shot("y1-bubble-hugging-sides", several(IslandSamples.media(), IslandSamples.timer(), IslandSamples.download()), IslandSettings(balancedSides = false)),
            Shot("y2-bubble-counted-stays-round", Cases.snapshot(IslandPresentation.MULTIPLE, listOf(IslandSamples.media(), IslandSamples.timer()), queued = 2)),
        )
    }

    @Test
    fun renderGallery() {
        assumeTrue("Pass -Pisland.gallery to render the gallery", System.getProperty("island.gallery") == "true")
        val out = File(System.getProperty("island.gallery.dir") ?: "build/island-gallery")
        out.deleteRecursively()
        out.mkdirs()
        val only = System.getProperty("island.gallery.only")?.split(',')?.filter { it.isNotBlank() }.orEmpty()

        compose.mainClock.autoAdvance = false
        compose.setContent {
            key(generation) {
                androidx.compose.foundation.layout.Box {
                    SceneFrame(display, shot.snapshot, shot.settings, RecordingActions(), shot.locked, fontScale = shot.fontScale)
                    // Android draws its dot above everything, the Island included. So does this.
                    val dot = dev.luinbytes.dynamicisland.geometry.IslandGeometry.privacyDot(display)
                    if (dot != null) {
                        androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.matchParentSize()) {
                            drawCircle(androidx.compose.ui.graphics.Color(0xFF3DDC84), 3f * display.density, Offset(dot.centerX, dot.centerY))
                        }
                    }
                }
            }
        }
        val extraPresets = setOf("centerHole", "pixel9ProXl", "centerPill", "leftHole", "rightPill", "teardrop", "wideNotch", "tallNotch", "noCutout", "compactPhone", "foldableInner", "dualHoles")
        for ((key, preset) in presets) {
            if (only.isNotEmpty() && key !in only) continue
            val shots = samples() + if (key in extraPresets) extras() + indicatorAndBattery() + unread() else emptyList()
            for (next in shots) {
                display = if (next.sensorsInUse) dev.luinbytes.dynamicisland.geometry.PrivacyDotTest.indicator(preset) else preset
                shot = next
                generation++
                // Deliver the state change first; the paused clock alone does not.
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(2_400L)
                capture(preset, File(out, "$key--${next.name}.png"))
            }
        }
        if (only.isEmpty() || "motion" in only) renderMotion(out)
        if (only.isEmpty() || "drag" in only) renderDrags(out)
        renderRolls(out, only)
        if (only.isEmpty() || "merge" in only) renderMerge(out)
        renderReply(out, only)
        renderBuds(out, only)
        renderShelf(out, only)
        renderGlance(out, only)
        if (only.isEmpty() || "slim" in only) renderSlim(out)
    }

    /**
     * The screenshot shelf: the picture and "Saved" beside the camera, pulled open with its
     * buttons, locked, beside music, without a picture, and in calm motion.
     * `-Pisland.gallery.only=shelf` renders just these.
     */
    private fun renderShelf(out: File, only: List<String>) {
        val saved = dev.luinbytes.dynamicisland.sources.screenshot.Screenshot(42L, "image/png", 1_234_567L, 0L)
        fun shelf(canDelete: Boolean = true, picture: Bitmap? = Cases.screenshot()) =
            dev.luinbytes.dynamicisland.sources.screenshot.ScreenshotShelf.alert(saved, picture, canDelete)
        val glance = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = shelf())
        val opened = glance.copy(alertOpened = true)
        val music = Cases.snapshot(IslandPresentation.ALERT, listOf(IslandSamples.media()), alert = shelf())
        val shots = listOf(
            Shot("shelf0-glance", glance),
            Shot("shelf1-opened", opened),
            Shot("shelf2-opened-large-text", opened, fontScale = 1.15f),
            Shot("shelf3-locked", glance, locked = true),
            Shot("shelf4-beside-music", music),
            Shot("shelf5-opened-no-delete", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = shelf(canDelete = false)).copy(alertOpened = true)),
            Shot("shelf6-no-picture", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = shelf(picture = null))),
            Shot("shelf7-glance-still", glance, IslandSettings(motion = dev.luinbytes.dynamicisland.core.IslandMotion.STILL)),
            Shot("shelf8-opened-reduced", opened, IslandSettings(motion = dev.luinbytes.dynamicisland.core.IslandMotion.REDUCED)),
            Shot("shelf9-glance-hugging", glance, IslandSettings(balancedSides = false)),
        )
        for (key in listOf("pixel9ProXl", "centerHole", "leftHole", "rightPill", "compactPhone", "wideNotch", "noCutout")) {
            if (only.isNotEmpty() && key !in only && "shelf" !in only) continue
            val preset = presets.getValue(key)
            for (next in shots) {
                display = preset
                shot = next
                generation++
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(2_400L)
                capture(preset, File(out, "$key--${next.name}.png"))
            }
        }
    }

    /**
     * The pull down glance: open with every part, low, without an event, locked with a private
     * event, at large text, still, and with a long event; then pulled out of a camera with no
     * pill drawn, and opening in each Motion. `-Pisland.gallery.only=glance` renders just these.
     */
    private fun renderGlance(out: File, only: List<String>) {
        val phone = IslandGlance.Battery(IslandGlance.Device.PHONE, 82)
        val buds = IslandGlance.Battery(IslandGlance.Device.HEADPHONES, 60)
        val full = IslandGlance(
            "Mon 21 Dec",
            IslandGlance.Event("Standup", "10:30"),
            listOf(phone, buds),
        )
        fun idle(glance: IslandGlance) = Cases.snapshot(IslandPresentation.IDLE, emptyList())
            .copy(glance = glance.source(1L))
        fun open(glance: IslandGlance) = idle(glance).pulledOpen(locked = false)!!
        val still = IslandSettings(motion = IslandMotion.STILL)
        val shots = listOf(
            Shot("glance0-open", open(full)),
            Shot("glance1-open-low", open(full.copy(batteries = listOf(phone.copy(percent = 18), buds.copy(percent = 15))))),
            Shot("glance2-open-no-event", open(full.copy(event = null, batteries = listOf(phone)))),
            Shot(
                "glance3-open-locked-private",
                open(full.copy(event = IslandGlance.Event("Doctor", "16:00", private = true))),
                locked = true,
            ),
            Shot("glance4-open-large-text", open(full), fontScale = 1.15f),
            Shot("glance5-open-still", open(full), still),
            Shot("glance6-open-long-event", open(full.copy(event = IslandGlance.Event("Quarterly planning with the design team", "14:00")))),
            Shot("glance7-open-us-date-12h", open(full.copy(date = "Mon, Dec 21", event = IslandGlance.Event("Standup", "10:30 AM")))),
        )
        for (key in listOf("pixel9ProXl", "centerHole", "leftHole", "rightPill", "compactPhone", "wideNotch", "teardrop", "noCutout")) {
            if (only.isNotEmpty() && key !in only && "glance" !in only) continue
            val preset = presets.getValue(key)
            for (next in shots) {
                display = preset
                shot = next
                generation++
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(2_400L)
                capture(preset, File(out, "$key--${next.name}.png"))
            }
        }
        if (only.isNotEmpty() && "glance" !in only) return
        // Out of a camera with no pill drawn: part way, armed, and let go short of the commit.
        val preset = DevicePresets.pixel9ProXl
        fun dp(value: Float) = value * preset.density
        display = preset
        for ((name, stops) in listOf("pull" to listOf(16f, 40f, 90f), "short" to listOf(14f))) {
            shot = Shot("glance-drag-$name", idle(full))
            generation++
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_400L)
            val start = IslandLayouts.home(preset, IslandSettings()).pill.let { Offset(it.centerX, it.centerY) }
            compose.onRoot().performTouchInput { down(start) }
            for (dy in stops) {
                compose.onRoot().performTouchInput { moveTo(start + Offset(0f, dp(dy))) }
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(400L)
                capture(preset, File(out, "glance--drag-$name-${dy.toInt()}.png"))
            }
            compose.onRoot().performTouchInput { up() }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(160L)
            capture(preset, File(out, "glance--drag-$name-released-160.png"))
            compose.mainClock.advanceTimeBy(1_500L)
            capture(preset, File(out, "glance--drag-$name-released.png"))
        }
        // Opening and closing from nothing at all, in each Motion.
        for (motion in IslandMotion.entries) {
            val settings = IslandSettings(motion = motion)
            shot = Shot("glance-motion", idle(full), settings)
            generation++
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(1_000L)
            for ((step, snapshot) in listOf("open" to open(full), "close" to idle(full))) {
                shot = Shot("glance-motion", snapshot, settings)
                compose.waitForIdle()
                var elapsed = 0L
                for (at in listOf(48L, 120L, 240L, 560L)) {
                    compose.mainClock.advanceTimeBy(at - elapsed)
                    elapsed = at
                    capture(preset, File(out, "glance--motion-${motion.name.lowercase()}-$step-${at.toString().padStart(3, '0')}.png"))
                }
                compose.mainClock.advanceTimeBy(1_500L)
            }
        }
    }

    /**
     * The headphone pop up with its battery: shut and pulled open, low, at large text, and half
     * way through a new level arriving. `-Pisland.gallery.only=buds` renders just these.
     */
    private fun renderBuds(out: File, only: List<String>) {
        fun shut(name: String, percent: Int) = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = headset(name, percent))
        fun open(name: String, percent: Int) = shut(name, percent).copy(alertOpened = true)
        val still = IslandSettings(motion = IslandMotion.STILL)
        val shots = listOf(
            Shot("buds0-pill", shut("Pixel Buds Pro", 80)),
            Shot("buds1-pill-low", shut("Pixel Buds Pro", 15)),
            Shot("buds2-open", open("Pixel Buds Pro", 80)),
            Shot("buds3-open-low", open("Pixel Buds Pro", 15)),
            Shot("buds4-pill-large-text", shut("Bose QuietComfort Ultra Earbuds", 82), fontScale = 1.15f),
            Shot("buds5-open-large-text", open("Bose QuietComfort Ultra Earbuds", 82), fontScale = 1.15f),
            Shot("buds6-open-hugging", open("Pixel Buds Pro", 80), IslandSettings(balancedSides = false)),
            Shot("buds7-pill-still", shut("Pixel Buds Pro", 15), still),
        )
        // A new level while the pop up is up, part way: shut, and pulled open.
        val updates = listOf(
            Triple("buds8-update-pill", shut("Pixel Buds Pro", 80), shut("Pixel Buds Pro", 40)),
            Triple("buds9-update-open", open("Pixel Buds Pro", 80), open("Pixel Buds Pro", 40)),
        )
        for (key in listOf("pixel9ProXl", "centerHole", "leftHole", "rightPill", "compactPhone", "wideNotch", "noCutout")) {
            if (only.isNotEmpty() && key !in only && "buds" !in only) continue
            val preset = presets.getValue(key)
            for (next in shots) {
                display = preset
                shot = next
                generation++
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(2_400L)
                capture(preset, File(out, "$key--${next.name}.png"))
            }
            for ((name, from, to) in updates) {
                display = preset
                shot = Shot(name, from)
                generation++
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(2_400L)
                shot = Shot(name, to)
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(120L)
                capture(preset, File(out, "$key--$name-mid.png"))
                compose.mainClock.advanceTimeBy(2_400L)
                capture(preset, File(out, "$key--$name-done.png"))
            }
        }
    }

    /**
     * The slim upright capsule beside the camera of a phone turned on its side, which no
     * portrait preset shows: with a ring, with the dot, with artwork, dimmed, and holding the
     * icon of a pop up. The frame is the camera end of the turned display.
     * `-Pisland.gallery.only=slim` renders just these.
     */
    private fun renderSlim(out: File) {
        val slim = IslandSettings(landscapeMode = dev.luinbytes.dynamicisland.core.LandscapeMode.SLIM)
        fun pill(content: dev.luinbytes.dynamicisland.core.IslandContent) = Cases.snapshot(IslandPresentation.COMPACT, listOf(content))
        val shots = listOf(
            Shot("slim0-timer-ring", pill(IslandSamples.timer()), slim),
            Shot("slim1-music-dot", IslandSamples.snapshot(SampleState.COMPACT_MEDIA), slim),
            Shot("slim2-download-ring", pill(IslandSamples.download()), slim),
            Shot("slim3-call-dot", pill(IslandSamples.call()), slim),
            Shot("slim4-pop-up-over-music", over(IslandSamples.media(), Cases.messageAlert), slim),
            Shot("slim5-pop-up-alone", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.messageAlert), slim),
            Shot("slim6-card-asked-for", Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.timer())), slim),
            Shot("slim7-stale", stale(pill(IslandSamples.download()), "case:0"), slim),
            Shot("slim8-glow", pill(IslandSamples.timer()), slim.copy(accentGlow = true)),
            Shot("slim9-large-text", pill(IslandSamples.timer()), slim, fontScale = 1.5f),
            Shot("slim10-several", several(IslandSamples.media(), IslandSamples.timer(), IslandSamples.download()), slim),
            Shot("slim11-locked-private", pill(IslandSamples.timer().copy(sensitive = true)), slim, locked = true),
            Shot("slim12-idle", IslandSamples.snapshot(SampleState.IDLE), slim.copy(showIdlePill = true)),
        )
        for (key in listOf("pixel9ProXl", "centerHole", "centerHoleCoarse", "smallCenterHole", "compactPhone", "leftHole", "wideNotch")) {
            val preset = DevicePresets.landscape(presets.getValue(key))
            for (next in shots) {
                display = preset
                shot = next
                generation++
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(2_400L)
                capture(preset, File(out, "$key--${next.name}.png"))
            }
        }
    }

    /**
     * The reply field of a pulled open message: empty, with an answer typed into it, and with
     * more typed than fits. What is typed lives in the composition, so no snapshot can carry
     * it: the words are typed here, the way a keyboard would. `-Pisland.gallery.only=reply`
     * renders just these.
     */
    private fun renderReply(out: File, only: List<String>) {
        fun typing(alert: IslandAlert) = appButtons(alert).copy(composing = true)
        class Typed(val name: String, val snapshot: IslandSnapshot, val text: String = "", val fontScale: Float = 1f, val settings: IslandSettings = IslandSettings())
        val shots = listOf(
            Typed("z0-reply-buttons-before", appButtons(IslandSamples.messageToAnswer())),
            Typed("z1-reply-field-empty", typing(IslandSamples.messageToAnswer())),
            Typed("z2-reply-field-text", typing(IslandSamples.messageToAnswer()), "Saved you one by the window"),
            Typed("z3-reply-field-large-text", typing(IslandSamples.messageToAnswer()), "Saved you one", fontScale = 1.15f),
            Typed("z4-reply-field-no-answers", typing(IslandSamples.messageToAnswer(suggestions = emptyArray(), hint = null))),
            Typed("z5-reply-field-long", typing(IslandSamples.messageToAnswer()), "Saved you one by the window, the queue is short so I will order for both of us now"),
            Typed("z6-reply-field-hugging", typing(IslandSamples.messageToAnswer()), "On my way", settings = IslandSettings(balancedSides = false)),
            Typed("z7-reply-field-neutral-colours", typing(IslandSamples.messageToAnswer()), "On my way", settings = IslandSettings(matchPhoneColours = false)),
            Typed("z8-reply-field-empty-large-text", typing(IslandSamples.messageToAnswer()), fontScale = 1.15f),
        )
        for (key in listOf("pixel9ProXl", "centerHole", "leftHole", "rightPill", "compactPhone", "wideNotch", "foldableInner", "noCutout")) {
            if (only.isNotEmpty() && key !in only && "reply" !in only) continue
            val preset = presets.getValue(key)
            for (next in shots) {
                display = preset
                shot = Shot(next.name, next.snapshot, next.settings, fontScale = next.fontScale)
                generation++
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(2_400L)
                if (next.text.isNotEmpty()) {
                    compose.onNodeWithTag(REPLY_FIELD_TAG, useUnmergedTree = true).performTextInput(next.text)
                    compose.waitForIdle()
                    compose.mainClock.advanceTimeBy(400L)
                }
                capture(preset, File(out, "$key--${next.name}.png"))
            }
        }
    }

    /**
     * A bubble on its way out of the pill and back into it, which no settled state shows. The
     * same frames with the joint switched off sit beside them, to compare.
     */
    private fun renderMerge(out: File) {
        val alone = Cases.snapshot(IslandPresentation.COMPACT, listOf(IslandSamples.media()))
        val joinedBy = several(IslandSamples.media(), IslandSamples.timer(), IslandSamples.download())
        for ((key, preset) in listOf("pixel9ProXl" to DevicePresets.pixel9ProXl, "leftHole" to DevicePresets.leftHole, "compactPhone" to DevicePresets.compactPhone)) {
            for (liquid in listOf(true, false)) {
                val settings = IslandSettings(liquidMerge = liquid)
                display = preset
                shot = Shot("merge", alone, settings)
                generation++
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(2_400L)
                for ((step, next) in listOf("enter" to joinedBy, "leave" to alone)) {
                    shot = Shot("merge", next, settings)
                    compose.waitForIdle()
                    var elapsed = 0L
                    for (at in listOf(32L, 64L, 96L, 128L, 160L, 208L, 272L, 400L)) {
                        compose.mainClock.advanceTimeBy(at - elapsed)
                        elapsed = at
                        capture(preset, File(out, "merge--$key-${if (liquid) "liquid" else "plain"}-$step-${at.toString().padStart(3, '0')}.png"))
                    }
                    compose.mainClock.advanceTimeBy(1_500L)
                }
            }
        }
    }

    /**
     * Digits half way through a roll, which no settled state shows: a percentage going up in a
     * pill and on a card, and a countdown losing a second in a pill and in the large clock.
     */
    private fun renderRolls(out: File, only: List<String>) {
        fun pill(content: dev.luinbytes.dynamicisland.core.IslandContent) = Cases.snapshot(IslandPresentation.COMPACT, listOf(content))
        fun card(content: dev.luinbytes.dynamicisland.core.IslandContent) = Cases.snapshot(IslandPresentation.EXPANDED, listOf(content))
        fun percent(value: Int) = IslandSamples.chargingAlert().copy(accessory = IslandAccessory.Label("$value%"))
        val now = android.os.SystemClock.elapsedRealtime()
        // Whole seconds away, so the one second step lands on a carry: 9:00 to 8:59.
        fun timer(seconds: Long) = IslandSamples.timer(now).copy(accessory = IslandAccessory.Countdown(now + seconds * 1_000L))
        val rolls = listOf(
            Triple("w0-roll-percent-pill", pill(percent(59)), pill(percent(60))),
            Triple("w1-roll-percent-card", card(IslandSamples.download().copy(accessory = IslandAccessory.Label("59%"))), card(IslandSamples.download().copy(accessory = IslandAccessory.Label("60%")))),
            Triple("w2-roll-countdown-pill", pill(timer(540L)), pill(timer(539L))),
            Triple("w3-roll-countdown-card", card(timer(540L)), card(timer(539L))),
            Triple("w4-jump-percent-pill", pill(percent(12)), pill(percent(80))),
        )
        for (key in listOf("pixel9ProXl", "centerHole", "leftHole", "compactPhone", "wideNotch")) {
            if (only.isNotEmpty() && key !in only) continue
            val preset = presets.getValue(key)
            for ((name, from, to) in rolls) {
                for (large in listOf(false, true)) {
                    // The second pass is the largest text the Island draws at, 1.15.
                    if (large && name != "w2-roll-countdown-pill" && name != "w3-roll-countdown-card") continue
                    display = preset
                    shot = Shot(name, from, fontScale = if (large) 1.15f else 1f)
                    generation++
                    compose.waitForIdle()
                    compose.mainClock.advanceTimeBy(2_400L)
                    shot = Shot(name, to, fontScale = if (large) 1.15f else 1f)
                    compose.waitForIdle()
                    compose.mainClock.advanceTimeByFrame()
                    compose.mainClock.advanceTimeBy(ROLL_MS / 2L)
                    capture(preset, File(out, "$key--$name${if (large) "-large" else ""}.png"))
                }
            }
        }
    }

    /** The body under a finger: part way through each drag, with the finger still down. */
    private fun renderDrags(out: File) {
        val preset = DevicePresets.centerHole
        fun dp(value: Float) = value * preset.density
        val drags = listOf(
            Triple("pull-pill", IslandSamples.snapshot(SampleState.COMPACT_MEDIA), listOf(0f to 30f, 0f to 70f, 0f to 300f)),
            Triple("pull-pop-up", opened.copy(alertOpened = false), listOf(0f to 20f, 0f to 60f)),
            Triple("pull-card-stretch", IslandSamples.snapshot(SampleState.EXPANDED_TIMER), listOf(0f to 120f)),
            Triple("push-card", IslandSamples.snapshot(SampleState.EXPANDED_MEDIA), listOf(0f to -40f, 0f to -110f)),
            Triple("push-pill", IslandSamples.snapshot(SampleState.COMPACT_TIMER), listOf(0f to -24f)),
            Triple("slide-pop-up", IslandSamples.snapshot(SampleState.ALERT_MESSAGE), listOf(-40f to 0f, -150f to 0f)),
        )
        display = preset
        for ((name, snapshot, stops) in drags) {
            shot = Shot(name, snapshot)
            generation++
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_400L)
            val start = IslandLayouts.target(snapshot, preset, IslandSettings()).pill.let { Offset(it.centerX, it.top + dp(10f)) }
            compose.onRoot().performTouchInput { down(start) }
            for ((dx, dy) in stops) {
                compose.onRoot().performTouchInput { moveTo(start + Offset(dp(dx), dp(dy))) }
                compose.waitForIdle()
                // Long enough for the content of an armed pull to have faded in.
                compose.mainClock.advanceTimeBy(400L)
                capture(preset, File(out, "drag--$name-${(dx + dy).toInt()}.png"))
            }
            compose.onRoot().performTouchInput { up() }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(1_500L)
            capture(preset, File(out, "drag--$name-released.png"))
        }
    }

    /** Frames from the middle of the main transitions, to check nothing jumps or spills. */
    private fun renderMotion(out: File) {
        val preset = DevicePresets.centerHole
        val steps = listOf(
            "m0-enter" to IslandSamples.snapshot(SampleState.COMPACT_MEDIA),
            "m1-expand" to IslandSamples.snapshot(SampleState.EXPANDED_MEDIA),
            "m2-switch" to IslandSamples.snapshot(SampleState.EXPANDED_TIMER),
            "m3-collapse" to IslandSamples.snapshot(SampleState.MULTIPLE),
            "m4-alert" to IslandSamples.snapshot(SampleState.ALERT),
            "m5-leave" to IslandSamples.snapshot(SampleState.IDLE),
        )
        display = preset
        shot = Shot("idle", IslandSamples.snapshot(SampleState.IDLE))
        generation++
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000L)
        for ((name, snapshot) in steps) {
            shot = Shot(name, snapshot)
            compose.waitForIdle()
            var elapsed = 0L
            for (at in listOf(48L, 96L, 160L, 240L, 352L, 560L)) {
                compose.mainClock.advanceTimeBy(at - elapsed)
                elapsed = at
                capture(preset, File(out, "motion--$name-${at.toString().padStart(3, '0')}.png"))
            }
            compose.mainClock.advanceTimeBy(1_500L)
        }
    }

    private fun capture(display: DisplaySpec, file: File) {
        val width = leftAreaWidth(display)
        val height = topAreaHeight(display)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, width, height), bitmap, { }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
