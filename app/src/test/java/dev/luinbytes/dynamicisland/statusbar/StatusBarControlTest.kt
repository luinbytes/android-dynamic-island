package dev.luinbytes.dynamicisland.statusbar

import android.app.Application
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import androidx.compose.runtime.MutableState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import rikka.shizuku.Shizuku
import java.time.Duration
import java.util.Collections
import java.util.concurrent.ExecutorService

/** Sets what only Shizuku can: that it runs and lets Island in. */
internal fun setShizuku(state: ShizukuState) {
    val field = StatusBarControl::class.java.getDeclaredField("shizuku\$delegate").apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    (field.get(StatusBarControl) as MutableState<ShizukuState>).value = state
}

/** Asking the helper, which Shizuku starts, to press switches and hide the bar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StatusBarControlTest {
    private val sent: MutableList<String> = Collections.synchronizedList(ArrayList())

    private val helper = object : IStatusBarControl.Stub() {
        override fun destroy() = Unit
        override fun hide(owner: IBinder?): String? {
            sent += "hide"
            return null
        }
        override fun restore(): String? = null
        override fun setSwitch(which: Int, value: Int): String? {
            sent += "$which=$value"
            return null
        }
        override fun savedNetworks(): String? = null
    }

    /** A Shizuku that takes every call and never starts the helper by itself. */
    private class SlowShizuku : Binder() {
        var calls = 0

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            calls++
            reply?.writeNoException()
            reply?.writeInt(0)
            return true
        }
    }

    private val running = SlowShizuku()

    private fun <T> read(name: String): T {
        val field = StatusBarControl::class.java.getDeclaredField(name).apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return field.get(StatusBarControl) as T
    }

    @Before
    fun setUp() {
        Shizuku.onBinderReceived(null, null)
        StatusBarControl.start(RuntimeEnvironment.getApplication()) {}
        setShizuku(ShizukuState.READY)
    }

    @After
    fun tearDown() {
        StatusBarControl.release()
        setShizuku(ShizukuState.NOT_RUNNING)
        Shizuku.onBinderReceived(null, null)
    }

    private fun shizukuRuns() = Shizuku.onBinderReceived(running, RuntimeEnvironment.getApplication().packageName)

    private fun theHelperConnects() {
        read<ServiceConnection>("connection").onServiceConnected(ComponentName("a", "b"), helper)
        // What is asked of the helper leaves from threads of their own, in order.
        read<ExecutorService>("calls").submit {}.get()
        read<ExecutorService>("presses").submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun after(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private fun asked(switch: PhoneSwitch, value: Int = 1) = "${switch.id}=$value"

    @Test
    fun aPressThatWasTakenIsSentWhenTheHelperConnects() {
        shizukuRuns()
        assertTrue(StatusBarControl.press(PhoneSwitch.WIFI, 1))
        assertTrue(sent.isEmpty())
        theHelperConnects()
        assertEquals(listOf(asked(PhoneSwitch.WIFI)), sent.toList())
    }

    @Test
    fun aPressReportedAsNotDoneIsNeverSentLater() {
        // Shizuku has gone and its death notice is still on the way.
        assertFalse(StatusBarControl.press(PhoneSwitch.WIFI, 1))
        theHelperConnects()
        assertEquals(emptyList<String>(), sent.toList())
    }

    @Test
    fun everyPressThatWasTakenIsSent() {
        shizukuRuns()
        assertTrue(StatusBarControl.press(PhoneSwitch.WIFI, 1))
        assertTrue(StatusBarControl.press(PhoneSwitch.BLUETOOTH, 1))
        assertTrue(StatusBarControl.press(PhoneSwitch.WIFI, 0))
        theHelperConnects()
        assertEquals("the last wish for each switch", listOf(asked(PhoneSwitch.WIFI, 0), asked(PhoneSwitch.BLUETOOTH)), sent.toList())
    }

    @Test
    fun shizukuDyingBeforeTheHelperConnectedLeavesTheSwitchesUsable() {
        shizukuRuns()
        assertTrue(StatusBarControl.press(PhoneSwitch.WIFI, 1))

        Shizuku.onBinderReceived(null, null)
        StatusBarControl.refresh()
        shizukuRuns()
        setShizuku(ShizukuState.READY)
        val before = running.calls

        assertTrue(StatusBarControl.press(PhoneSwitch.BLUETOOTH, 1))
        assertTrue("Shizuku is asked for the helper again", running.calls > before)
        theHelperConnects()
        assertEquals("and the old press is not sent late", listOf(asked(PhoneSwitch.BLUETOOTH)), sent.toList())
    }

    @Test
    fun aHelperThatNeverStartsIsAskedForAgain() {
        shizukuRuns()
        assertTrue(StatusBarControl.press(PhoneSwitch.WIFI, 1))
        val first = running.calls
        after(5L)
        assertTrue(StatusBarControl.press(PhoneSwitch.AIRPLANE, 1))
        assertEquals("not while it may still be starting", first, running.calls)

        after(40L)
        assertTrue(StatusBarControl.press(PhoneSwitch.BLUETOOTH, 1))
        assertTrue(running.calls > first)
        theHelperConnects()
        assertEquals("the presses that were given up on stay so", listOf(asked(PhoneSwitch.BLUETOOTH)), sent.toList())
    }

    @Test
    fun aBarToBeHiddenAsksAgainForAHelperThatNeverStartedButNotForEver() {
        shizukuRuns()
        StatusBarControl.setHidden(true)
        val asks = ArrayList<Int>()
        repeat(6) {
            asks += running.calls
            after(40L)
        }
        assertEquals("three more tries", 4, asks.distinct().size)
        theHelperConnects()
        assertEquals(listOf("hide"), sent.toList())
    }
}
