package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** Manually entered value: prefill, validation and row in the intermediate format (pure Kotlin, without Android). */
object ManualEntry {
    /** [labUsed]: lab of the point the reference comes from (null = no reference found). */
    data class Prefill(val unit: String, val referenz: String, val labUsed: String?)

    private val DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT)
    private val QUALITATIV = setOf("neg", "negativ", "negative", "pos", "positiv", "positive",
        "nicht nachgewiesen", "nachgewiesen", "not detected", "detected", "nicht reaktiv", "reaktiv")

    private fun num(d: Double): String = BigDecimal.valueOf(d).stripTrailingZeros().toPlainString()

    /** Reference the way the import prints it and ParamMatcher.parseRef reads it: "a - b", "bis x", "> x" (decimal point). */
    fun refString(p: LabPoint): String = when {
        p.refLow != null && p.refHigh != null -> "${num(p.refLow)} - ${num(p.refHigh)}"
        p.refHigh != null -> "bis ${num(p.refHigh)}"
        p.refLow != null -> "> ${num(p.refLow)}"
        else -> ""
    }

    fun prefill(series: LabSeries?, lab: String): Prefill {
        if (series == null) return Prefill("", "", null)
        val key = Stats.labKey(lab)
        val p = series.points.lastOrNull { it.hasRef && it.lab != null && Stats.labKey(it.lab) == key }
            ?: series.points.lastOrNull { it.hasRef }
        return if (p == null) Prefill(series.unit, "", null) else Prefill(series.unit, refString(p), p.lab)
    }

    /** Decimal comma → point for numeric values (also with a leading < / >); words like „negativ“ stay unchanged. */
    fun normalizeWert(wert: String): String {
        val w = wert.trim()
        return if (Regex("^([<>]=?)?\\s*\\d*,\\d+$").matches(w)) w.replace(',', '.') else w
    }

    fun buildRow(ziel: String, wert: String, einheit: String, referenz: String, lab: String, dateDdMmYyyy: String): BefundRow {
        val w = normalizeWert(wert); val ref = referenz.trim()
        return BefundRow(
            seite = 0, name = ziel, wert = w, flag = BefundParser.expectedFlag(w, ref) ?: "",
            referenz = ref, einheit = einheit.trim(), ziel = ziel,
            abnahme = dateDdMmYyyy, labor = lab, quelle = -1, manuell = true,
        )
    }

    /** Error text resource, or null if value and date (TT.MM.JJJJ, not in the future) are valid. */
    @StringRes fun validate(wert: String, dateDdMmYyyy: String, today: LocalDate = LocalDate.now()): Int? {
        val w = wert.trim()
        if (w.isEmpty()) return R.string.manual_entry_value_missing
        val okNum = Regex("""^([<>]=?)?\s*\d*[.,]?\d+$""").matches(w)
        if (!okNum && w.lowercase() !in QUALITATIV)
            return R.string.manual_entry_value_invalid
        val d = try { LocalDate.parse(dateDdMmYyyy.trim(), DATE_FMT) } catch (e: Exception) {
            return R.string.manual_entry_date_invalid
        }
        if (d.isAfter(today)) return R.string.manual_entry_date_future
        return null
    }
}
