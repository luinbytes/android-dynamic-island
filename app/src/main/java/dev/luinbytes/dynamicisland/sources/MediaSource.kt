package dev.luinbytes.dynamicisland.sources

import dev.luinbytes.dynamicisland.core.IslandLog
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.MediaSession
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import dev.luinbytes.dynamicisland.IslandNotificationListener
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandAppRegistry
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandDetails
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandIntents
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.sources.media.MediaArtwork
import dev.luinbytes.dynamicisland.sources.media.MediaArtworkLoader
import dev.luinbytes.dynamicisland.sources.media.MediaCustomButtons
import dev.luinbytes.dynamicisland.sources.media.MediaButtons
import dev.luinbytes.dynamicisland.sources.media.MediaOutputSwitcher
import dev.luinbytes.dynamicisland.sources.media.MediaOutputs
import dev.luinbytes.dynamicisland.sources.media.MediaRoute
import dev.luinbytes.dynamicisland.sources.media.OutputKind
import dev.luinbytes.dynamicisland.sources.media.OutputRoute
import dev.luinbytes.dynamicisland.sources.media.MediaPhase
import dev.luinbytes.dynamicisland.sources.media.MediaPlayback
import dev.luinbytes.dynamicisland.sources.media.SongPeek
import dev.luinbytes.dynamicisland.sources.media.TrackChanges
import dev.luinbytes.dynamicisland.sources.media.trackArtist
import dev.luinbytes.dynamicisland.sources.media.trackTitle
import java.util.UUID

/**
 * Now playing: one activity per media session that other apps publish. Sessions are only visible
 * through the notification listener, so everything here lives and dies with that connection.
 */
object MediaSource : IslandAdapter {
    override val idPrefix = "media"

    /** A press shows at once: the player reports its new state itself. */
    override val actionsSettleInstantly = true
    const val ACTION_PREVIOUS = MediaButtons.ID_PREVIOUS
    const val ACTION_TOGGLE = MediaButtons.ID_TOGGLE
    const val ACTION_NEXT = MediaButtons.ID_NEXT
    const val ACTION_REWIND = MediaButtons.ID_REWIND
    const val ACTION_FORWARD = MediaButtons.ID_FORWARD

    /** The sound output button. Island draws it; it opens the phone's own output switcher. */
    const val ACTION_OUTPUT = "output"

    private lateinit var appContext: Context
    private var adapter: MediaSourceAdapter? = null
    private var artworkLoader: MediaArtworkLoader? = null
    private var listenerConnected = false
    private var access = MediaAccessState.STOPPED
    private var latest: List<MediaSessionFacts> = emptyList()
    private val tracks = HashMap<MediaSession.Token, Track>()
    private val apps = HashMap<String, AppInfo>()
    private val handler = Handler(Looper.getMainLooper())
    private val recheck = Runnable { evaluate() }
    private var outputs: MediaOutputs? = null

    /**
     * Nothing tells an app that the sound moved from one connected device to another. So after
     * the output switcher was opened the output is asked again a few times, while the user
     * chooses there.
     */
    private val routeRecheck = Runnable {
        outputs?.invalidate()
        evaluate()
    }
    private val ROUTE_RECHECKS_MS = longArrayOf(1_000L, 3_000L, 6_000L, 12_000L, 20_000L)
    private var levelLoggedAt = -LEVEL_LOG_GAP_MS
    private var levelLoggedSent = true
    private const val LEVEL_LOG_GAP_MS = 1_000L

    /** What is known about one session token for as long as the system reports it. */
    private class Track {
        var shown: Shown? = null

        /** When the session stopped playing; null while it plays. */
        var quietSince: Long? = null

        /** Whether it has played since it last had nothing to play. A player opened on an old song has not. */
        var played = false

        /** The cover the cached accent was sampled from, compared by identity. */
        var accentArtwork: Bitmap? = null
        var accent: Int = IslandPalette.MEDIA

        /** What the debug log last said about this session, so it only speaks when that changes. */
        var loggedPhase: MediaPhase? = null
        var loggedOutcome: String? = null

        /** The ids and pictures of the player's own buttons. See [MediaCustomButtons] for why they are kept. */
        var customButtons: MediaCustomButtons? = null

