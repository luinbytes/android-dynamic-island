package dev.luinbytes.dynamicisland.sources.notification

import org.junit.Assert.assertEquals
import org.junit.Test

class PublishPacerTest {
    @Test
    fun firstPublishIsImmediate() {
        assertEquals(0L, PublishPacer().delayBefore(123L))
    }

    @Test
    fun publishesInsideTheGapWaitForTheRemainder() {
        val pacer = PublishPacer(minGapMillis = 250L)
        pacer.published(1_000L)
        assertEquals(250L, pacer.delayBefore(1_000L))
        assertEquals(100L, pacer.delayBefore(1_150L))
        assertEquals(0L, pacer.delayBefore(1_250L))
        assertEquals(0L, pacer.delayBefore(9_000L))
    }

    @Test
    fun aBurstNeverPublishesMoreThanFourTimesASecond() {
        val pacer = PublishPacer()
        var publishes = 0
        var pendingAt: Long? = null
        // A post every 10 ms for one second, with the trailing publish the source schedules.
        for (now in 0L..1_000L step 10L) {
            pendingAt?.let { due ->
                if (now >= due) {
                    pacer.published(now)
                    publishes++
                    pendingAt = null
                }
            }
            val wait = pacer.delayBefore(now)
            if (wait <= 0L) {
                pacer.published(now)
                publishes++
            } else if (pendingAt == null) {
                pendingAt = now + wait
            }
        }
        assertEquals(5, publishes)
    }
}
