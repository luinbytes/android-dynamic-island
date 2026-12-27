package dev.luinbytes.dynamicisland.statusbar

import android.annotation.SuppressLint
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs in a process of its own that Shizuku starts with shell rights, never in the app. It does
 * what an app may not: hide the clock and icons of the phone's status bar, press the few
 * switches of [PhoneSwitch], and list the saved networks.
 *
 * Android ties the hiding to [token], an object of this process, and undoes it by itself when
 * the process is gone. This process ends with the app that asked ([owner]), so a crash, an
 * update or an uninstall of Island always brings the phone's own bar back.
 *
 * There is no hidden API limit here, but the names below can still change with an Android
 * version. Whatever fails is returned as text, and the app then leaves the phone's bar alone.
 */
@RequiresApi(Build.VERSION_CODES.S)
@SuppressLint("PrivateApi")
internal class StatusBarControlService : IStatusBarControl.Stub() {
    private val token = Binder()
    private var owner: IBinder? = null
    private val ownerDied = IBinder.DeathRecipient { exitProcess(0) }

    override fun destroy() {
        restore()
        exitProcess(0)
    }

    @Synchronized
    override fun hide(owner: IBinder): String? = attempt {
        if (this.owner !== owner) {
            owner.linkToDeath(ownerDied, 0)
            this.owner = owner
        }
        disable(HIDDEN)
    }

    @Synchronized
    override fun restore(): String? = attempt {
        disable(NOTHING)
    }

    /** Not synchronized: a switch that hangs must not keep the phone's bar from coming back. */
    override fun setSwitch(which: Int, value: Int): String? = attempt {
        run(PhoneSwitch.of(which)?.command(value, Build.VERSION.SDK_INT) ?: error("no such switch"), ProcessBuilder.Redirect.to(NOWHERE))
    }

    /** Not synchronized either. */
    override fun savedNetworks(): String? {
        var printed: String? = null
        attempt {
            // Read once it has ended. A list too long for the pipe never ends, and is given up on.
            printed = run(SavedNetworks.COMMAND, ProcessBuilder.Redirect.PIPE).inputStream.bufferedReader().readText()
        }
        return printed
    }

    private fun run(command: List<String>, output: ProcessBuilder.Redirect): Process {
        val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output).start()
        if (!process.waitFor(COMMAND_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            error("no answer")
        }
        if (process.exitValue() != 0) error("exit ${process.exitValue()}")
        return process
    }

    private inline fun attempt(block: () -> Unit): String? = try {
        block()
        null
    } catch (error: InvocationTargetException) {
        (error.cause ?: error).toString()
    } catch (error: ReflectiveOperationException) {
        error.toString()
    } catch (error: RemoteException) {
        error.toString()
    } catch (error: IOException) {
        error.toString()
    } catch (error: RuntimeException) {
        error.toString()
    }

    private fun disable(what: Int) = statusBar { service ->
        getMethod("disable", Int::class.javaPrimitiveType, IBinder::class.java, String::class.java)
            .invoke(service, what, token, "com.android.shell")
    }

    private inline fun statusBar(call: Class<*>.(service: Any?) -> Unit) {
        val stub = Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
        val service = stub.getMethod("asInterface", IBinder::class.java).invoke(null, systemService("statusbar"))
        Class.forName("com.android.internal.statusbar.IStatusBarService").call(service)
    }

    private fun systemService(name: String): IBinder =
        Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name) as? IBinder
            ?: error("no $name service")

    private companion object {
        const val NOTHING = 0
        const val COMMAND_SECONDS = 5L
        val NOWHERE = File("/dev/null")

        /**
         * The `View.STATUS_BAR_DISABLE_*` flags for notification icons, system icons, clock and
         * the ongoing call chip. The shade still pulls down and banners still show.
         */
        const val HIDDEN = 0x00020000 or 0x00100000 or 0x00800000 or 0x04000000
    }
}