        /** What the debug log last said about where this session plays: the kind, never the name. */
        var loggedRoute: OutputKind? = null
        var loggedRouteNamed = false
    }

    /** One appearance in the Island. A session that returns after a long pause gets a new one. */
    private class Shown(val id: String, val startedAt: Long) {
        var revision = 0L
        var content: IslandContent? = null
        var priority = 0

        /** Which reports bring a new track, for the song peek. */
        val changes = TrackChanges()
    }

    /** [visible] is false when Android will not show this app to Island, so nothing of it can be loaded. */
    private data class AppInfo(val label: String?, val launchable: Boolean, val visible: Boolean)

    override fun start(context: Context) {
        appContext = context.applicationContext
        artworkLoader = MediaArtworkLoader(appContext) { evaluate() }
        outputs = MediaOutputs(appContext) { evaluate() }
        adapter = MediaSourceAdapter(
            appContext,
            ComponentName(appContext, IslandNotificationListener::class.java),
            object : MediaSourceAdapter.Listener {
                override fun onSnapshot(sessions: List<MediaSessionFacts>, access: MediaAccessState) =
                    onSessions(sessions, access)
            },
        )
    }

    override fun onListenerConnected(service: NotificationListenerService) {
        listenerConnected = true
        IslandLog.log("media", "listener connected, observing=${shouldObserve()}")
        sync()
    }

    override fun onListenerDisconnected() {
        listenerConnected = false
        IslandLog.log("media", "listener disconnected, sessions dropped")
        sync()
    }

    override fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {
        if (previous.mediaEnabled != current.mediaEnabled) {
            sync()
        } else if (previous.blockedPackages != current.blockedPackages ||
            previous.mediaExtraButtons != current.mediaExtraButtons ||
            previous.mediaOutputButton != current.mediaOutputButton ||
            previous.mediaCastVolume != current.mediaCastVolume
        ) {
            evaluate()
        }
    }

    override fun onForeground() {
        // Labels and launchers change when apps are installed, updated or removed.
        apps.clear()
        // So does the way into the phone's output switcher, and headphones may have been swapped.
        MediaOutputSwitcher.clear()
        outputs?.invalidate()
        if (shouldObserve()) adapter?.reconcile()
    }

    override fun onScreenOn() {
        // The recheck that ends a pause's grace period is a handler delay, which slept with the phone.
        evaluate()
    }

    override fun performAction(sourceId: String, actionId: String): Boolean {
        val (token, facts) = sessionFor(sourceId) ?: return false
        if (actionId == ACTION_OUTPUT) return showOutputs(token, facts)
        if (MediaButtons.isCustom(actionId)) {
            if (!IslandSettingsStore.settings.mediaExtraButtons) return false
            val custom = tracks[token]?.customButtons?.actionFor(actionId)
            val sent = custom != null && adapter?.sendCustom(token, custom) == true
            // Which button it was is the player's business: the app and the outcome are enough.
            IslandLog.log("media", "custom action to ${facts.packageName} sent=$sent")
            return sent
        }
        val extras = IslandSettingsStore.settings.mediaExtraButtons
        val transport = when (actionId) {
            ACTION_PREVIOUS -> MediaTransportAction.PREVIOUS
            ACTION_NEXT -> MediaTransportAction.NEXT
            ACTION_TOGGLE -> toggleFor(facts)
            ACTION_REWIND -> MediaTransportAction.REWIND.takeIf { extras }
            ACTION_FORWARD -> MediaTransportAction.FAST_FORWARD.takeIf { extras }
            else -> null
        } ?: return false
        val sent = adapter?.send(token, transport) == true
        IslandLog.log("media", "transport $transport to ${facts.packageName} sent=$sent")
        return sent
    }

    override fun seek(sourceId: String, positionMs: Long): Boolean {
        val (token, facts) = sessionFor(sourceId) ?: return false
        val duration = facts.durationMs?.takeIf { it > 0L } ?: return false
        return adapter?.seekTo(token, positionMs.coerceIn(0L, duration)) == true
    }

