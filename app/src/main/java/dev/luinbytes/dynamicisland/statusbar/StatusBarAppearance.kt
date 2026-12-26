package dev.luinbytes.dynamicisland.statusbar

/**
 * Reads, from `dumpsys window displays`, whether the app on screen asks for dark status bar
 * icons. Android tells SystemUI and nobody else, so this text is the only way to know. The part
 * that matters looks like this:
 *
 * ```
 *   Display: mDisplayId=0 (organized)
 *     DisplayPolicy
 *       mLastStatusBarAppearanceRegions=
 *         AppearanceRegion{LIGHT_STATUS_BARS bounds=[0,0][1344,2992]}
 * ```
 */
internal object StatusBarAppearance {
    /** True for dark icons, false for light ones, null when the text does not say. */
    fun darkIcons(lines: Sequence<String>): Boolean? {
        var onDefaultDisplay = false
        var answer: Boolean? = null
        // Every line is read even after the answer is known: the writer holds a lock until it is done.
        for (line in lines) {
            val text = line.trim()
            when {
                text.startsWith(DISPLAY) -> onDefaultDisplay = text.removePrefix(DISPLAY).takeWhile(Char::isDigit) == "0"
                onDefaultDisplay && answer == null && text.startsWith(REGION) && atTop(text) ->
                    answer = "LIGHT_STATUS_BARS" in text
            }
        }
        return answer
    }

    /** With two apps above each other there is one region for each. The bar lies over the top one. */
    private fun atTop(region: String): Boolean =
        region.substringAfter("bounds=[", "").substringBefore(']').substringAfter(',').toIntOrNull() == 0

    private const val DISPLAY = "Display: mDisplayId="
    private const val REGION = "AppearanceRegion{"
}
