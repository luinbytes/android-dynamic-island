package dev.luinbytes.dynamicisland.sources.device

/**
 * The battery levels of the headsets connected right now, for the pull down glance. A level
 * comes with the name of the device that sent it ([AccessoryBattery]) and counts only for a
 * device the phone plays sound through: a watch or a keyboard may report one too, and has no
 * place on the glance. A level that arrives a moment before its headset shows as connected is
 * held for [DeviceAlertPolicy.BATTERY_WINDOW_MS], as the headphone pop up holds it.
 *
 * Names stay in memory, are never logged, and go with the headset. No platform calls.
 */
internal class HeadsetLevels {
    private val levels = LinkedHashMap<String, Int>()
    private var early: Early? = null

    private class Early(val key: String, val percent: Int, val atMs: Long)

    /** [name] reported [percent], while the phone plays through [connected]. */
    fun onLevel(name: String, percent: Int, connected: List<String>, nowMs: Long) {
        if (percent !in 0..100) return
        val key = key(name)
        if (connected.any { key(it) == key }) levels[key] = percent else early = Early(key, percent, nowMs)
    }

    /** The phone plays through [connected] now. A headset that left takes its level with it. */
    fun onConnected(connected: List<String>, nowMs: Long) {
        val keys = connected.mapTo(HashSet(), ::key)
        levels.keys.retainAll(keys)
        val held = early ?: return
        val fresh = nowMs - held.atMs in 0..DeviceAlertPolicy.BATTERY_WINDOW_MS
        if (fresh && held.key in keys) levels[held.key] = held.percent
        if (!fresh || held.key in keys) early = null
    }

    /** The level of the first connected headset that has told one, or null. */
    fun level(connected: List<String>): Int? = connected.firstNotNullOfOrNull { levels[key(it)] }

    /** Forgets every level and name, when the levels are no longer listened for. */
    fun clear() {
        levels.clear()
        early = null
    }

    private fun key(name: String): String = name.trim().lowercase()
}