    /**
     * Opens the phone's own output switcher for the player. The card closes first, because the
     * Island can be drawn above the phone's sheets and would sit on the list.
     *
     * "sent" in the log is all that can be known on most phones: the request has no answer, and
     * a phone that ignores it shows nothing.
     */
    private fun showOutputs(token: MediaSession.Token, facts: MediaSessionFacts): Boolean {
        if (!IslandSettingsStore.settings.mediaOutputButton) return false
        val route = MediaOutputSwitcher.route(appContext)
        // The settings panels open behind a locked screen, where nobody would see them.
        val hidden = IslandRuntime.deviceLocked && route != MediaOutputSwitcher.Route.DIALOG
        val sent = !hidden && MediaOutputSwitcher.show(appContext, facts.packageName, token)
        IslandLog.log("media", "output switcher route=$route by=${facts.packageName} locked=${IslandRuntime.deviceLocked} sent=$sent")
        if (sent) {
            IslandStateEngine.collapse()
            handler.removeCallbacks(routeRecheck)
            ROUTE_RECHECKS_MS.forEach { handler.postDelayed(routeRecheck, it) }
        }
        return sent
    }

    /**
     * The volume of the speaker or screen a player casts to, from a finger on the card's volume
     * bar. Never the phone's own volume: the adapter refuses a session that plays on the phone.
     */
    override fun setLevel(sourceId: String, value: Int): Boolean {
        val (token, facts) = sessionFor(sourceId) ?: return false
        if (!IslandSettingsStore.settings.mediaCastVolume) return false
        val sent = adapter?.setVolume(token, value) == true
        // Once for a drag, not once for each step of it. Which level is nobody's business.
        val now = SystemClock.elapsedRealtime()
        if (now - levelLoggedAt >= LEVEL_LOG_GAP_MS || sent != levelLoggedSent) {
            IslandLog.log("media", "cast volume set by=${facts.packageName} sent=$sent")
        }
        levelLoggedAt = now
        levelLoggedSent = sent
        return sent
    }

    override fun open(sourceId: String): Boolean {
        val (token, facts) = sessionFor(sourceId) ?: return false
        return IslandIntents.send(appContext, adapter?.sessionActivity(token)) ||
            IslandIntents.launchPackage(appContext, facts.packageName)
    }

    override fun diagnostics(): List<DiagnosticLine> {
        val enabled = IslandSettingsStore.settings.mediaEnabled
        return listOf(
            DiagnosticLine(
                "Notification access",
                if (listenerConnected) "connected" else "not connected",
                listenerConnected,
            ),
            DiagnosticLine(
                "Now playing",
                when {
                    !enabled -> "turned off"
                    !listenerConnected -> "waiting for notification access"
                    access == MediaAccessState.AVAILABLE -> "watching"
                    access == MediaAccessState.UNAVAILABLE -> "blocked by the system"
                    else -> "not started"
                },
                if (enabled) listenerConnected && access == MediaAccessState.AVAILABLE else null,
            ),
            DiagnosticLine(
                "Media apps",
                "${latest.size} seen, ${tracks.values.count { it.shown != null }} shown",
            ),
        )
    }

    private fun shouldObserve(): Boolean = listenerConnected && IslandSettingsStore.settings.mediaEnabled

    private fun sync() {
        val adapter = adapter ?: return
        if (shouldObserve()) {
            outputs?.start()
            adapter.start()
        } else {
            adapter.stop()
            outputs?.stop()
            handler.removeCallbacks(routeRecheck)
        }
    }

    private fun onSessions(sessions: List<MediaSessionFacts>, state: MediaAccessState) {
        if (state != access || sessions.size != latest.size) {
            IslandLog.log("media", "sessions=${sessions.size} access=$state observing=${shouldObserve()}")
        }
        access = state
        // A late callback after the listener dropped must not put titles back on screen.
        latest = if (state == MediaAccessState.AVAILABLE && shouldObserve()) sessions else emptyList()
        if (latest.isEmpty()) artworkLoader?.clear()
        evaluate()
    }

