package dev.luinbytes.dynamicisland.statusbar

import dev.luinbytes.dynamicisland.core.BatteryStyle
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import kotlin.math.max

/**
 * How large the pill's battery is in each [BatteryStyle]. The plan makes room by these measures and
 * the drawing keeps to them, so a battery is exactly as wide as the pill thinks. No Android types.
 */
internal object BatteryShape {
    /** The lightning bolt at the end of a battery that charges. */
    const val BOLT_DP = 7f

    const val NUMBER_SP = IslandSizing.COMPACT_SP
    const val BADGE_SP = 12f
    const val RING_SP = 10.5f

    /** "100" is a digit more in the same ring. */
    const val RING_FULL_SP = 8.5f

    const val CLASSIC_DP = 24f
    const val CLASSIC_HEIGHT_DP = 13f

    /** The bar under a number is as wide as the number, but never too short to read a level from. */
    const val LINE_MIN_DP = 20f
    const val LINE_BARE_DP = 24f
    const val LINE_HEIGHT_DP = 3f
    const val LINE_BARE_HEIGHT_DP = 4f

    /** The number stands in the middle of this, level with the clock, and the bar at the bottom. */
    const val LINE_BOX_DP = 21f

    const val CELL_DP = 19f
    const val CELL_HEIGHT_DP = 11f
    const val CELL_TIP_DP = 2.5f
    const val CELL_GAP_DP = 4f

    const val RING_DP = 24f
    const val RING_BARE_DP = 18f
    const val RING_STROKE_DP = 2.2f

    const val BADGE_MIN_DP = 24f
    const val BADGE_PAD_DP = 5f
    const val BADGE_HEIGHT_DP = 17f

    /** The number as [battery] writes it. */
    fun number(battery: BarBattery): String = if (battery.style == BatteryStyle.NUMBER) "${battery.percent}%" else battery.percent.toString()

    fun numberSp(battery: BarBattery): Float = when (battery.style) {
        BatteryStyle.BADGE -> BADGE_SP
        BatteryStyle.RING -> if (battery.percent < 100) RING_SP else RING_FULL_SP
        else -> NUMBER_SP
    }

    fun numberDp(battery: BarBattery, fontScale: Float): Float =
        IslandSizing.textWidthDp(number(battery), numberSp(battery), fontScale, medium = true) + 1f

    /** The battery without its bolt. */
    fun bodyDp(battery: BarBattery, fontScale: Float): Float = when (battery.style) {
        BatteryStyle.LINE -> if (battery.numbered) max(numberDp(battery, fontScale), LINE_MIN_DP) else LINE_BARE_DP
        BatteryStyle.BESIDE -> CELL_DP + CELL_TIP_DP + if (battery.numbered) numberDp(battery, fontScale) + CELL_GAP_DP else 0f
        BatteryStyle.RING -> if (battery.numbered) RING_DP else RING_BARE_DP
        BatteryStyle.BADGE -> max(numberDp(battery, fontScale) + 2f * BADGE_PAD_DP, BADGE_MIN_DP)
        BatteryStyle.NUMBER -> numberDp(battery, fontScale)
        BatteryStyle.CLASSIC -> CLASSIC_DP
    }

    fun widthDp(battery: BarBattery, fontScale: Float): Float = bodyDp(battery, fontScale) + if (battery.charging) BOLT_DP else 0f
}
