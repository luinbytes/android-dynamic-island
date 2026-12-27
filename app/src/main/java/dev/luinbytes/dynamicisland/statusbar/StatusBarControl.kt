package dev.luinbytes.dynamicisland.statusbar

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.luinbytes.dynamicisland.core.IslandLog
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

/** Whether Shizuku will do something for Island right now. */
enum class ShizukuState { NOT_RUNNING, NOT_ALLOWED, READY }

/**
 * The app's end of [StatusBarControlService]: follows Shizuku coming and going, and asks for the
 * phone's status bar to be hidden or given back, and for its switches to be pressed. Main thread only; calls to the service leave
 * from threads of their own, each in order: one for the bar and one for the switches, so a slow
 * switch never holds up the bar.
 */
internal object StatusBarControl {
    private const val PERMISSION_REQUEST = 7301
    private const val REBIND_MS = 2_000L
    private const val MAX_REBINDS = 3

    /** Longer than the half minute Shizuku gives a helper to start, after which it forgets the ask and tells nobody. */
    private const val BIND_TIMEOUT_MS = 35_000L

    private val handler = Handler(Looper.getMainLooper())
    private val calls = Executors.newSingleThreadExecutor { Thread(it, "status-bar-control").apply { isDaemon = true } }
    private val presses = Executors.newSingleThreadExecutor { Thread(it, "status-bar-switches").apply { isDaemon = true } }

    /** Observable by Compose. */
    var shizuku by mutableStateOf(ShizukuState.NOT_RUNNING)
        private set

    /** Why the last attempt to hide the phone's bar failed, or null. Observable by Compose. */
    var failure by mutableStateOf<String?>(null)
        private set

    /** True once Android has confirmed that the phone's own clock and icons are hidden. */
    var hidden = false
        private set

    private var onChange: () -> Unit = {}
    private var onPermission: ((Boolean) -> Unit)? = null
    private var args: Shizuku.UserServiceArgs? = null
    private var service: IStatusBarControl? = null
    private var binding = false
    private var rebinds = 0
    private var wanted = false

    /** The switches pressed while the helper was still starting, each with the last value asked for. */
    private val waiting = LinkedHashMap<PhoneSwitch, Int>()

    /** Counts requests, so the answer to an older one is not taken for the newest. */
    private var request = 0

    private val rebind = Runnable { if (wanted && service == null) bind() }

    private val bindTimedOut = Runnable {
        IslandLog.log("statusbar", "the helper did not start in ${BIND_TIMEOUT_MS / 1000} s, wanted=$wanted")
        giveUpBinding()
        if (wanted && service == null && rebinds++ < MAX_REBINDS) bind()
    }