    /** Brings the Island in line with [latest]. Publishes only what actually changed. */
    private fun evaluate() {
        handler.removeCallbacks(recheck)
        val now = SystemClock.elapsedRealtime()
        val settings = IslandSettingsStore.settings
        val live = latest.mapTo(HashSet()) { it.token }
        tracks.keys.filterNot(live::contains).forEach { token ->
            tracks.remove(token)?.let { gone ->
                IslandLog.log("media", "session gone, was ${gone.shown?.id ?: "not shown"}")
                withdraw(gone)
            }
        }

        var nextCheck = Long.MAX_VALUE
        for (facts in latest) {
            val track = tracks.getOrPut(facts.token) {
                IslandLog.log("media", "session found by=${facts.packageName} state=${facts.playbackState}")
                Track()
            }
            val phase = MediaPhase.of(facts.playbackState)
            if (!phase.shown) {
                note(track, facts, phase, "not shown: nothing playing")
                track.quietSince = null
                track.played = false
                withdraw(track)
                continue
            }
            IslandAppRegistry.record(facts.packageName)
            if (phase.active) track.played = true
            if (!track.played) {
                note(track, facts, phase, "not shown: paused and has not played")
                continue
            }

            val quietSince = if (phase.active) {
                null
            } else {
                track.quietSince ?: MediaPlayback.quietSince(facts.playbackPositionUpdatedAtRealtimeMs, now)
            }
            track.quietSince = quietSince
            val leavesAt = quietSince?.plus(MediaPlayback.PAUSE_GRACE_MS)
            if (settings.isBlocked(facts.packageName) || (leavesAt != null && leavesAt <= now)) {
                note(
                    track,
                    facts,
                    phase,
                    if (settings.isBlocked(facts.packageName)) "not shown: you blocked this app" else "not shown: paused too long",
                )
                withdraw(track)
                continue
            }
            note(track, facts, phase, if (leavesAt != null) "shown, leaves after two minutes of quiet" else "shown")
            if (leavesAt != null) nextCheck = minOf(nextCheck, leavesAt)
            publish(track, facts, phase, now)
        }
        if (nextCheck != Long.MAX_VALUE) handler.postDelayed(recheck, (nextCheck - now).coerceAtLeast(0L) + 50L)
    }

    private fun publish(track: Track, facts: MediaSessionFacts, phase: MediaPhase, now: Long) {
        val shown = track.shown ?: Shown("media:${UUID.randomUUID()}", now).also { track.shown = it }
        val newTrack = shown.changes.isNewTrack(facts)
        val content = contentFor(track, facts, phase, shown.content, now)
        val priority = if (phase.active) IslandPriority.MEDIA_PLAYING else IslandPriority.MEDIA_PAUSED
        val changed = shown.content != content || shown.priority != priority
        if (changed) {
            shown.content = content
            shown.priority = priority
            shown.revision += 1L
            IslandStateEngine.upsert(
                IslandSource(
                    id = shown.id,
                    kind = IslandSourceKind.MEDIA,
                    lifecycle = IslandLifecycle.ACTIVE,
                    revision = shown.revision,
                    publisherId = facts.packageName,
                    startedAtMillis = shown.startedAt,
                    updatedAtMillis = now,
                    content = content,
                    priority = priority,
                ),
            )
        }
        // After the upsert, so the peek is weighed against the Island that shows the new track.
        if (newTrack) {
            val refused = SongPeek.show(shown.id, content, IslandSettingsStore.settings.mediaSongPeek)
            IslandLog.log("media", "new track by=${facts.packageName} id=${shown.id} " + (refused?.let { "no peek: $it" } ?: "peek shown"))
        } else if (changed) {
            SongPeek.refresh(shown.id, content)
        }
    }

    /** One line per change of phase or outcome for a session. Package, state and reason only. */
    private fun note(track: Track, facts: MediaSessionFacts, phase: MediaPhase, outcome: String) {
        // Compared before anything is built: this runs on every position report.
        if (track.loggedPhase == phase && track.loggedOutcome == outcome) return
        track.loggedPhase = phase
        track.loggedOutcome = outcome
        IslandLog.log(
            "media",
            "by=${facts.packageName} state=${facts.playbackState} phase=$phase $outcome " +
                "id=${track.shown?.id ?: "none yet"} actions=${facts.playbackActions.size} " +
                "duration=${facts.durationMs != null} art=${facts.artwork != null || facts.artworkUri != null}",
        )
    }

    private fun withdraw(track: Track) {
        val shown = track.shown ?: return
        track.shown = null
        IslandLog.log("media", "withdrawn ${shown.id}")
        if (shown.revision > 0L) IslandStateEngine.remove(shown.id, shown.revision + 1L)
    }

