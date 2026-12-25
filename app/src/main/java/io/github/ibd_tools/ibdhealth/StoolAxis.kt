package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import java.time.LocalDate

/**
 * Date-based x-axis of the stool charts: the window ends today (newest period on the right),
 * starts at the first period, but at least [minDays] before that end. A single period thus sits at its date,
 * not in the middle.
 */
class StoolXAxis(stats: List<PeriodStat>, period: StoolPeriod, today: LocalDate) {
    val hi: Double = today.toEpochDay() + 1.0
    val lo: Double
    private val centers: List<Double>

    init {
        val minDays = when (period) { StoolPeriod.DAY -> 7.0; StoolPeriod.WEEK -> 28.0; StoolPeriod.MONTH -> 92.0 }
        val first = stats.firstOrNull()?.start?.toEpochDay()?.toDouble() ?: (hi - minDays)
        lo = minOf(first, hi - minDays)
        centers = stats.map { s ->
            val a = s.start.toEpochDay().toDouble()
            val endIncl = minOf(s.end.toEpochDay(), today.toEpochDay()).toDouble()
            ((a + endIncl + 1.0) / 2.0).coerceIn(lo, hi)
        }
    }

    /** Pixel x of period [i] within [left, left+w]. */
    fun x(i: Int, left: Float, w: Float): Float = left + w * ((centers[i] - lo) / (hi - lo)).toFloat()

    fun center(i: Int): Double = centers[i]

    /** Pixel x for an arbitrary day (middle of the day), e.g. for individual points. */
    fun xOfDay(day: LocalDate, offsetDays: Double, left: Float, w: Float): Float =
        left + w * (((day.toEpochDay() + 0.5 + offsetDays).coerceIn(lo, hi) - lo) / (hi - lo)).toFloat()
}

@StringRes
internal fun periodAxisName(p: StoolPeriod): Int = when (p) {
    StoolPeriod.DAY -> R.string.stool_axis_day
    StoolPeriod.WEEK -> R.string.stool_axis_week
    StoolPeriod.MONTH -> R.string.stool_axis_month
}

/** Stable horizontal offset in days (−max..+max) from the entry ID, so equal values on the same day do not hide each other. */
internal fun stoolJitter(id: String, maxDays: Double = 0.3): Double {
    val h = (id.hashCode() and 0x7fffffff) % 2001
    return (h / 1000.0 - 1.0) * maxDays
}
