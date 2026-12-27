package dev.luinbytes.dynamicisland.sources

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.MainActivity
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.device.FocusLevel
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.PhoneSwitch
import dev.luinbytes.dynamicisland.statusbar.StatusBarControl
import dev.luinbytes.dynamicisland.statusbar.StatusBarReplacement
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Keeps the pull down glance ready for the engine: today's date, the next event of the day and
 * the batteries, each written the way the phone writes it. It opens when the resting Island is
 * pulled down or held and nothing is live; see [IslandStateEngine.setGlance]. A tap on it opens
 * this app.
 *
 * While Island stands in for the phone's status bar the glance is the status card: it also has
 * the next alarm, the connection and a row of switches, see [StatusCard]. A switch that is held
 * opens its controls under the row, see [StatusPanels], one at a time and until the card closes.
 *
 * Everything on it is something the phone already knows. The debug log says which parts the
 * glance has, never the date, the event, the alarm, a network, a device or a level.
 */
@SuppressLint("StaticFieldLeak")
object GlanceSource : IslandAdapter {
    override val idPrefix: String = IslandGlance.ID.substringBefore(':')
    override val actionsSettleInstantly: Boolean = true

    /**
     * The next event in the calendar as the calendar source reads it.
     *
     * @param private true when the lock screen hides private content, so a locked phone shows
     * only when the event starts
     */
    data class NextEvent(val title: String, val beginMillis: Long, val private: Boolean)

    /**
     * Where the glance learns of the next event, or null while nothing reads the calendar.
     * [CalendarSource] sets it while Next up is on and allowed, and calls [refresh] when its
     * answer changes. Only an event that starts today is shown: "Standup at 10:30" always means
     * today.
     */
    var nextEvent: ((nowMillis: Long) -> NextEvent?)? = null

    /** Stands in for the wall clock in unit tests. */
    internal var clock: () -> Long = System::currentTimeMillis

    /** What the status card is made from, or null for the plain glance. Tests stand their own in. */
    internal var bar: () -> BarFacts? = { StatusBarReplacement.card }

    /** True while the pill is the phone's status bar, which always has a card behind it. */
    internal var carrying: () -> Boolean = { StatusBarReplacement.carrying }

    /** Presses a switch that is not an app's to press. */
    internal var press: (PhoneSwitch, Int) -> Boolean = StatusBarControl::press

    /** How long a radio may take before its switch can be pressed again. */
    private const val RADIO_WAIT_MS = 4_000L
    private const val DAY_MS = 24L * 60L * 60L * 1_000L

    private val handler = Handler(Looper.getMainLooper())

    /** The radios on their way, each with where it is to end up. */
    private val waiting = HashMap<String, Boolean>()
    private val giveUp = Runnable {
        waiting.clear()
        refresh()
    }

    /** The switch whose controls are open on the card. */
    private var held: String? = null
    private var phone: PanelPhone? = null
    private val fold = Runnable { if (!IslandStateEngine.snapshot.glanceOpen) hold(null) }

    /** When a Do Not Disturb is to end that starts once Android has ended the one that is on. */
    private var nextFocusEnd: Long? = null
    private val dropNextFocus = Runnable { nextFocusEnd = null }

    private var appContext: Context? = null
    private var revision = 0L
    private var logged: String? = null

    override fun start(context: Context) {
        if (appContext == null) {
            // Not from inside the engine's own pass, which folding away would start again.
            IslandStateEngine.addListener { if (held != null && !it.glanceOpen) handler.post(fold) }
        }
        appContext = context.applicationContext
        phone = PanelPhone(context, ::refresh)
        refresh()
    }

    override fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {
        if (previous.pullDownGlance != current.pullDownGlance) refresh()
    }

    override fun onForeground() = refresh()

    /** Overnight the day turned and the batteries drained; the glance catches up. */
    override fun onScreenOn() = refresh()

    /**
     * Reads everything again and hands the engine the glance when it says something new. Cheap
     * enough to call on every change of a fact it shows, and when a finger lands on the camera.
     */
    fun refresh() {
        val context = appContext ?: return
        nextFocusEnd?.takeIf { DeviceSource.reading.focus == FocusLevel.OFF }?.let {
            nextFocusEnd = null
            DeviceSource.focusUntil(it)
        }
        val glance = if (IslandSettingsStore.settings.pullDownGlance || carrying()) read(context, clock()) else null
        // The engine keeps the one copy there is.
        if (glance == IslandStateEngine.readyGlance) return
        IslandStateEngine.setGlance(glance?.source(++revision))
        val shape = glance?.let { shapeOf(it) } ?: "off"
        if (shape != logged) {
            logged = shape
            IslandLog.log("glance", shape)
        }
    }