    private fun contentFor(
        track: Track,
        facts: MediaSessionFacts,
        phase: MediaPhase,
        previous: IslandContent?,
        now: Long,
    ): IslandContent {
        val app = appInfo(facts.packageName)
        val artwork = facts.artwork ?: artworkLoader?.get(facts.artworkUri)
        if (artwork !== track.accentArtwork) {
            track.accentArtwork = artwork
            track.accent = artwork?.let(MediaArtwork::accent) ?: IslandPalette.MEDIA
        }
        val progress = MediaPlayback.progress(
            phase = phase,
            positionMs = facts.playbackPositionMs,
            durationMs = facts.durationMs,
            speed = facts.playbackSpeed,
            updatedElapsedRealtime = facts.playbackPositionUpdatedAtRealtimeMs,
            seekable = MediaTransportAction.SEEK_TO in facts.playbackActions,
            now = now,
        )
        val settings = IslandSettingsStore.settings
        // Another device plays and the phone only steers it. Which device, Android does not say.
        val remote = facts.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE
        val route = if (remote) OutputRoute.Casting else outputs?.current() ?: OutputRoute.Phone
        if (track.loggedRoute != route.kind || track.loggedRouteNamed != (route.name != null)) {
            track.loggedRoute = route.kind
            track.loggedRouteNamed = route.name != null
            IslandLog.log("media", "route kind=${route.kind} named=${route.name != null} remote=$remote by=${facts.packageName}")
        }
        val switcher = if (settings.mediaOutputButton) MediaOutputSwitcher.route(appContext) else MediaOutputSwitcher.Route.NONE
        return mediaOutputParts(
            base = baseContent(track, facts, phase, previous, now, app, artwork, progress),
            route = route,
            switcher = switcher,
            volume = if (settings.mediaCastVolume) castVolume(facts) else null,
        )
    }

    private fun baseContent(
        track: Track,
        facts: MediaSessionFacts,
        phase: MediaPhase,
        previous: IslandContent?,
        now: Long,
        app: AppInfo,
        artwork: Bitmap?,
        progress: IslandProgress.Playback?,
    ): IslandContent {
        return IslandContent(
            template = IslandTemplate.MEDIA,
            icon = if (artwork != null) IslandIcon.Image(artwork) else IslandIcon.App(facts.packageName),
            accent = track.accent,
            title = facts.trackTitle() ?: app.label ?: "Now playing",
            subtitle = facts.trackArtist(),
            appLabel = app.label,
            accessory = mediaWaveform(phase, facts.playbackSpeed, facts.title ?: facts.displayTitle),
            progress = MediaPlayback.settle(previous?.progress as? IslandProgress.Playback, progress),
            artwork = artwork,
            actions = actionsFor(track, facts, phase, app),
            canOpen = facts.hasSessionActivity || app.launchable,
        )
    }

    private fun actionsFor(track: Track, facts: MediaSessionFacts, phase: MediaPhase, app: AppInfo): List<IslandAction> {
        val extras = IslandSettingsStore.settings.mediaExtraButtons
        val buttons = MediaButtons.layout(
            hasPrevious = MediaTransportAction.PREVIOUS in facts.playbackActions,
            hasNext = MediaTransportAction.NEXT in facts.playbackActions,
            hasRewind = MediaTransportAction.REWIND in facts.playbackActions,
            hasFastForward = MediaTransportAction.FAST_FORWARD in facts.playbackActions,
            // A picture in a package Android hides from Island would never load.
            custom = if (app.visible) facts.customActions else emptyList(),
            reservePrevious = facts.reservePrevious,
            reserveNext = facts.reserveNext,
            toggle = toggleFor(facts) != null,
            extras = extras,
        )
        val own = track.customButtons ?: MediaCustomButtons(facts.packageName).also { track.customButtons = it }
        return MediaButtons.actions(buttons, playing = phase.active, own = own::button)
    }

    /** The command behind the play or pause button, or null when the session offers neither. */
    private fun toggleFor(facts: MediaSessionFacts): MediaTransportAction? {
        val wanted = if (MediaPhase.of(facts.playbackState).active) MediaTransportAction.PAUSE else MediaTransportAction.PLAY
        return when {
            wanted in facts.playbackActions -> wanted
            MediaTransportAction.PLAY_PAUSE in facts.playbackActions -> MediaTransportAction.PLAY_PAUSE
            else -> null
        }
    }

