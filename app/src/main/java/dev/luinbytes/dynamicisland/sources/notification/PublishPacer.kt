package dev.luinbytes.dynamicisland.sources.notification

/**
 * Spaces out publishes for one activity. A download can post progress many times a second; the
 * Island only needs to move a few times a second, and must always end on the latest state.
 */
class PublishPacer(private val minGapMillis: Long = DEFAULT_GAP_MS) {
    private var lastPublishedAt: Long? = null

    /** How long to wait before the next publish. Zero or less means publish now. */
    fun delayBefore(nowMillis: Long): Long {
        val last = lastPublishedAt ?: return 0L
        return (last + minGapMillis - nowMillis).coerceAtLeast(0L)
    }

    fun published(nowMillis: Long) {
        lastPublishedAt = nowMillis
    }

    companion object {
        /** About four publishes a second. */
        const val DEFAULT_GAP_MS = 250L
    }
}
