package io.github.ibd_tools.ibdhealth

import android.content.Context

/** Last selected quick time range of the lab charts (SharedPreferences "ui", lab_span); default: all. */
object LabSpanPref {
    private const val KEY = "lab_span"

    fun save(ctx: Context, span: Span) {
        ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putString(KEY, span.name).apply()
    }

    fun load(ctx: Context): Span? {
        val n = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        return Span.entries.firstOrNull { it.name == n }
    }

    /** Initial time range for [series]: remembered quick selection, otherwise [full]. */
    fun initial(ctx: Context, series: List<LabSeries>, full: DateRange): DateRange =
        load(ctx)?.let { rangeFor(series, it) } ?: full
}
