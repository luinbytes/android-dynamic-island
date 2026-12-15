package dev.luinbytes.dynamicisland.sources.media

import dev.luinbytes.dynamicisland.core.IslandProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPlaybackTest {
    @Test
    fun phasesFollowPlaybackStates() {
        assertEquals(MediaPhase.PAUSED, MediaPhase.of(2))
        assertEquals(MediaPhase.PLAYING, MediaPhase.of(3))
        assertEquals(MediaPhase.PLAYING, MediaPhase.of(4))
        assertEquals(MediaPhase.PLAYING, MediaPhase.of(5))
        assertEquals(MediaPhase.BUSY, MediaPhase.of(6))
        listOf(9, 10, 11).forEach { assertEquals(MediaPhase.BUSY, MediaPhase.of(it)) }
        // None, stopped, error, connecting and a missing state are not shown.
        listOf(0, 1, 7, 8, null).forEach { assertFalse(MediaPhase.of(it).shown) }
        assertTrue(MediaPhase.BUSY.active)
        assertFalse(MediaPhase.PAUSED.active)
    }

    @Test
    fun progressNeedsDurationAndPosition() {
        assertNull(progress(position = 5_000L, duration = null))
        assertNull(progress(position = 5_000L, duration = 0L))
        assertNull(progress(position = null, duration = 60_000L))
        assertNull(progress(position = -1L, duration = 60_000L))
    }

    @Test
    fun progressOnlyAdvancesWhilePlaying() {
        assertEquals(1.5f, progress(phase = MediaPhase.PLAYING, speed = 1.5f)!!.speed)
        assertEquals(0f, progress(phase = MediaPhase.PAUSED, speed = 1f)!!.speed)
        assertEquals(0f, progress(phase = MediaPhase.BUSY, speed = 1f)!!.speed)
        // Players that forget to set a speed still move at normal pace.
        assertEquals(1f, progress(phase = MediaPhase.PLAYING, speed = 0f)!!.speed)
        assertEquals(1f, progress(phase = MediaPhase.PLAYING, speed = null)!!.speed)
    }

    @Test
    fun progressRepairsBadTimestampsAndPositions() {
        assertEquals(NOW, progress(updated = null)!!.updatedElapsedRealtime)
        assertEquals(NOW, progress(updated = 0L)!!.updatedElapsedRealtime)
        assertEquals(NOW, progress(updated = NOW + 9_000L)!!.updatedElapsedRealtime)
        assertEquals(NOW - 400L, progress(updated = NOW - 400L)!!.updatedElapsedRealtime)
        assertEquals(60_000L, progress(position = 75_000L, duration = 60_000L)!!.positionMs)
    }

    @Test
    fun settleKeepsThePublishedProgressWhenAReportOnlyRestatesIt() {
        val published = playback(position = 10_000L, updated = 1_000L)
        val tick = playback(position = 11_020L, updated = 2_000L)
        assertSame(published, MediaPlayback.settle(published, tick))
    }

    @Test
    fun settleAcceptsSeeksAndStateChanges() {
        val published = playback(position = 10_000L, updated = 1_000L)
        val seek = playback(position = 40_000L, updated = 2_000L)
        assertSame(seek, MediaPlayback.settle(published, seek))

        val paused = playback(position = 11_000L, updated = 2_000L, speed = 0f)
        assertSame(paused, MediaPlayback.settle(published, paused))

        val nextTrack = playback(position = 11_000L, updated = 2_000L, duration = 90_000L)
        assertSame(nextTrack, MediaPlayback.settle(published, nextTrack))

        val noLongerSeekable = playback(position = 11_000L, updated = 2_000L, seekable = false)
        assertSame(noLongerSeekable, MediaPlayback.settle(published, noLongerSeekable))

        assertNull(MediaPlayback.settle(published, null))
        assertSame(published, MediaPlayback.settle(null, published))
    }

    @Test
    fun settleKeepsAPausedPositionUntilItMoves() {
        val published = playback(position = 10_000L, updated = 1_000L, speed = 0f)
        val restated = playback(position = 10_000L, updated = 50_000L, speed = 0f)
        assertSame(published, MediaPlayback.settle(published, restated))
        val scrubbed = playback(position = 30_000L, updated = 50_000L, speed = 0f)
        assertNotSame(published, MediaPlayback.settle(published, scrubbed))
    }

    @Test
    fun quietSinceTrustsOnlyBelievableTimestamps() {
        assertEquals(NOW - 3_600_000L, MediaPlayback.quietSince(NOW - 3_600_000L, NOW))
        assertEquals(NOW, MediaPlayback.quietSince(null, NOW))
        assertEquals(NOW, MediaPlayback.quietSince(0L, NOW))
        assertEquals(NOW, MediaPlayback.quietSince(NOW + 1L, NOW))
    }

    private fun progress(
        phase: MediaPhase = MediaPhase.PLAYING,
        position: Long? = 5_000L,
        duration: Long? = 60_000L,
        speed: Float? = 1f,
        updated: Long? = NOW,
    ) = MediaPlayback.progress(phase, position, duration, speed, updated, seekable = true, now = NOW)

    private fun playback(
        position: Long,
        updated: Long,
        speed: Float = 1f,
        duration: Long = 60_000L,
        seekable: Boolean = true,
    ) = IslandProgress.Playback(position, duration, speed, updated, seekable)

    private companion object {
        const val NOW = 5_000_000L
    }
}
