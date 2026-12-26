package dev.luinbytes.dynamicisland.statusbar

import android.annotation.SuppressLint
import android.app.TaskInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import androidx.annotation.RequiresApi
import java.lang.reflect.InvocationTargetException
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs in a process of its own that Shizuku starts with shell rights, never in the app. It does
 * two things an app may not: hide the clock and icons of the phone's status bar, and read which
 * colour the app on screen wants for them.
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
    private var owner: IStatusBarColourListener? = null
    private var watcher: Thread? = null
    private val ownerDied = IBinder.DeathRecipient { exitProcess(0) }

    override fun destroy() {
        restore()
        exitProcess(0)
    }

    @Synchronized
    override fun hide(owner: IStatusBarColourListener): String? = attempt {
        if (this.owner?.asBinder() !== owner.asBinder()) {
            owner.asBinder().linkToDeath(ownerDied, 0)
            this.owner = owner
        }
        disable(HIDDEN)
        startWatching(owner)
    }

    @Synchronized
    override fun restore(): String? = attempt {
        watcher?.interrupt()
        watcher = null
        disable(NOTHING)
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
    } catch (error: RuntimeException) {
        error.toString()
    }

    private fun disable(what: Int) {
        val stub = Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
        val statusBar = stub.getMethod("asInterface", IBinder::class.java).invoke(null, systemService("statusbar"))
        Class.forName("com.android.internal.statusbar.IStatusBarService")
            .getMethod("disable", Int::class.javaPrimitiveType, IBinder::class.java, String::class.java)
            .invoke(statusBar, what, token, "com.android.shell")
    }

    private fun systemService(name: String): IBinder =
        Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name) as? IBinder
            ?: error("no $name service")

    // region Icon colour

    /**
     * Nothing announces a change of icon colour, so it is looked up: soon after another app comes
     * to the front, which is cheap to ask, and otherwise every [SLOW_STEPS] steps, for apps
     * that change it between their own screens. The lookup itself makes the window manager
     * write out its state, so it is not done on every step.
     */
    private fun startWatching(owner: IStatusBarColourListener) {
        watcher?.interrupt()
        watcher = thread(name = "status-bar-colour", isDaemon = true) {
            var front: Any? = null
            var steps = 0
            var looksDue = 1
            var told: Boolean? = null
            try {
                while (!Thread.currentThread().isInterrupted) {
                    val now = frontActivity()
                    if (now != front) {
                        front = now
                        looksDue = LOOKS_AFTER_SWITCH
                    }
                    if (++steps >= SLOW_STEPS) looksDue = maxOf(looksDue, 1)
                    if (looksDue > 0) {
                        looksDue--
                        steps = 0
                        val dark = darkIcons()
                        if (dark != null && dark != told) {
                            owner.onDarkIcons(dark)
                            told = dark
                        }
                    }
                    Thread.sleep(STEP_MS)
                }
            } catch (_: InterruptedException) {
            } catch (_: RemoteException) {
            }
        }
    }

    private fun frontActivity(): Any? = try {
        val manager = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
        val task = Class.forName("android.app.IActivityTaskManager").getMethod("getFocusedRootTaskInfo").invoke(manager)
        (task as? TaskInfo)?.topActivity
    } catch (_: ReflectiveOperationException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private fun darkIcons(): Boolean? = try {
        val (read, write) = ParcelFileDescriptor.createPipe().let { it[0] to it[1] }
        thread(name = "window-dump", isDaemon = true) {
            write.use {
                try {
                    systemService("window").dump(it.fileDescriptor, arrayOf("displays"))
                } catch (_: Exception) {
                    // The reader sees an empty answer.
                }
            }
        }
        ParcelFileDescriptor.AutoCloseInputStream(read).bufferedReader().useLines(StatusBarAppearance::darkIcons)
    } catch (_: java.io.IOException) {
        null
    }

    // endregion

    private companion object {
        const val NOTHING = 0

        /**
         * The `View.STATUS_BAR_DISABLE_*` flags for notification icons, system icons, clock and
         * the ongoing call chip. The shade still pulls down and banners still show.
         */
        const val HIDDEN = 0x00020000 or 0x00100000 or 0x00800000 or 0x04000000

        const val STEP_MS = 400L
        const val SLOW_STEPS = 5

        /** The new app's colour is often only known once the switch has finished playing. */
        const val LOOKS_AFTER_SWITCH = 3
    }
}