    private fun sessionFor(sourceId: String): Pair<MediaSession.Token, MediaSessionFacts>? {
        val token = tracks.entries.firstOrNull { it.value.shown?.id == sourceId }?.key ?: return null
        val facts = latest.firstOrNull { it.token == token } ?: return null
        return token to facts
    }

    private fun appInfo(packageName: String): AppInfo = apps.getOrPut(packageName) {
        val packages = appContext.packageManager
        var visible = false
        val label = try {
            val info = packages.getApplicationInfo(packageName, 0)
            visible = true
            packages.getApplicationLabel(info).toString().orNullIfBlank()
        } catch (_: Exception) {
            // Not visible to this app, or removed while it was still playing.
            null
        }
        val launchable = try {
            packages.getLaunchIntentForPackage(packageName) != null
        } catch (_: RuntimeException) {
            false
        }
        AppInfo(label, launchable, visible)
    }

    private fun String?.orNullIfBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * The bars beside the camera, saying only what Island knows about the session: whether it plays,
 * whether it is waiting for data, how fast it runs, and a number that gives each track its own
 * pattern. Nothing here listens to the sound.
 *
 * The speed is rounded to quarter steps so a player that reports 1.0001 does not publish a new
 * card. [title] only feeds a hash; the number stays in memory and is never logged.
 */
internal fun mediaWaveform(phase: MediaPhase, speed: Float?, title: String?): IslandAccessory.Waveform {
    val playing = phase == MediaPhase.PLAYING
    val tempo = if (!playing || speed == null || speed.isNaN() || speed == 0f) {
        1f
    } else {
        Math.round(kotlin.math.abs(speed).coerceIn(0.5f, 2f) * 4f) / 4f
    }
    return IslandAccessory.Waveform(
        animating = playing,
        busy = phase == MediaPhase.BUSY,
        tempo = tempo,
        seed = title?.hashCode() ?: 0,
    )
}

/**
 * The volume of the device a session casts to, or null when there is nothing to drag: the
 * session plays on the phone, or the other device only takes "louder" and "quieter", or it takes
 * nothing at all.
 */
internal fun castVolume(facts: MediaSessionFacts): IslandLevel? {
    if (facts.playbackType != MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE) return null
    if (facts.volumeControl != VolumeProvider.VOLUME_CONTROL_ABSOLUTE) return null
    val max = facts.volumeMax?.takeIf { it > 0 } ?: return null
    val volume = facts.volume ?: return null
    return IslandLevel(volume.coerceIn(0, max), max)
}

/**
 * Adds to a music card what it says about where the sound goes.
 *
 * - The name of the headphones or speaker rides in the camera row after the app's name. The
 *   phone's own speaker is not worth a word.
 * - The sound output button shows the output in use. It is Island's button for a control of the
 *   phone, not a button of the player. Where the way in is a settings panel, which opens behind
 *   a locked screen, the button is marked as needing the phone unlocked.
 * - While another device plays, the bars beside the camera give way to the cast drawing: Island
 *   knows nothing about sound that plays somewhere else.
 * - [volume] is that device's volume, when it can be set.
 */
internal fun mediaOutputParts(
    base: IslandContent,
    route: OutputRoute,
    switcher: MediaOutputSwitcher.Route,
    volume: IslandLevel?,
): IslandContent {
    val name = route.name?.takeIf { route.kind != OutputKind.PHONE }
    val casting = route.kind == OutputKind.CAST
    return base.copy(
        accessory = if (casting) IslandAccessory.Glyph(IslandGlyph.CAST) else base.accessory,
        details = name?.let { IslandDetails(headerText = it) },
        output = if (switcher == MediaOutputSwitcher.Route.NONE) {
            null
        } else {
            IslandAction(
                id = MediaSource.ACTION_OUTPUT,
                label = if (name != null) "Sound output, $name" else "Sound output",
                glyph = MediaRoute.glyph(route.kind),
                needsUnlock = switcher != MediaOutputSwitcher.Route.DIALOG,
            )
        },
        level = volume.takeIf { casting },
    )
}
