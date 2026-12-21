package home.kiosk

import kotlin.math.abs
import kotlin.math.log10

/** Window brightness for [lux]: a log curve (eyes judge light in ratios) from [min] in the dark to [max] at 10,000 lx (daylight). */
fun luxToBrightness(lux: Float, min: Float, max: Float): Float {
    val t = (log10(1f + lux.coerceAtLeast(0f)) / 4f).coerceIn(0f, 1f)
    return min + (max - min).coerceAtLeast(0f) * t
}

/** Follows a noisy target without flicker: moves only once the target has held within [deadband] for [stableMs], then at most [maxPerSec] a second. */
class BrightnessSmoother(private val stableMs: Long = 3000, private val maxPerSec: Float = 0.04f, private val deadband: Float = 0.03f) {
    private var current: Float? = null
    private var pending = 0f
    private var since = 0L
    private var last = 0L

    fun next(target: Float, nowMs: Long): Float {
        val cur = current
        if (cur == null) { last = nowMs; return target.also { current = it } }
        if (abs(target - pending) > deadband) { pending = target; since = nowMs }
        val dt = (nowMs - last) / 1000f
        last = nowMs
        if (nowMs - since < stableMs) return cur
        val step = maxPerSec * dt
        return (cur + (pending - cur).coerceIn(-step, step)).also { current = it }
    }
}
