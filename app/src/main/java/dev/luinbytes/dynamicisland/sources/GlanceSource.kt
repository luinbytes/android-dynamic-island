package dev.luinbytes.dynamicisland.sources

import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import dev.luinbytes.dynamicisland.MainActivity
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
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
 * Everything on it is something the phone already knows. The debug log says which parts the
 * glance has, never the date, the event or a level.
 */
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

    private var appContext: Context? = null
    private var revision = 0L
    private var logged: String? = null

    override fun start(context: Context) {
        appContext = context.applicationContext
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
        val glance = if (IslandSettingsStore.settings.pullDownGlance) read(context, clock()) else null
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
        return IslandGlance(date, event, DeviceSource.glanceBatteries())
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
            "batteries=${glance.batteries.joinToString(",") { it.device.name.lowercase() }.ifEmpty { "none" }}"

    override fun performAction(sourceId: String, actionId: String): Boolean = false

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
            !IslandSettingsStore.settings.pullDownGlance -> "off"
            glance == null -> "not started"
            else -> buildString {
                append(if (glance.event != null) "with the next event" else "no event today")
                append(", ")
                append(glance.batteries.joinToString(" and ") { it.device.name.lowercase() }.ifEmpty { "no battery" })
                if (nextEvent == null) append(", calendar not read")
            }
        }
        return listOf(DiagnosticLine("Pull down glance", value, glance != null || !IslandSettingsStore.settings.pullDownGlance))
    }
}
