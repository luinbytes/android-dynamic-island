package dev.luinbytes.dynamicisland.sources

import dev.luinbytes.dynamicisland.core.IslandLog
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import dev.luinbytes.dynamicisland.sources.media.MediaArtwork
import java.util.Collections

/**
 * Observes the media sessions visible to the app's enabled notification listener.
 *
 * This adapter reports the session token and facts actually published by each session. It does
 * not infer a task identity from a package or title or persist publisher content. Calls to [send],
 * [sendCustom], [seekTo] and [setVolume] recheck the exact active token and what it offers before dispatch. Call [start],
 * [stop], and [reconcile] from any thread; listener callbacks are delivered on the main thread.
 */
internal class MediaSourceAdapter(
    context: Context,
    private val notificationListener: ComponentName,
    private val listener: Listener,
) {
    internal interface Listener {
        /** A complete, priority-ordered snapshot of currently observed session tokens. */
        fun onSnapshot(sessions: List<MediaSessionFacts>, access: MediaAccessState)
    }

    private val manager = context.applicationContext
        .getSystemService(MediaSessionManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessions = LinkedHashMap<MediaSession.Token, SessionRecord>()
    private var activeOrder: List<MediaSession.Token> = emptyList()
    private var started = false
    private var activeListenerRegistered = false
    private var accessState = MediaAccessState.STOPPED

    private val activeSessionsListener =
        object : MediaSessionManager.OnActiveSessionsChangedListener {
            override fun onActiveSessionsChanged(controllers: MutableList<MediaController>?) {
                if (!started) return
                if (controllers == null) {
                    reconcileOnMain()
                    return
                }
                try {
                    updateControllers(controllers)
                    accessState = MediaAccessState.AVAILABLE
                    publishSnapshot()
                } catch (_: SecurityException) {
                    loseAccess()
                }
            }
        }

    /** Starts listening and immediately reconciles against the current active-session list. */
    fun start() = onMain {
        if (started) {
            reconcileOnMain()
            return@onMain
        }
        started = true
        IslandLog.log("media", "watching sessions")
        reconcileOnMain()
    }

    /** Stops listening, unregisters every controller callback, and publishes an empty snapshot. */
    fun stop() = onMain {
        if (started) IslandLog.log("media", "stopped watching sessions, had ${sessions.size}")
        started = false
        unregisterActiveListener()
        clearSessions()
        accessState = MediaAccessState.STOPPED
        publishSnapshot()
    }

    /** Re-reads listener access and the active-session list, for example after returning to UI. */
    fun reconcile() = onMain {
        if (started) reconcileOnMain()
    }

    /**
     * Requests one currently advertised standard transport action for the exact active token.
     *
     * This synchronous method must be called on the main thread. It re-queries active sessions,
     * then reads the matching controller's current PlaybackState immediately before dispatch. A
     * `true` result means the command was dispatched to Android/session transport; it does not
     * confirm that the publisher acted on it or that playback changed.
     */
    fun send(token: MediaSession.Token, action: MediaTransportAction): Boolean {
        val actionBit = action.requiredPlaybackActionBit() ?: return false
        return dispatch(token, actionBit) { controller ->
            val controls = controller.transportControls
            when (action) {
                MediaTransportAction.PLAY -> {
                    controls.play()
                    true
                }
                MediaTransportAction.PAUSE -> {
                    controls.pause()
                    true
                }
                MediaTransportAction.PLAY_PAUSE -> {
                    val downTime = SystemClock.uptimeMillis()
                    val pressed = controller.dispatchMediaButtonEvent(
                        KeyEvent(
                            downTime,
                            downTime,
                            KeyEvent.ACTION_DOWN,
                            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                            0,
                        ),
                    )
                    val released = controller.dispatchMediaButtonEvent(
                        KeyEvent(
                            downTime,
                            SystemClock.uptimeMillis(),
                            KeyEvent.ACTION_UP,
                            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                            0,
                        ),
                    )
                    pressed && released
                }
                MediaTransportAction.NEXT -> {
                    controls.skipToNext()
                    true
                }
                MediaTransportAction.PREVIOUS -> {
                    controls.skipToPrevious()
                    true
                }
                MediaTransportAction.REWIND -> {
                    controls.rewind()
                    true
                }
                MediaTransportAction.FAST_FORWARD -> {
                    controls.fastForward()
                    true
                }
                else -> false
            }
        }
    }

    /**
     * Seeks the exact active token, under the same checks as [send]: the session must still be
     * active and must advertise ACTION_SEEK_TO at the moment of the call. Main thread only.
     */
    fun seekTo(token: MediaSession.Token, positionMs: Long): Boolean {
        if (positionMs < 0L) return false
        return dispatch(token, PlaybackState.ACTION_SEEK_TO) { controller ->
            controller.transportControls.seekTo(positionMs)
            true
        }
    }

    /**
     * Presses one of the session's own buttons, under the same checks as [send]: the session
     * must still be active and must still publish a custom action with this exact [action] at
     * the moment of the call. False when it no longer does. Main thread only.
     */
    fun sendCustom(token: MediaSession.Token, action: String): Boolean = dispatch(token, actionBit = null) { controller ->
        val custom = controller.playbackState?.customActions?.firstOrNull { it.action == action }
        if (custom == null) {
            false
        } else {
            controller.transportControls.sendCustomAction(custom, custom.extras)
            true
        }
    }

    /**
     * Sets the volume of the device a session plays on, under the same checks as [send]: the
     * session must still be active, must play somewhere else at the moment of the call, and that
     * place must accept a set volume. The phone's own volume is never touched: a session that
     * plays on the phone returns false. No volume panel is shown. Main thread only.
     */
    fun setVolume(token: MediaSession.Token, value: Int): Boolean = dispatch(token, actionBit = null) { controller ->
        val info = controller.playbackInfo
        if (info == null ||
            info.playbackType != MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE ||
            info.volumeControl != VolumeProvider.VOLUME_CONTROL_ABSOLUTE ||
            info.maxVolume <= 0
        ) {
            false
        } else {
            controller.setVolumeTo(value.coerceIn(0, info.maxVolume), 0)
            true
        }
    }

    /**
     * The activity the session asks to be opened with, read at the moment of the call so a stale
     * PendingIntent is never held. Null when the session is gone or publishes none.
     */
    fun sessionActivity(token: MediaSession.Token): PendingIntent? {
        check(Looper.myLooper() == mainHandler.looper) {
            "Session activities must be read on the main thread"
        }
        val record = sessions[token] ?: return null
        if (!started || accessState != MediaAccessState.AVAILABLE) return null
        return try {
            record.controller.sessionActivity
        } catch (_: RuntimeException) {
            null
        }
    }

    /**
     * Re-queries active sessions, reads the matching controller's current PlaybackState and runs
     * [command] only when [actionBit] is advertised right now. A null [actionBit] is for commands
     * no standard bit stands for; [command] then makes its own check against the live session.
     */
    private inline fun dispatch(
        token: MediaSession.Token,
        actionBit: Long?,
        command: (MediaController) -> Boolean,
    ): Boolean {
        check(Looper.myLooper() == mainHandler.looper) {
            "Media transport actions must be dispatched on the main thread"
        }
        val record = sessions[token] ?: return false
        if (!started || accessState != MediaAccessState.AVAILABLE) return false

        return try {
            val activeControllers = manager.getActiveSessions(notificationListener)
            val controller = activeControllers.firstOrNull { it.sessionToken == token }
            if (controller == null) {
                updateControllers(activeControllers)
                accessState = MediaAccessState.AVAILABLE
                publishSnapshot()
                return false
            }
            if (sessions[token] !== record) return false

            val currentState = controller.playbackState
            if (currentState == null || (actionBit != null && currentState.actions and actionBit == 0L)) {
                refresh(record, controller)
                publishSnapshot()
                return false
            }
            val sent = command(controller)
            if (!sent && actionBit == null) {
                // What the card offered is no longer published, so the card is out of date.
                refresh(record, controller)
                publishSnapshot()
            }
            sent
        } catch (_: SecurityException) {
            loseAccess()
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun reconcileOnMain() {
        if (!started) return
        try {
            registerActiveListenerIfNeeded()
            val controllers = manager.getActiveSessions(notificationListener)
            updateControllers(controllers)
            accessState = MediaAccessState.AVAILABLE
            publishSnapshot()
        } catch (_: SecurityException) {
            loseAccess()
        }
    }

    private fun registerActiveListenerIfNeeded() {
        if (activeListenerRegistered) return
        manager.addOnActiveSessionsChangedListener(
            activeSessionsListener,
            notificationListener,
            mainHandler,
        )
        activeListenerRegistered = true
    }

    private fun unregisterActiveListener() {
        if (!activeListenerRegistered) return
        try {
            manager.removeOnActiveSessionsChangedListener(activeSessionsListener)
        } catch (_: SecurityException) {
            // Access may have been revoked between the last reconcile and cleanup.
        } finally {
            activeListenerRegistered = false
        }
    }

    private fun updateControllers(controllers: List<MediaController>) {
        val uniqueControllers = LinkedHashMap<MediaSession.Token, MediaController>()
        controllers.forEach { controller ->
            uniqueControllers.putIfAbsent(controller.sessionToken, controller)
        }

        val tokens = uniqueControllers.keys.toList()
        val removedTokens = sessions.keys.filterNot(tokens::contains)
        removedTokens.forEach(::removeSession)

        uniqueControllers.forEach { (token, controller) ->
            val existing = sessions[token]
            if (existing == null) {
                addSession(token, controller)
            } else {
                refresh(existing)
            }
        }
        activeOrder = tokens
    }

    private fun addSession(token: MediaSession.Token, controller: MediaController) {
        val record = SessionRecord(token, controller)
        sessions[token] = record
        try {
            controller.registerCallback(record.callback, mainHandler)
            record.callbackRegistered = true
            refresh(record)
        } catch (_: SecurityException) {
            removeSession(token)
            throw SecurityException("Media-session access was revoked")
        } catch (gone: RuntimeException) {
            // A session can disappear between enumeration and callback registration.
            IslandLog.log("media", "session skipped while reading it: ${gone.javaClass.name}")
            removeSession(token)
        }
    }

    private fun refresh(
        record: SessionRecord,
        source: MediaController = record.controller,
        reloadMetadata: Boolean = true,
    ) {
        if (sessions[record.token] !== record) return
        // Metadata carries the cover bitmap across processes, so it is only re-read when the
        // session says it changed or the session list is reconciled, not on every position update.
        if (reloadMetadata) record.metadata = source.metadata
        val candidate = readFacts(source, record)
        val previous = record.facts
        if (previous?.copy(revision = 0L) == candidate) return
        record.facts = candidate.copy(revision = (previous?.revision ?: 0L) + 1L)
    }

    private fun readFacts(
        controller: MediaController,
        record: SessionRecord,
    ): MediaSessionFacts {
        val token = record.token
        val metadata = record.metadata
        val playbackState = controller.playbackState
        val playbackInfo = controller.playbackInfo
        val actions = playbackState?.actions ?: 0L
        val customActions = playbackState?.customActions.orEmpty().map { action ->
            MediaCustomAction(
                action = action.action,
                name = action.name?.toString(),
                iconResource = action.icon,
            )
        }

        return MediaSessionFacts(
            token = token,
            packageName = controller.packageName,
            title = metadata.text(MediaMetadata.METADATA_KEY_TITLE),
            displayTitle = metadata.text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
            artist = metadata.text(MediaMetadata.METADATA_KEY_ARTIST),
            album = metadata.text(MediaMetadata.METADATA_KEY_ALBUM),
            displaySubtitle = metadata.text(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
            displayDescription = metadata.text(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION),
            mediaId = metadata.text(MediaMetadata.METADATA_KEY_MEDIA_ID),
            durationMs = metadata.long(MediaMetadata.METADATA_KEY_DURATION),
            artworkUri = metadata.text(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
                ?: metadata.text(MediaMetadata.METADATA_KEY_ART_URI)
                ?: metadata.text(MediaMetadata.METADATA_KEY_ALBUM_ART_URI),
            artwork = record.artworkFor(metadata),
            hasSessionActivity = controller.hasSessionActivity(),
            playbackState = playbackState?.state,
            playbackPositionMs = playbackState?.position,
            playbackSpeed = playbackState?.playbackSpeed,
            playbackPositionUpdatedAtRealtimeMs = playbackState?.lastPositionUpdateTime,
            playbackType = playbackInfo?.playbackType,
            // Kept for playback on another device only. The phone's own volume is not this
            // card's business, and a key press must not publish a new card.
            volumeControl = playbackInfo?.takeIf(::isRemote)?.volumeControl,
            volumeMax = playbackInfo?.takeIf(::isRemote)?.maxVolume,
            volume = playbackInfo?.takeIf(::isRemote)?.currentVolume,
            playbackActions = immutableActions(actions),
            customActions = Collections.unmodifiableList(customActions),
            reservePrevious = controller.reserves(RESERVE_PREVIOUS),
            reserveNext = controller.reserves(RESERVE_NEXT),
            revision = 0L,
        )
    }

    private fun removeSession(token: MediaSession.Token) {
        val record = sessions.remove(token) ?: return
        if (record.callbackRegistered) {
            try {
                record.controller.unregisterCallback(record.callback)
            } catch (_: RuntimeException) {
                // The session may have ended while its callback was being detached.
            }
            record.callbackRegistered = false
        }
    }

    private fun clearSessions() {
        sessions.keys.toList().forEach(::removeSession)
        activeOrder = emptyList()
    }

    private fun loseAccess() {
        IslandLog.log("media", "session access refused by the system")
        unregisterActiveListener()
        clearSessions()
        accessState = MediaAccessState.UNAVAILABLE
        publishSnapshot()
    }

    private fun MediaTransportAction.requiredPlaybackActionBit(): Long? = when (this) {
        MediaTransportAction.PLAY -> PlaybackState.ACTION_PLAY
        MediaTransportAction.PAUSE -> PlaybackState.ACTION_PAUSE
        MediaTransportAction.PLAY_PAUSE -> PlaybackState.ACTION_PLAY_PAUSE
        MediaTransportAction.NEXT -> PlaybackState.ACTION_SKIP_TO_NEXT
        MediaTransportAction.PREVIOUS -> PlaybackState.ACTION_SKIP_TO_PREVIOUS
        MediaTransportAction.REWIND -> PlaybackState.ACTION_REWIND
        MediaTransportAction.FAST_FORWARD -> PlaybackState.ACTION_FAST_FORWARD
        else -> null
    }

    private fun publishSnapshot() {
        val snapshot = activeOrder.mapNotNull { sessions[it]?.facts }
        listener.onSnapshot(
            Collections.unmodifiableList(snapshot),
            accessState,
        )
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == mainHandler.looper) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private inner class SessionRecord(
        val token: MediaSession.Token,
        val controller: MediaController,
    ) {
        var facts: MediaSessionFacts? = null
        var metadata: MediaMetadata? = null
        var callbackRegistered = false
        private var artworkFingerprint: Long? = null
        private var artwork: Bitmap? = null

        /**
         * The session's cover, bounded in size. The same Bitmap instance is returned for as long
         * as the published pixels stay the same, so facts compare equal across reads.
         */
        fun artworkFor(metadata: MediaMetadata?): Bitmap? {
            val published = metadata.bitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata.bitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata.bitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val fingerprint = published?.let(MediaArtwork::fingerprint)
            if (published == null || fingerprint == null) {
                artworkFingerprint = null
                artwork = null
            } else if (fingerprint != artworkFingerprint || artwork == null) {
                artwork = MediaArtwork.bounded(published)
                artworkFingerprint = fingerprint.takeIf { artwork != null }
            }
            return artwork
        }

        val callback = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) {
                if (sessions[token] !== this@SessionRecord) return
                this@SessionRecord.metadata = metadata
                refreshIfCurrent()
            }

            override fun onPlaybackStateChanged(state: PlaybackState?) = refreshIfCurrent()

            override fun onAudioInfoChanged(playbackInfo: MediaController.PlaybackInfo) =
                refreshIfCurrent()

            // The session says here whether the previous and next places are to be kept free.
            override fun onExtrasChanged(extras: Bundle?) = refreshIfCurrent()

            override fun onSessionDestroyed() {
                if (sessions[token] !== this@SessionRecord) return
                removeSession(token)
                activeOrder = activeOrder.filterNot { it == token }
                publishSnapshot()
                reconcileOnMain()
            }

            private fun refreshIfCurrent() {
                if (sessions[token] !== this@SessionRecord) return
                try {
                    refresh(this@SessionRecord, reloadMetadata = false)
                    publishSnapshot()
                } catch (_: SecurityException) {
                    loseAccess()
                } catch (_: RuntimeException) {
                    // The session died mid-read; its destruction callback cleans up.
                }
            }
        }
    }

    private companion object {
        // The keys a session sets to keep the previous or next place free while it has no such
        // command, as androidx.media MediaConstants names them.
        const val RESERVE_PREVIOUS = "android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_PREVIOUS"
        const val RESERVE_NEXT = "android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_NEXT"

        /**
         * One boolean out of the session's extras. The bundle comes from another app and can
         * fail to unpack, so it is read inside a catch and never kept.
         */
        fun MediaController.reserves(key: String): Boolean = try {
            extras?.getBoolean(key, false) == true
        } catch (revoked: SecurityException) {
            throw revoked
        } catch (_: RuntimeException) {
            false
        }

        fun isRemote(info: MediaController.PlaybackInfo): Boolean =
            info.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE

        fun MediaMetadata?.text(key: String): String? = try {
            this?.getText(key)?.toString()
        } catch (_: RuntimeException) {
            null
        }

        fun MediaMetadata?.long(key: String): Long? = try {
            if (this?.containsKey(key) == true) getLong(key) else null
        } catch (_: RuntimeException) {
            null
        }

        fun MediaMetadata?.bitmap(key: String): Bitmap? = try {
            this?.getBitmap(key)
        } catch (_: RuntimeException) {
            null
        }

        fun MediaController.hasSessionActivity(): Boolean = try {
            sessionActivity != null
        } catch (revoked: SecurityException) {
            throw revoked
        } catch (_: RuntimeException) {
            false
        }

        fun immutableActions(bits: Long): Set<MediaTransportAction> {
            val actions = buildSet {
                if (bits has PlaybackState.ACTION_PLAY) add(MediaTransportAction.PLAY)
                if (bits has PlaybackState.ACTION_PAUSE) add(MediaTransportAction.PAUSE)
                if (bits has PlaybackState.ACTION_PLAY_PAUSE) add(MediaTransportAction.PLAY_PAUSE)
                if (bits has PlaybackState.ACTION_STOP) add(MediaTransportAction.STOP)
                if (bits has PlaybackState.ACTION_SKIP_TO_NEXT) add(MediaTransportAction.NEXT)
                if (bits has PlaybackState.ACTION_SKIP_TO_PREVIOUS) add(MediaTransportAction.PREVIOUS)
                if (bits has PlaybackState.ACTION_FAST_FORWARD) add(MediaTransportAction.FAST_FORWARD)
                if (bits has PlaybackState.ACTION_REWIND) add(MediaTransportAction.REWIND)
                if (bits has PlaybackState.ACTION_SEEK_TO) add(MediaTransportAction.SEEK_TO)
                if (bits has PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM) add(MediaTransportAction.SKIP_TO_QUEUE_ITEM)
                if (bits has PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) add(MediaTransportAction.PLAY_FROM_MEDIA_ID)
                if (bits has PlaybackState.ACTION_PLAY_FROM_SEARCH) add(MediaTransportAction.PLAY_FROM_SEARCH)
                if (bits has PlaybackState.ACTION_PLAY_FROM_URI) add(MediaTransportAction.PLAY_FROM_URI)
                if (bits has PlaybackState.ACTION_PREPARE) add(MediaTransportAction.PREPARE)
                if (bits has PlaybackState.ACTION_PREPARE_FROM_MEDIA_ID) add(MediaTransportAction.PREPARE_FROM_MEDIA_ID)
                if (bits has PlaybackState.ACTION_PREPARE_FROM_SEARCH) add(MediaTransportAction.PREPARE_FROM_SEARCH)
                if (bits has PlaybackState.ACTION_PREPARE_FROM_URI) add(MediaTransportAction.PREPARE_FROM_URI)
                if (bits has PlaybackState.ACTION_SET_RATING) add(MediaTransportAction.SET_RATING)
                if (bits has PlaybackState.ACTION_SET_PLAYBACK_SPEED) add(MediaTransportAction.SET_PLAYBACK_SPEED)
            }
            return Collections.unmodifiableSet(actions)
        }

        private infix fun Long.has(action: Long): Boolean = this and action != 0L
    }
}

/** An immutable snapshot of fields explicitly published through one media session. */
internal data class MediaSessionFacts(
    /** Exact source identity; do not replace it with a package/title-derived key. */
    val token: MediaSession.Token,
    val packageName: String,
    val title: String?,
    val displayTitle: String?,
    val artist: String?,
    val album: String?,
    val displaySubtitle: String?,
    val displayDescription: String?,
    /** The player's own name for the item. Compared only, to tell one track from the next. */
    val mediaId: String? = null,
    val durationMs: Long?,
    /** URI published by the session; this adapter does not dereference it. */
    val artworkUri: String?,
    /** The published cover, at most [MediaArtwork.MAX_SIDE] on its longest side. Memory only. */
    val artwork: Bitmap?,
    /** Whether the session offers an activity to open; fetch it with [MediaSourceAdapter.sessionActivity]. */
    val hasSessionActivity: Boolean,
    val playbackState: Int?,
    val playbackPositionMs: Long?,
    val playbackSpeed: Float?,
    val playbackPositionUpdatedAtRealtimeMs: Long?,
    val playbackType: Int?,
    /** Actions currently advertised in PlaybackState; [MediaSourceAdapter.send] rechecks them. */
    val playbackActions: Set<MediaTransportAction>,
    val customActions: List<MediaCustomAction>,
    /** The session asks for the previous place to stay free while it has no previous command. */
    val reservePrevious: Boolean = false,
    val reserveNext: Boolean = false,
    /**
     * The volume of the device the session plays on, while that is not the phone: how it may be
     * set (a VolumeProvider.VOLUME_CONTROL_* value), its highest value and where it stands. All
     * three are null while the session plays on the phone.
     */
    val volumeControl: Int? = null,
    val volumeMax: Int? = null,
    val volume: Int? = null,
    /** Monotonic revision for changed facts during this active token's lifetime. */
    val revision: Long,
)

/** A button the session publishes itself, beyond the standard ones: like, shuffle, skip 30 seconds. */
internal data class MediaCustomAction(
    /** The session's own name for the command. Sent back to it as is and never logged. */
    val action: String,
    val name: String?,
    /** A drawable in the session's own package, or 0 when it gave none. */
    val iconResource: Int,
)

internal enum class MediaAccessState {
    STOPPED,
    AVAILABLE,
    UNAVAILABLE,
}

internal enum class MediaTransportAction {
    PLAY,
    PAUSE,
    PLAY_PAUSE,
    STOP,
    NEXT,
    PREVIOUS,
    FAST_FORWARD,
    REWIND,
    SEEK_TO,
    SKIP_TO_QUEUE_ITEM,
    PLAY_FROM_MEDIA_ID,
    PLAY_FROM_SEARCH,
    PLAY_FROM_URI,
    PREPARE,
    PREPARE_FROM_MEDIA_ID,
    PREPARE_FROM_SEARCH,
    PREPARE_FROM_URI,
    SET_RATING,
    SET_PLAYBACK_SPEED,
}
