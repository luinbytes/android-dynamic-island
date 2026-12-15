package dev.luinbytes.dynamicisland.ui.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bars beside the camera: a drawing driven by what the player reports, kept within bounds. */
class WaveformTest {
    private val seeds = listOf(0, 1, -1, 42, "Night Drive".hashCode(), Int.MAX_VALUE, Int.MIN_VALUE)
    private val beats = (0..4000).map { it * 0.0173f }

    @Test
    fun aDancingBarAlwaysStaysWithinItsBounds() {
        for (seed in seeds) for (i in 0 until 5) for (beat in beats) {
            val level = waveLevel(i, beat, seed, busy = false)
            assertTrue("bar $i seed $seed beat $beat gave $level", level in WAVE_MIN..WAVE_MAX)
        }
    }

    @Test
    fun aWaitingPlayerShowsALowRipple() {
        var highest = 0f
        var lowest = 1f
        for (i in 0 until 5) for (beat in beats) {
            val level = waveLevel(i, beat, 42, busy = true)
            highest = maxOf(highest, level)
            lowest = minOf(lowest, level)
        }
        assertTrue("highest was $highest", highest < 0.65f)
        assertTrue("lowest was $lowest", lowest >= 0.25f)
        assertTrue("the crest is worth seeing", highest > 0.55f)
    }

    @Test
    fun theRippleTravelsFromLeftToRight() {
        // The time at which each bar first reaches its top comes later for each bar to the right.
        fun crest(i: Int) = beats.first { waveLevel(i, it, 0, busy = true) > 0.59f }
        val crests = (0 until 5).map(::crest).take(3)
        assertEquals(crests.sorted(), crests)
        assertTrue(crests[0] < crests[1] && crests[1] < crests[2])
    }

    @Test
    fun theRippleIsTheSameForEveryTrack() {
        for (i in 0 until 5) assertEquals(waveLevel(i, 1.3f, 1, busy = true), waveLevel(i, 1.3f, 987654, busy = true), 0f)
    }

    @Test
    fun theSameTrackAlwaysDancesTheSameWay() {
        for (seed in seeds) for (i in 0 until 5) {
            assertEquals(waveLevel(i, 2.5f, seed, busy = false), waveLevel(i, 2.5f, seed, busy = false), 0f)
        }
    }

    @Test
    fun twoTracksDanceDifferently() {
        val one = (0 until 5).map { waveLevel(it, 2.5f, "One".hashCode(), busy = false) }
        val two = (0 until 5).map { waveLevel(it, 2.5f, "Two".hashCode(), busy = false) }
        assertNotEquals(one, two)
        // Not just one bar by a hair: the patterns are visibly apart at most moments.
        val apart = beats.take(400).count { beat ->
            (0 until 5).sumOf { kotlin.math.abs(waveLevel(it, beat, 1, false) - waveLevel(it, beat, 2, false)).toDouble() } > 0.3
        }
        assertTrue("apart at $apart of 400 moments", apart > 240)
    }

    @Test
    fun theBarsMoveEnoughToReadAsDancing() {
        for (seed in seeds) for (i in 0 until 5) {
            val levels = beats.take(600).map { waveLevel(i, it, seed, busy = false) }
            assertTrue("bar $i seed $seed", levels.max() - levels.min() > 0.45f)
        }
    }

    @Test
    fun aBarIndexOutsideTheFiveWrapsInsteadOfCrashing() {
        assertEquals(waveLevel(0, 1f, 3, false), waveLevel(5, 1f, 3, false), 0f)
        assertEquals(waveLevel(4, 1f, 3, false), waveLevel(-1, 1f, 3, false), 0f)
        assertEquals(waveRest(1), waveRest(6), 0f)
    }

    @Test
    fun theRateFollowsTheSpeedButNeverTurnsFrantic() {
        assertEquals(1f, waveRate(1f), 0f)
        assertEquals(0.8f, waveRate(0.5f), 1e-6f)
        assertEquals(1.4f, waveRate(2f), 1e-6f)
        assertEquals(1.4f, waveRate(16f), 1e-6f)
        assertEquals(0.8f, waveRate(0f), 1e-6f)
        assertEquals(1f, waveRate(Float.NaN), 0f)
        var last = 0f
        for (step in 2..8) {
            val rate = waveRate(step * 0.25f)
            assertTrue(rate > last)
            last = rate
        }
    }

    @Test
    fun restingBarsAreShortAndNotAllAlike() {
        val rest = (0 until 5).map(::waveRest)
        assertTrue(rest.all { it in 0.2f..1f })
        assertTrue(rest.toSet().size >= 4)
    }
}
