package dev.accontrol.ui

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Temperature (16–30) for a touch at ([dx], [dy]) from the dial's centre. The ring runs 270°
 * clockwise from the lower left, with a gap at the bottom. While dragging, [last] is the
 * previous value: the dial then stops at its ends instead of jumping across the gap.
 */
internal fun dialTemp(dx: Float, dy: Float, last: Int? = null): Int {
    val deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
    val rel = (deg - 135 + 720) % 360
    if (rel > 270) return when {
        last != null -> if (last >= 23) 30 else 16
        rel > 315 -> 16
        else -> 30
    }
    val t = (16 + rel / 270.0 * 14).roundToInt().coerceIn(16, 30)
    return if (last != null && abs(t - last) > 7) last else t
}
