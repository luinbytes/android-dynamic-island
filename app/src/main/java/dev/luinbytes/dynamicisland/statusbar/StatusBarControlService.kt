package dev.luinbytes.dynamicisland.statusbar

import android.annotation.SuppressLint
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import androidx.annotation.RequiresApi
import java.lang.reflect.InvocationTargetException
import kotlin.system.exitProcess

/**
 * Runs in a process of its own that Shizuku starts with shell rights, never in the app. It does
 * what an app may not: hide the clock and icons of the phone's status bar, and pull down the shade.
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

    override fun openNotifications(): String? = attempt {
        statusBar { service -> getMethod("expandNotificationsPanel").invoke(service) }
    }

    override fun openQuickSettings(): String? = attempt {
        statusBar { service -> getMethod("expandSettingsPanel", String::class.java).invoke(service, null) }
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

        /**
         * The `View.STATUS_BAR_DISABLE_*` flags for notification icons, system icons, clock and
         * the ongoing call chip. The shade still pulls down and banners still show.
         */
        const val HIDDEN = 0x00020000 or 0x00100000 or 0x00800000 or 0x04000000
    }
}
