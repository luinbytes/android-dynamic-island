package dev.luinbytes.dynamicisland.sources.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which headset level the pull down glance shows, and when it lets go of one. */
class HeadsetLevelsTest {
    private val buds = "Pixel Buds Pro"
    private val window = DeviceAlertPolicy.BATTERY_WINDOW_MS

    @Test
    fun aConnectedHeadsetShowsTheLevelItReported() {
        val levels = HeadsetLevels()
        levels.onLevel(" pixel buds pro ", 60, listOf(buds), 0L)
        assertEquals("the name is matched as the pop up matches it", 60, levels.level(listOf(buds)))
        levels.onLevel(buds, 55, listOf(buds), 1_000L)
        assertEquals(55, levels.level(listOf(buds)))
    }

    @Test
    fun aDeviceThePhoneDoesNotPlayThroughIsLeftOut() {
        val levels = HeadsetLevels()
        levels.onLevel("Galaxy Watch", 40, listOf(buds), 0L)
        levels.onConnected(listOf(buds), window + 1L)
        assertNull(levels.level(listOf(buds)))
        assertNull("not even later", levels.level(listOf(buds, "Galaxy Watch")))
    }

    @Test
    fun aLevelThatComesJustBeforeItsHeadsetIsKeptForAMoment() {
        val levels = HeadsetLevels()
        levels.onLevel(buds, 70, emptyList(), 0L)
        assertNull(levels.level(emptyList()))
        levels.onConnected(listOf(buds), window)
        assertEquals(70, levels.level(listOf(buds)))

        val late = HeadsetLevels()
        late.onLevel(buds, 70, emptyList(), 0L)
        late.onConnected(listOf(buds), window + 1L)
        assertNull(late.level(listOf(buds)))
    }

    @Test
    fun aHeadsetThatLeavesTakesItsLevelWithIt() {
        val levels = HeadsetLevels()
        levels.onLevel(buds, 60, listOf(buds), 0L)
        levels.onConnected(emptyList(), 1_000L)
        levels.onConnected(listOf(buds), 2_000L)
        assertNull("it has to say again", levels.level(listOf(buds)))
    }

    @Test
    fun clearForgetsEverything() {
        val levels = HeadsetLevels()
        levels.onLevel(buds, 60, listOf(buds), 0L)
        levels.onLevel("Other", 10, listOf(buds), 0L)
        levels.clear()
        levels.onConnected(listOf(buds, "Other"), 1L)
        assertNull(levels.level(listOf(buds, "Other")))
    }
}
