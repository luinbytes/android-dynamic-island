package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Looper
import dev.luinbytes.dynamicisland.core.IslandLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * When a camera or the microphone counts as in use: after a full second without a break, so a
 * glance by face unlock moves nothing, and no longer the moment it ends.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SensorUseTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val reported = ArrayList<Boolean>()
    private val signals = DeviceSignals(app, onAudioOutput = {}, onChanged = {}, onSensorsInUse = { reported += it })
    private val audio = shadowOf(app.getSystemService(AudioManager::class.java))

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    private fun record(vararg sources: Int) {
        val configs = sources.mapIndexed { index, source -> audio.createActiveRecordingConfiguration(index + 1, source, "some.app") }
        audio.setActiveRecordingConfigurations(configs, true)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After
    fun tearDown() {
        signals.stop()
    }

    @Test
    fun useCountsOnlyAfterAFullSecondWithoutABreak() {
        val use = SensorUse()
        assertFalse(use.inUse(0L))
        assertNull(use.dueInMs(0L))

        use.onReading(true, 1_000L)
        assertFalse(use.inUse(1_000L))
        assertEquals(1_000L, use.dueInMs(1_000L))
        // Still in use, reported again: the second keeps running from the first report.
        use.onReading(true, 1_600L)
        assertFalse(use.inUse(1_999L))
        assertEquals(1L, use.dueInMs(1_999L))
        assertTrue(use.inUse(2_000L))
        assertNull(use.dueInMs(2_000L))
        assertTrue(use.inUse(60_000L))
    }

    @Test
    fun theEndOfUseCountsAtOnceAndABreakStartsTheSecondAgain() {
        val use = SensorUse()
        use.onReading(true, 1_000L)
        use.onReading(false, 1_400L)
        // Face unlock: half a second of camera, never in use.
        assertFalse(use.inUse(2_500L))
        assertNull(use.dueInMs(2_500L))

        use.onReading(true, 3_000L)
        assertTrue(use.inUse(4_000L))
        use.onReading(false, 4_001L)
        assertFalse(use.inUse(4_001L))

        use.onReading(true, 4_100L)
        assertFalse(use.inUse(4_900L))
        assertTrue(use.inUse(5_100L))
    }

    @Test
    fun onlyRecordingFromARealMicrophoneCounts() {
        for (source in listOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.UNPROCESSED,
        )) {
            assertTrue("$source", SensorUse.usesMicrophone(source))
        }
        // The always listening hotword detector and a recording of what the phone itself plays.
        assertFalse(SensorUse.usesMicrophone(1999))
        assertFalse(SensorUse.usesMicrophone(MediaRecorder.AudioSource.REMOTE_SUBMIX))
        assertFalse(SensorUse.usesMicrophone(MediaRecorder.AudioSource.VOICE_DOWNLINK))
    }

    @Test
    fun nothingIsWatchedUntilAskedFor() {
        signals.start()
        assertFalse(signals.sensorsWatched)
        record(MediaRecorder.AudioSource.MIC)
        pass(5_000L)
        assertTrue(reported.isEmpty())
        assertFalse(signals.sensorsInUse)
    }

    @Test
    fun aRecordingIsReportedAfterASecondAndItsEndAtOnce() {
        signals.watchSensors(true)
        signals.start()
        assertTrue(signals.sensorsWatched)

        record(MediaRecorder.AudioSource.MIC)
        pass(999L)
        assertTrue(reported.isEmpty())
        pass(1L)
        assertEquals(listOf(true), reported)
        assertTrue(signals.sensorsInUse)

        record()
        assertEquals(listOf(true, false), reported)
        assertFalse(signals.sensorsInUse)
    }

    @Test
    fun aGlanceShorterThanASecondIsNeverReported() {
        signals.watchSensors(true)
        signals.start()
        record(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        pass(600L)
        record()
        pass(5_000L)
        assertTrue(reported.isEmpty())
    }

    @Test
    fun aRecordingThatIsNotAMicrophoneIsNotUse() {
        signals.watchSensors(true)
        signals.start()
        record(1999)
        pass(5_000L)
        assertTrue(reported.isEmpty())
    }

    @Test
    fun aRecordingAlreadyRunningWhenTheWatchStartsCountsAfterItsSecond() {
        record(MediaRecorder.AudioSource.MIC)
        signals.watchSensors(true)
        signals.start()
        pass(1_000L)
        assertEquals(listOf(true), reported)
    }

    @Test
    fun turningTheWatchOffSaysNothingIsInUseAndStopsListening() {
        signals.watchSensors(true)
        signals.start()
        record(MediaRecorder.AudioSource.MIC)
        pass(1_000L)
        assertEquals(listOf(true), reported)

        signals.watchSensors(false)
        assertEquals(listOf(true, false), reported)
        assertFalse(signals.sensorsWatched)
        record()
        record(MediaRecorder.AudioSource.MIC)
        pass(5_000L)
        assertEquals(listOf(true, false), reported)
    }

    @Test
    fun theLogKeepsNoHistoryOfUse() {
        // Re pinned: the log used to hold one line per change, "sensor use inUse=...". Each line
        // carries the time, so that was a list of when the microphone was in use, kept and copied
        // with the debug report. Only that the watch is on is written now.
        IslandLog.clear()
        signals.watchSensors(true)
        signals.start()
        record(MediaRecorder.AudioSource.MIC)
        pass(1_000L)
        assertEquals(listOf(true), reported)
        record()
        pass(5_000L)
        assertEquals(listOf(true, false), reported)
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, log.contains("sensor use watch on"))
        assertFalse(log, log.contains("inUse"))
        assertFalse(log, log.contains("microphone=true"))
        assertFalse(log, log.contains("camera=true"))
        assertFalse(log, log.contains("some.app"))
    }
}