    /** What the glance says at [nowMillis]. */
    internal fun read(context: Context, nowMillis: Long): IslandGlance {
        val locale = Locale.getDefault()
        val date = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale).format(Date(nowMillis))
        val event = nextEvent?.invoke(nowMillis)
            ?.takeIf { it.title.isNotBlank() && sameDay(it.beginMillis, nowMillis) }
            ?.let { IslandGlance.Event(it.title.trim(), DateFormat.getTimeFormat(context).format(Date(it.beginMillis)), it.private) }
        val batteries = DeviceSource.glanceBatteries()
        return IslandGlance(date, event, batteries, bar()?.let { status(context, it, batteries, nowMillis) })
    }

    private fun status(context: Context, bar: BarFacts, batteries: List<IslandGlance.Battery>, nowMillis: Long): IslandGlance.Status {
        val headphones = batteries.firstOrNull { it.device == IslandGlance.Device.HEADPHONES }?.percent
        val panel = panel(bar, nowMillis)
        fun card() = StatusCard.of(bar, DeviceSource.reading, headphones, bar.alarmAt?.let { alarm(context, it, nowMillis) }, waiting.keys.toSet(), panel)
        val card = card()
        val arrived = card.switches.filter { waiting[it.id] == it.toggle?.on }.map { it.id }
        return if (waiting.keys.removeAll(arrived.toSet())) card() else card
    }

    private fun panel(bar: BarFacts, nowMillis: Long): IslandGlance.Panel? {
        val phone = phone ?: return null
        return when (held) {
            StatusCard.TORCH -> StatusPanels.torch(DeviceSource.reading)
            StatusCard.WIFI -> StatusPanels.wifi(bar, phone.wifi())
            StatusCard.BLUETOOTH -> StatusPanels.bluetooth(bar, phone.devices())
            StatusCard.DO_NOT_DISTURB -> StatusPanels.doNotDisturb(
                bar.doNotDisturb,
                DeviceSource.focusShown,
                timed = DeviceSource.focusAllowed,
                alarmAt = bar.alarmAt?.takeIf { it > nowMillis && it - nowMillis < DAY_MS },
            )
            StatusCard.SOUND -> StatusPanels.sound(phone.volumes())
            else -> null
        }
    }

    /** "07:30", with the day before it when that is not the next time the clock says so. */
    private fun alarm(context: Context, atMillis: Long, nowMillis: Long): String {
        val time = DateFormat.getTimeFormat(context).format(Date(atMillis))
        return if (atMillis - nowMillis < DAY_MS) time else "${SimpleDateFormat("EEE", Locale.getDefault()).format(Date(atMillis))} $time"
    }

    private fun sameDay(a: Long, b: Long): Boolean {
        val first = Calendar.getInstance().apply { timeInMillis = a }
        val second = Calendar.getInstance().apply { timeInMillis = b }
        return first.get(Calendar.YEAR) == second.get(Calendar.YEAR) &&
            first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR)
    }

    /** Which parts the glance has. No words and no levels. */
    private fun shapeOf(glance: IslandGlance): String =
        "ready event=${glance.event != null} private=${glance.event?.private == true} " +
            "batteries=${glance.batteries.joinToString(",") { it.device.name.lowercase() }.ifEmpty { "none" }}" +
            glance.status?.let { status -> " status=${status.lines.joinToString(",") { it.kind.name.lowercase() }} alarm=${status.alarm != null} panel=${status.panel?.id ?: "none"}" }.orEmpty()

    /** Presses a switch of the status card. True says only that it was asked for: the card shows what came of it. */
    override fun performAction(sourceId: String, actionId: String): Boolean {
        if (sourceId != IslandGlance.ID) return false
        val status = IslandStateEngine.readyGlance?.status ?: return false
        status.panel?.let { panel ->
            if (actionId == panel.settings?.id) return openSettings(panel.id)
            if ((panel.controls as? IslandGlance.Controls.Choices)?.choices?.any { it.id == actionId } == true) return choose(actionId, status.bar).also { refresh() }
        }
        val switch = status.switches.firstOrNull { it.id == actionId && it.enabled } ?: return false
        if (switch.needsUnlock && IslandRuntime.isLocked()) return false
        val on = switch.toggle?.on != true
        val asked = when (actionId) {
            StatusCard.WIFI -> radio(actionId, PhoneSwitch.WIFI, on)
            StatusCard.BLUETOOTH -> radio(actionId, PhoneSwitch.BLUETOOTH, on)
            StatusCard.AIRPLANE -> radio(actionId, PhoneSwitch.AIRPLANE, on)
            // An app only ever ends the Do Not Disturb it started itself, and the shell not that one.
            StatusCard.DO_NOT_DISTURB -> (!on && DeviceSource.endFocusNow()) || press(PhoneSwitch.DO_NOT_DISTURB, if (on) PhoneSwitch.ON else PhoneSwitch.OFF)
            // From silent the phone goes back to ringing.
            StatusCard.SOUND -> (if (on) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL)
                .let { DeviceSource.setRinger(it) || press(PhoneSwitch.RINGER, it) }
            StatusCard.TORCH -> DeviceSource.switchTorch(on)
            else -> false
        }
        IslandLog.log("glance", "switch $actionId on=$on asked=$asked")
        return asked
    }

    /** Opens the controls of the switch [actionId], or folds them away when they are the open ones. */
    override fun hold(sourceId: String, actionId: String): Boolean {
        if (sourceId != IslandGlance.ID || !IslandStateEngine.snapshot.glanceOpen) return false
        if (IslandStateEngine.readyGlance?.status?.switches?.none { it.id == actionId } != false) return false
        if (actionId == StatusCard.AIRPLANE) return openSettings(actionId)
        hold(actionId.takeUnless { it == held })
        return true
    }

    private fun hold(switch: String?) {
        held = switch
        if (switch == null) phone?.close() else phone?.open(switch)
        refresh()
    }

    override fun setSlider(sourceId: String, sliderId: String, value: Int): Boolean {
        if (sourceId != IslandGlance.ID) return false
        val set = if (sliderId == StatusCard.TORCH) DeviceSource.dimTorch(value) else phone?.setVolume(sliderId, value) == true
        refresh()
        return set
    }

    private fun choose(choice: String, bar: BarFacts): Boolean = when (choice) {
        StatusPanels.FOR_AN_HOUR -> focusUntil(clock() + StatusPanels.HOUR_MS)
        StatusPanels.UNTIL_ALARM -> bar.alarmAt?.let(::focusUntil) == true
        // The countdown and what it turned on go first: from Android 15 that is a mode of Island's own.
        else -> (bar.doNotDisturb && DeviceSource.focusShown == null) ||
            ((DeviceSource.focusShown == null || DeviceSource.endFocusNow()) && press(PhoneSwitch.DO_NOT_DISTURB, PhoneSwitch.ON))
    }

    /** Island ends only a Do Not Disturb it turned on, so one that is on already has to go off first. */
    private fun focusUntil(endsAtMillis: Long): Boolean {
        if (DeviceSource.focusUntil(endsAtMillis)) return true
        if (DeviceSource.reading.focus == FocusLevel.OFF || !press(PhoneSwitch.DO_NOT_DISTURB, PhoneSwitch.OFF)) return false
        nextFocusEnd = endsAtMillis
        handler.removeCallbacks(dropNextFocus)
        handler.postDelayed(dropNextFocus, RADIO_WAIT_MS)
        return true
    }

    /** Leaves for the phone's own settings page of a switch, never for the shade or Quick Settings. */
    private fun openSettings(switch: String): Boolean {
        val context = appContext ?: return false
        if (IslandRuntime.isLocked()) return false
        val opened = SETTINGS[switch].orEmpty().any { page ->
            try {
                context.startActivity(Intent(page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: RuntimeException) {
                false
            }
        }
        IslandLog.log("glance", "settings of $switch opened=$opened")
        if (opened) IslandStateEngine.collapse()
        return opened
    }

    /** The page of each switch, and what stands in for one the phone does not have. */
    private val SETTINGS = mapOf(
        StatusCard.WIFI to listOf(Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS),
        StatusCard.BLUETOOTH to listOf(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS),
        // Every phone answers to it, and newer ones with their Modes. The platform has no public name for it.
        StatusCard.DO_NOT_DISTURB to listOf("android.settings.ZEN_MODE_SETTINGS", Settings.ACTION_SOUND_SETTINGS),
        StatusCard.AIRPLANE to listOf(Settings.ACTION_AIRPLANE_MODE_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS),
    )

    /** A radio takes a moment, and a second press before it is there would only turn it around. */
    private fun radio(id: String, switch: PhoneSwitch, on: Boolean): Boolean {
        if (!press(switch, if (on) PhoneSwitch.ON else PhoneSwitch.OFF)) return false
        waiting[id] = on
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, RADIO_WAIT_MS)
        refresh()
        return true
    }

    override fun open(sourceId: String): Boolean {
        val context = appContext ?: return false
        if (sourceId != IslandGlance.ID) return false
        return try {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun diagnostics(): List<DiagnosticLine> {
        val glance = IslandStateEngine.readyGlance
        val value = when {
            !IslandSettingsStore.settings.pullDownGlance && glance == null -> "off"
            glance == null -> "not started"
            else -> buildString {
                append(if (glance.event != null) "with the next event" else "no event today")
                append(", ")
                append(glance.batteries.joinToString(" and ") { it.device.name.lowercase() }.ifEmpty { "no battery" })
                if (glance.status != null) append(", with the status card")
                if (nextEvent == null) append(", calendar not read")
            }
        }
        return listOf(DiagnosticLine("Pull down glance", value, glance != null || !IslandSettingsStore.settings.pullDownGlance))
    }
}
