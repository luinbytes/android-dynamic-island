package dev.luinbytes.dynamicisland.sources.media

import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.MediaSessionFacts

/**
 * What tells one track from the next: the player's own name for it, the title and the artist.
 * Compared only. It is never drawn and never logged.
 */
internal data class MediaTrack(val mediaId: String?, val title: String, val artist: String?) {
    companion object {
        /** The track [facts] report, or null while the player has not said what it is. */
        fun of(facts: MediaSessionFacts): MediaTrack? =
            facts.trackTitle()?.let { MediaTrack(facts.mediaId, it, facts.trackArtist()) }
    }
}

/** The title of the track: the one the session asks to be shown, else its own. Null for none. */
internal fun MediaSessionFacts.trackTitle(): String? = displayTitle.clean() ?: title.clean()

/** Who the track is by, or the next best line the session offers. Null for none. */
internal fun MediaSessionFacts.trackArtist(): String? = artist.clean() ?: displaySubtitle.clean() ?: album.clean()

private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/**
 * Tells a new track from the same one reported again, for one appearance of a session in the
 * Island. It remembers the track it last heard playing. A new appearance starts with none, so
 * its first track is never news: the Island arriving already shows it.
 */
internal class TrackChanges {
    private var heard: MediaTrack? = null

    /**
     * True when [facts] report a playing track other than the one last heard. A pause, a seek,
     * a cover that arrives late or the same track posted again is not news. A track picked
     * while paused is, once it plays.
     */
    fun isNewTrack(facts: MediaSessionFacts): Boolean {
        val track = MediaTrack.of(facts) ?: return false
        val before = heard
        if (before != null && !MediaPhase.of(facts.playbackState).active) return false
        heard = track
        return before != null && before != track
    }
}

/**
 * The song peek: when the track changes, the music pill widens for a moment to name it and
 * settles back. It is a pop up of the playing source, the way a new stage of a live activity
 * is, so it waits for nothing and holds nothing up. A peek that cannot show now is let go: the
 * card already names the track, and a late one is worse than none.
 */
internal object SongPeek {
    /** About two seconds at the default pop up length, which scales it as it scales every pop up. */
    const val DURATION_MS = 1_500L

    /** One peek per source, so a quick run of skips replaces it in place. */
    private fun alertId(sourceId: String): String = "media-peek:$sourceId"

    /**
     * Shows the peek of [sourceId], whose [content] holds the new track. Returns why it did
     * not, or null when it did. The reasons name rules, never the track.
     */
    fun show(sourceId: String, content: IslandContent, enabled: Boolean): String? {
        val id = alertId(sourceId)
        val snapshot = IslandStateEngine.snapshot
        when {
            !enabled -> return "turned off"
            snapshot.expandedSourceId != null -> return "a card is open"
            snapshot.selectedId != sourceId -> return "something else has the pill"
            IslandStateEngine.alerts.any { it.id != id } -> return "another pop up is up or waiting"
            IslandStateEngine.isHeld -> return "a finger is on the Island"
        }
        // The engine refuses an ordinary pop up while the fullscreen rule holds them back.
        return if (IslandStateEngine.postAlert(alert(sourceId, content))) null else "held back by the fullscreen rule"
    }

    /** Gives a peek that is up or waiting the cover that arrived after it. */
    fun refresh(sourceId: String, content: IslandContent) {
        val id = alertId(sourceId)
        val peek = IslandStateEngine.alerts.firstOrNull { it.id == id } ?: return
        if (peek.content.artwork === content.artwork) return
        IslandStateEngine.postAlert(alert(sourceId, content))
    }

    /** The peek of [sourceId] at [content]: a glance, so nothing to press. Pulling it down opens the music card. */
    fun alert(sourceId: String, content: IslandContent) = IslandAlert(
        id = alertId(sourceId),
        content = content.copy(actions = emptyList()),
        durationMillis = DURATION_MS,
        // The player has made the only sound this needs.
        haptic = IslandHaptic.NONE,
        sourceId = sourceId,
    )
}
