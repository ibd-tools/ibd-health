package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** How a flare was determined (CSV token: lowercase ASCII). */
enum class FlareKind(val token: String, @StringRes val labelRes: Int) {
    SYMPTOMATISCH("symptomatisch", R.string.flare_data_kind_symptomatic),
    LABOR("labor", R.string.flare_data_kind_lab),
    ENDOSKOPISCH("endoskopisch", R.string.flare_data_kind_endoscopic),
    HISTOLOGISCH("histologisch", R.string.flare_data_kind_histology),
    BILDGEBUNG("bildgebung", R.string.flare_data_kind_imaging);

    companion object {
        fun fromToken(s: String): FlareKind? = entries.firstOrNull { it.token == s.trim().lowercase() }
        /** Several tokens joined by „+“; unknown ones (newer version) are left out. */
        fun fromTokens(s: String): Set<FlareKind> = s.split('+').mapNotNullTo(LinkedHashSet(), ::fromToken)
        fun tokens(k: Set<FlareKind>): String = k.sorted().joinToString("+") { it.token }
        /** For the field of a single kind: versions up to 1.5 drop a flare whose kind they do not know, so they get the closest one, also found by an examination. */
        fun legacy(k: Set<FlareKind>): String = minOf(k.min(), ENDOSKOPISCH).token
    }
}

/** A flare (IBD disease activity) from [start] to [end] (null = still ongoing). Severity 1 mild, 2 moderate, 3 severe. */
data class Flare(
    override val id: String,
    val start: LocalDate,
    val end: LocalDate?,
    val severity: Int,
    /** At least one: a flare can be seen in several ways, or e.g. only by endoscopy without any symptoms. */
    val kinds: Set<FlareKind>,
    val note: String,
    override val modified: Long,
    override val deleted: Boolean = false,
) : Stamped {
    val isOpen: Boolean get() = end == null
    override fun emptied() = Flare(id, LocalDate.EPOCH, LocalDate.EPOCH, 1, setOf(FlareKind.SYMPTOMATISCH), "", modified, true)

    /** End for calculations: open end = [today] (at least [start]). */
    fun effectiveEnd(today: LocalDate): LocalDate = end ?: maxOf(today, start)

    /** Copy with a fixed end (open flares end today) for calculations. */
    fun closed(today: LocalDate): Flare = if (end != null) this else copy(end = effectiveEnd(today))

    /** Duration in days, start and end inclusive (at least 1). */
    fun days(today: LocalDate): Int = (ChronoUnit.DAYS.between(start, effectiveEnd(today)) + 1).toInt()

    /** If the end is before the start, the two are swapped (only when loading from file/CSV; user input is rejected, see [FlareDefaults.validate]). */
    fun normalized(): Flare = if (end != null && end.isBefore(start)) copy(start = end, end = start) else this

    fun contains(day: LocalDate, today: LocalDate): Boolean = !day.isBefore(start) && !day.isAfter(effectiveEnd(today))
}

object FlareDefaults {
    const val FLARE_CSV = "schuebe.csv"
    val SEVERITY_RANGE = 1..3
    val SEVERITY_LABEL_RES = listOf(R.string.flare_data_severity_mild, R.string.flare_data_severity_moderate,
        R.string.flare_data_severity_severe)
    @StringRes val END_BEFORE_START: Int = R.string.flare_data_end_before_start
    /** Error text resource if [end] is before [start] (null = valid). */
    @StringRes fun validate(start: LocalDate, end: LocalDate?): Int? = if (end != null && end.isBefore(start)) END_BEFORE_START else null
    /** End to be saved from the input form: “läuft noch” = no end, otherwise the selected end. */
    fun resolveEnd(running: Boolean, end: LocalDate): LocalDate? = if (running) null else end
    @StringRes fun severityLabelRes(s: Int): Int = SEVERITY_LABEL_RES.getOrElse(s - 1) { R.string.flare_data_severity_unknown }
}

/** Non-deleted flares, ascending by start (overlaps are allowed). */
fun periodsOf(all: List<Flare>): List<Flare> = all.filter { !it.deleted }.sortedWith(compareBy({ it.start }, { it.id }))

/** Merge as for bowel movements: latest `modified` wins, tombstones stay (without content after 30 days). */
fun mergeFlares(local: List<Flare>, fromCsv: List<Flare>, now: Long = System.currentTimeMillis()): List<Flare> =
    mergeByLatestModified(local, fromCsv, now) { it.start.toEpochDay() }

/** CSV (RFC 4180, comma), see [HEADER]; empty end = still ongoing. „arten“ holds all kinds, „art“ only one for older versions ([FlareKind.legacy]). */
object FlareCsv {
    const val HEADER = "id,beginn,ende,staerke,art,notiz,geaendert,geloescht,arten"

    fun write(list: List<Flare>): String = buildString {
        append(HEADER).append('\n')
        for (e in list.sortedWith(compareBy({ it.start }, { it.id })))
            append(listOf(e.id, e.start.toString(), e.end?.toString() ?: "", e.severity.toString(), FlareKind.legacy(e.kinds),
                e.note, e.modified.toString(), if (e.deleted) "1" else "0", FlareKind.tokens(e.kinds))
                .joinToString(",") { StoolCsv.quote(it) }).append('\n')
    }

    private fun bool(s: String) = s.trim().let { it == "1" || it.equals("true", true) || it.equals("ja", true) }

    fun parse(text: String): StoolCsv.Parsed<Flare> {
        val out = ArrayList<Flare>(); var skipped = 0
        for (r in StoolCsv.parseRecords(text)) {
            if (r[0].trim() == "id") continue
            val e = try {
                val s = LocalDate.parse(r[1].trim())
                val en = r[2].trim().takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) }
                val sev = r[3].trim().toInt()
                val kinds = FlareKind.fromTokens(r.getOrElse(8) { "" }).ifEmpty { setOf(FlareKind.fromToken(r[4]) ?: throw IllegalArgumentException()) }
                if (r[0].isBlank() || sev !in FlareDefaults.SEVERITY_RANGE) throw IllegalArgumentException()
                Flare(r[0].trim(), s, en, sev, kinds, r.getOrElse(5) { "" }, r[6].trim().toLong(), bool(r.getOrElse(7) { "0" })).normalized()
            } catch (ex: Exception) { null }
            if (e == null) skipped++ else out.add(e)
        }
        return StoolCsv.Parsed(out, skipped)
    }
}
