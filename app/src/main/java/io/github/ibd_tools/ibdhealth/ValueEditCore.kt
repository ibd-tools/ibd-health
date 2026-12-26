package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import java.time.format.DateTimeFormatter

/** Correction of individual values: pure logic (testable) and the dialog host for edit/delete/hide. */
object ValueEdit {
    private val DDMMYYYY = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    /**
     * Stable key of a single value for the hide list: "seriesKey|@epochSekunden|Rohwert"
     * (date 00:00 UTC, Rohwert = comparator + unrounded numeric value, otherwise display text).
     * Independent of the display formatting (rounding, decimal separator).
     */
    fun pointKey(seriesKey: String, p: LabPoint): String = "$seriesKey|@${epochSec(p)}|${rawValue(p)}"

    /** Former key format "seriesKey|isoDate|display"; still honored when reading. */
    fun legacyPointKey(seriesKey: String, p: LabPoint): String = "$seriesKey|${p.date}|${p.display}"

    private fun epochSec(p: LabPoint): Long = p.date.atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond()
    private fun rawValue(p: LabPoint): String = (p.comparator ?: "") + (p.value?.toString() ?: p.display)

    fun isHidden(seriesKey: String, p: LabPoint, hidden: Set<String>): Boolean =
        pointKey(seriesKey, p) in hidden || legacyPointKey(seriesKey, p) in hidden

    /** Removes hidden single values; series without remaining points are dropped. */
    fun filterHidden(series: List<LabSeries>, hidden: Set<String>): List<LabSeries> {
        if (hidden.isEmpty()) return series
        return series.mapNotNull { s ->
            val pts = s.points.filter { !isHidden(s.key, it, hidden) }
            when {
                pts.size == s.points.size -> s
                pts.isEmpty() -> null
                else -> s.copy(points = pts)
            }
        }
    }

    private val KEY_RE = Regex("""^(.*)\|(\d{4}-\d{2}-\d{2})\|(.*)$""", RegexOption.DOT_MATCHES_ALL)
    private val KEY_RE2 = Regex("""^(.*)\|@(-?\d+)\|(.*)$""", RegexOption.DOT_MATCHES_ALL)

    /** Display text of a hide key: "Name · Datum · Wert" (name via the series map, otherwise the key). */
    fun hiddenLabel(key: String, byKey: Map<String, LabSeries>): String {
        KEY_RE2.find(key)?.let { m ->
            val (sk, sec, raw) = m.destructured
            val date = sec.toLongOrNull()?.let { java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString() } ?: sec
            return "${byKey[sk]?.let { displayName(it) } ?: sk} · $date · $raw"
        }
        val m = KEY_RE.find(key) ?: return key
        val (sk, date, disp) = m.destructured
        val name = byKey[sk]?.let { displayName(it) } ?: sk
        return "$name · $date · $disp"
    }

    data class EditPlan(val json: String?, val newId: String?, val error: UiText?)

    /** Builds the new Observation for an edited value (like AddValueHost). Errors as [UiText] in [EditPlan.error]. */
    fun buildEdit(
        matcher: ParamMatcher, series: LabSeries, p: LabPoint,
        wert: String, einheit: String, referenz: String, dateDdMmYyyy: String,
    ): EditPlan {
        ManualEntry.validate(wert, dateDdMmYyyy)?.let { return EditPlan(null, null, UiText(it)) }
        val ziel = series.name
        val entry = matcher.entryFor(ziel, ziel, einheit.trim(), p.lab.orEmpty())
        val info = matcher.info(ziel)
        if (entry == null || info == null || !info.export)
            return EditPlan(null, null, UiText(R.string.value_edit_core_not_exportable, ParamNames.label(ziel)))
        val d = dateDdMmYyyy.trim().split(".")
        val iso = "${d[2]}-${d[1]}-${d[0]}"
        val row = ManualEntry.buildRow(ziel, wert, einheit, referenz, p.lab.orEmpty(), dateDdMmYyyy.trim())
        val categories = (series.categories.filter { it != NO_CATEGORY } + info.categories).distinct()
        val obs = FhirBuild.observation(row, iso, entry, info, categories, p.lab.orEmpty())
            ?: return EditPlan(null, null, UiText(R.string.value_edit_core_value_unreadable))
        return EditPlan(obs.toString(), obs.getString("id"), null)
    }

    /** Error text resource if the new ID already belongs to another own value of the series (would overwrite it). */
    @StringRes fun collision(series: List<LabSeries>, oldRef: HcRef, newId: String): Int? =
        if (newId != oldRef.resourceId && series.any { s -> s.points.any { it.own && it.hcRef?.resourceId == newId } })
            R.string.value_edit_core_collision else null

    fun dateText(p: LabPoint): String = p.date.format(DDMMYYYY)
}
