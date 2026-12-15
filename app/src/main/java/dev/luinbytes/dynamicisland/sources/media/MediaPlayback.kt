package dev.luinbytes.dynamicisland.sources.media

import dev.luinbytes.dynamicisland.core.IslandProgress
import kotlin.math.abs

/** How a session's playback state matters to the Island. Values mirror PlaybackState.STATE_*. */
internal enum class MediaPhase {
    /** Stopped, errored, connecting or unknown: not worth a slot. */
    ABSENT,
    PAUSED,
    PLAYING,

    /** Buffering, seeking or skipping: about to play, but the position is not advancing. */
    BUSY;

    val shown: Boolean get() = this != ABSENT
    val active: Boolean get() = this == PLAYING || this == BUSY

    companion object {
        fun of(playbackState: Int?): MediaPhase = when (playbackState) {
            STATE_PAUSED -> PAUSED
            STATE_PLAYING, STATE_FAST_FORWARDING, STATE_REWINDING -> PLAYING
            STATE_BUFFERING,
            STATE_SKIPPING_TO_PREVIOUS,
            STATE_SKIPPING_TO_NEXT,
            STATE_SKIPPING_TO_QUEUE_ITEM -> BUSY
            else -> ABSENT
        }

        private const val STATE_PAUSED = 2
        private const val STATE_PLAYING = 3
        private const val STATE_FAST_FORWARDING = 4
        private const val STATE_REWINDING = 5
        private const val STATE_BUFFERING = 6
        private const val STATE_SKIPPING_TO_PREVIOUS = 9
        private const val STATE_SKIPPING_TO_NEXT = 10
        private const val STATE_SKIPPING_TO_QUEUE_ITEM = 11
    }
}

internal object MediaPlayback {
    /** A paused session leaves the Island after this long and returns when it plays again. */
    const val PAUSE_GRACE_MS = 120_000L

    /** Players that report their position every second drift by less than this between reports. */
    private const val POSITION_TOLERANCE_MS = 1_500L

    /**
     * Builds the progress to publish, or null when the session gives no usable position. Some
     * players report a speed of zero while playing; the renderer would then freeze the bar.
     */
    fun progress(
        phase: MediaPhase,
        positionMs: Long?,
        durationMs: Long?,
        speed: Float?,
        updatedElapsedRealtime: Long?,
        seekable: Boolean,
        now: Long,
    ): IslandProgress.Playback? {
        if (durationMs == null || durationMs <= 0L) return null
        if (positionMs == null || positionMs < 0L) return null
        val effectiveSpeed = when {
            phase != MediaPhase.PLAYING -> 0f
            speed == null || speed == 0f || speed.isNaN() -> 1f
            else -> speed
        }
        // A missing or future timestamp would make the renderer extrapolate from nonsense.
        val updated = updatedElapsedRealtime?.takeIf { it in 1L..now } ?: now
        return IslandProgress.Playback(
            positionMs = positionMs.coerceAtMost(durationMs),
            durationMs = durationMs,
            speed = effectiveSpeed,
            updatedElapsedRealtime = updated,
            seekable = seekable,
        )
    }

    /**
     * Returns [previous] when [next] only restates where the renderer already knows playback to
     * be, so a player that reports its position every second does not cause a publish each time.
     */
    fun settle(previous: IslandProgress.Playback?, next: IslandProgress.Playback?): IslandProgress.Playback? {
        if (previous == null || next == null) return next
        if (previous.durationMs != next.durationMs ||
            previous.speed != next.speed ||
            previous.seekable != next.seekable
        ) {
            return next
        }
        val expected = previous.positionMs +
            ((next.updatedElapsedRealtime - previous.updatedElapsedRealtime) * previous.speed).toLong()
        return if (abs(expected - next.positionMs) <= POSITION_TOLERANCE_MS) previous else next
    }

    /**
     * When a session that is not playing should count as having gone quiet. The player's own
     * timestamp is used when it is believable, so a session found already paused for an hour is
     * not shown for another two minutes.
     */
    fun quietSince(updatedElapsedRealtime: Long?, now: Long): Long =
        updatedElapsedRealtime?.takeIf { it in 1L..now } ?: now
}