    /** The helper gives the phone its bar back when this goes, which is when the app does. */
    private val owner = Binder()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder?) {
            stopBinding()
            service = binder?.takeIf { it.isBinderAlive }?.let(IStatusBarControl.Stub::asInterface)
            IslandLog.log("statusbar", "control service connected=${service != null}")
            if (service != null && wanted) send()
            val taken = waiting.toList()
            waiting.clear()
            if (service != null) taken.forEach { (switch, value) -> press(switch, value) }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            stopBinding()
            service = null
            IslandLog.log("statusbar", "control service gone, wanted=$wanted, the phone's own bar is back")
            markHidden(false)
            if (wanted && rebinds++ < MAX_REBINDS) handler.postDelayed(rebind, REBIND_MS)
        }
    }

    fun start(context: Context, onChange: () -> Unit) {
        this.onChange = onChange
        args = Shizuku.UserServiceArgs(ComponentName(context, StatusBarControlService::class.java))
            .daemon(false)
            .tag("status-bar")
            .processNameSuffix("statusbar")
            .version(6)
        Shizuku.addBinderReceivedListenerSticky(::refresh, handler)
        Shizuku.addBinderDeadListener(::refresh, handler)
        Shizuku.addRequestPermissionResultListener({ code, result ->
            if (code == PERMISSION_REQUEST) {
                refresh()
                onPermission?.invoke(result == PackageManager.PERMISSION_GRANTED)
                onPermission = null
            }
        }, handler)
    }

    /** Looks again whether Shizuku runs and lets Island in. */
    fun refresh() {
        val next = try {
            when {
                !Shizuku.pingBinder() -> ShizukuState.NOT_RUNNING
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuState.READY
                else -> ShizukuState.NOT_ALLOWED
            }
        } catch (_: RuntimeException) {
            ShizukuState.NOT_RUNNING
        }
        if (next == shizuku) return
        IslandLog.log("statusbar", "shizuku $shizuku to $next")
        shizuku = next
        rebinds = 0
        // A helper still starting when Shizuku stops never connects, and nothing says so.
        if (next != ShizukuState.READY && service == null) giveUpBinding()
        onChange()
    }

    /** Shows Shizuku's own prompt. [answered] hears the answer, false also when it could not be asked. */
    fun requestPermission(answered: (Boolean) -> Unit) {
        onPermission = answered
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST)
        } catch (error: RuntimeException) {
            IslandLog.log("statusbar", "shizuku could not be asked: ${error.javaClass.simpleName}")
            onPermission = null
            answered(false)
        }
    }

    /** True when the phone's bar can be hidden: a running service outlives Shizuku itself stopping. */
    val available: Boolean get() = service != null || shizuku == ShizukuState.READY

    /** Asks for the phone's bar to be hidden or given back. [hidden] says when it is. */
    fun setHidden(hide: Boolean) {
        if (hide == wanted) return
        wanted = hide
        rebinds = 0
        if (!hide) hidden = false
        if (service != null) send() else if (hide) bind()
    }

    /**
     * Presses one of the phone's switches through the helper, starting it when it does not run.
     * False when there is no way to. Whether it worked shows only in the switch itself.
     */
    fun press(switch: PhoneSwitch, value: Int): Boolean {
        val service = service ?: run {
            if (shizuku != ShizukuState.READY) return false
            waiting[switch] = value
            bind()
            // A press reported as not taken is forgotten, so it cannot flip the switch later.
            if (!binding) waiting.remove(switch)
            return binding
        }
        presses.execute {
            val error = try {
                service.setSwitch(switch.id, value)
            } catch (error: RemoteException) {
                error.toString()
            } catch (error: RuntimeException) {
                error.toString()
            }
            handler.post { IslandLog.log("statusbar", "switch ${switch.name.lowercase()} to $value ${error?.let { "FAILED: $it" } ?: "sent"}") }
        }
        return true
    }

    /** Hands [answer] the names of the saved networks, or none where the helper does not run or could not say. */
    fun savedNetworks(answer: (Set<String>) -> Unit) {
        val service = service ?: return answer(emptySet())
        presses.execute {
            val printed = try {
                service.savedNetworks()
            } catch (_: RemoteException) {
                null
            } catch (_: RuntimeException) {
                null
            }
            handler.post {
                IslandLog.log("statusbar", "saved networks ${if (printed == null) "could not be read" else "read"}")
                answer(SavedNetworks.names(printed.orEmpty()))
            }
        }
    }

    /** The feature is off: the phone gets its bar back and the service ends. */
    fun release() {
        setHidden(false)
        failure = null
        waiting.clear()
        handler.removeCallbacks(rebind)
        val args = args ?: return
        if (service == null && !binding) return
        service = null
        stopBinding()
        // After the restore above, which is already queued on the same thread.
        calls.execute {
            try {
                Shizuku.unbindUserService(args, connection, true)
            } catch (_: RuntimeException) {
                // Shizuku is gone. The service has given the bar back and ends with the app.
            }
        }
    }

    private fun bind() {
        val args = args ?: return
        if (binding || shizuku != ShizukuState.READY) return
        binding = true
        handler.postDelayed(bindTimedOut, BIND_TIMEOUT_MS)
        try {
            Shizuku.bindUserService(args, connection)
        } catch (error: RuntimeException) {
            stopBinding()
            failure = "Shizuku did not start the helper"
            IslandLog.log("statusbar", "bind FAILED: ${IslandLog.failure(error)}")
        }
    }

    private fun stopBinding() {
        binding = false
        handler.removeCallbacks(bindTimedOut)
    }

    /** No helper is coming: the next ask starts over, and what was waiting for this one is dropped. */
    private fun giveUpBinding() {
        stopBinding()
        waiting.clear()
    }

    private fun send() {
        val service = service ?: return
        val hide = wanted
        val id = ++request
        calls.execute {
            val error = try {
                if (hide) service.hide(owner) else service.restore()
            } catch (error: RemoteException) {
                error.toString()
            } catch (error: RuntimeException) {
                error.toString()
            }
            handler.post {
                IslandLog.log("statusbar", "${if (hide) "hide" else "restore"} ${error?.let { "FAILED: $it" } ?: "ok"}")
                if (id != request) return@post
                failure = error
                markHidden(hide && error == null)
            }
        }
    }

    private fun markHidden(value: Boolean) {
        if (hidden == value) return
        hidden = value
        onChange()
    }
}
