package dev.luinbytes.dynamicisland.geometry

/**
 * A running clock read to the minute: "5 min", "1 h 12 min". The pill of a still Island shows
 * this instead of seconds, so it changes once a minute and is redrawn no more often than that.
 */
object MinuteClock {
    const val MINUTE_MS = 60_000L

    /** Whole minutes left, rounded up as a kitchen timer counts: 1 in the last minute, 0 once it has run out. */
    fun minutesLeft(remainingMs: Long): Long = if (remainingMs <= 0L) 0L else (remainingMs + MINUTE_MS - 1L) / MINUTE_MS

    /** Whole minutes gone by, rounded down. */
    fun minutesSince(elapsedMs: Long): Long = elapsedMs.coerceAtLeast(0L) / MINUTE_MS

    /** Time left: "1 h 5 min", "59 min", "1 min" in the last minute and "0 min" once it has run out. */
    fun left(remainingMs: Long): String = words(minutesLeft(remainingMs))

    /** Time gone by: "<1 min" in the first minute, then "1 min", "59 min", "1 h", "1 h 1 min". */
    fun since(elapsedMs: Long): String = minutesSince(elapsedMs).let { if (it < 1L) "<1 min" else words(it) }

    /** How long [left] keeps saying what it says now. Zero once it has run out: it changes no more. */
    fun leftHoldsMs(remainingMs: Long): Long = if (remainingMs <= 0L) 0L else (remainingMs - 1L) % MINUTE_MS + 1L

    /** How long [since] keeps saying what it says now. */
    fun sinceHoldsMs(elapsedMs: Long): Long = MINUTE_MS - elapsedMs.coerceAtLeast(0L) % MINUTE_MS

    /** "59 min", "1 h", "1 h 12 min". */
    fun words(minutes: Long): String {
        val m = minutes.coerceAtLeast(0L)
        if (m < 60L) return "$m min"
        val rest = m % 60L
        return if (rest == 0L) "${m / 60L} h" else "${m / 60L} h $rest min"
    }
}
