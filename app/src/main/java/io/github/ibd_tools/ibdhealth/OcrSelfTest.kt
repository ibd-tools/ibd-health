package io.github.ibd_tools.ibdhealth

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * OCR self-test: reads already known reports again and compares row by row with what the database
 * (Health Connect) holds for the same date. Pure logic without Android dependency (JVM-testable).
 * Writes nowhere; the debug export (zip) is created in SelfTestUi.
 */
enum class Cls { OK, WRONG, MISSED, EXTRA }

/** One comparison entry: one field of a parsed row, or a whole row (field = "zeile") for MISSED/EXTRA. */
data class FieldCmp(
    val src: String, val seite: Int, val row: Int, val nameRead: String, val ziel: String,
    val field: String, val expected: String, val got: String, val cls: Cls, val note: String = "", val datum: String = "",
)

/** Raw text recognition output of one page (for the OCR self-test/debug export; the parser uses only words with boxes). */
data class RawWord(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float,
                   val confidence: Float, val angle: Float, val line: Int)
data class RawLine(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float, val confidence: Float)
data class RawPage(val width: Int, val height: Int, val words: List<RawWord>, val lines: List<RawLine>)

/** One source (photo/PDF) for the export zip: file name in the zip, parser pages and raw output. */
data class ExportSource(val name: String, val mime: String, val pages: List<BefundPage>, val raw: List<RawPage>)

data class ParsedRow(val src: String, val row: BefundRow, val abnahme: String = "")

object OcrSelfTest {
    val FIELDS = listOf("name", "wert", "flag", "referenz", "einheit")

    private fun clean(r: Ref?): Pair<Double?, Double?>? {
        if (r == null || r.kind !in setOf("range", "max", "min")) return null
        // a lower bound of 0 is not stored in the database (0–50 ≙ < 50)
        return (r.lo?.takeIf { it != 0.0 }) to r.hi
    }

    private fun near(a: Double?, b: Double?, rel: Double): Boolean =
        if (a == null || b == null) a == b else kotlin.math.abs(a - b) <= rel * maxOf(kotlin.math.abs(a), kotlin.math.abs(b), 1e-9)

    private fun fm(d: Double?) = d?.let { fmt(it) } ?: "–"

    private val DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu")
    fun parseDate(s: String): LocalDate? = runCatching { LocalDate.parse(s.trim(), DATE_FMT) }.getOrNull()

    /**
     * Collective reports: each row is compared using the date of its own page (pages without a date inherit that of
     * the previous page of the same file, otherwise [fallback] applies). Rows with no date at all end up as EXTRA.
     */
    fun compareAll(rows: List<ParsedRow>, fallback: LocalDate?, data: LabData, m: ParamMatcher): List<FieldCmp> {
        val groups = LinkedHashMap<LocalDate?, MutableList<ParsedRow>>()
        for (r in rows) groups.getOrPut(parseDate(r.abnahme) ?: fallback) { ArrayList() }.add(r)
        val out = ArrayList<FieldCmp>()
        for ((d, rs) in groups) {
            if (d == null) { rs.forEachIndexed { i, pr -> out.add(FieldCmp(pr.src, pr.row.seite, i, pr.row.name, "", "zeile", "", "${pr.row.name} = ${pr.row.wert}", Cls.EXTRA, "kein Abnahmedatum erkannt")) }; continue }
            out.addAll(compare(rs, d, data, m).map { it.copy(datum = d.format(DATE_FMT)) })
        }
        return out
    }

    fun compare(rows: List<ParsedRow>, date: LocalDate, data: LabData, m: ParamMatcher): List<FieldCmp> {
        // expectation from the database: measurable, exported parameters with a value on this day
        val exp = LinkedHashMap<String, LabPoint>()
        for (s in data.series) {
            val info = m.info(s.name) ?: continue
            if (!info.export || s.name !in m.zielNames) continue
            s.points.firstOrNull { it.date == date }?.let { exp.putIfAbsent(s.name, it) }
        }
        val out = ArrayList<FieldCmp>(); val seen = HashSet<String>()
        for ((i, pr) in rows.withIndex()) {
            val r = pr.row
            fun add(f: String, e: String, g: String, c: Cls, note: String = "", ziel: String = "") =
                out.add(FieldCmp(pr.src, r.seite, i, r.name, ziel, f, e, g, c, note))
            val mr = m.match(r.name, r.einheit, r.referenz, r.wert, r.labor)
            val ziel = r.ziel.ifEmpty { mr.best?.ziel.orEmpty() }
            val line = "${r.name} = ${r.wert} ${r.einheit}".trim()
            if (ziel.isEmpty()) { add("zeile", "", line, Cls.EXTRA, "nicht zugeordnet (${mr.status})"); continue }
            if (!seen.add(ziel)) { add("zeile", "", line, Cls.EXTRA, "doppelt gelesen ($ziel)", ziel); continue }
            val p = exp[ziel]
            val entry = m.entryFor(ziel, r.name, r.einheit, r.labor)
            val info = m.info(ziel)
            if (p == null || entry == null || info == null) { add("zeile", "", line, Cls.EXTRA, "kein Wert in der Datenbank für $ziel an diesem Tag", ziel); continue }
            val fLab = entry.faktor; val f = info.faktor; val k = fLab * f
            // Name
            val nameOk = ParamMatcher.normName(r.name) == ParamMatcher.normName(entry.labName)
            add("name", entry.labName, r.name, if (nameOk) Cls.OK else Cls.WRONG, mr.note.orEmpty(), ziel)
            // value
            val q = Regex("""^([<>]=?)?\s*(\d*[.,]?\d+)$""").find(r.wert.trim())
            if (p.value != null && q != null) {
                val got = q.groupValues[2].replace(',', '.').toDouble() * k
                val cmpOk = (q.groupValues[1].ifEmpty { null }) == p.comparator
                val ok = cmpOk && near(got, p.value, if (k == 1.0) 1e-6 else 6e-3)
                add("wert", (p.comparator ?: "") + fmt(p.value), q.groupValues[1] + fmt(FhirBuild.rnd(got, 6)), if (ok) Cls.OK else Cls.WRONG,
                    if (k != 1.0) "in DB-Einheit umgerechnet (Faktor $k)" else "", ziel)
            } else {
                val ok = r.wert.trim().lowercase().replace("nicht nachg.", "nicht nachgewiesen") == p.display.trim().lowercase() ||
                    (p.value == null && q == null)
                add("wert", p.display, r.wert, if (ok) Cls.OK else Cls.WRONG, "", ziel)
            }
            // flag (as read, not derived from the reference): database H/L/N ↔ + / − / empty
            val eFlag = when (p.flag) { "H" -> "+"; "L" -> "-"; else -> "" }
            add("flag", eFlag.ifEmpty { "(leer)" }, r.flag.ifEmpty { "(leer)" }, if (eFlag == r.flag) Cls.OK else Cls.WRONG, "", ziel)
            // reference in database unit
            val pr2 = clean(ParamMatcher.parseRef(r.referenz))?.let { (lo, hi) -> lo?.times(k) to hi?.times(k) }
            val dr = (p.refLow?.takeIf { it != 0.0 }) to p.refHigh
            val refOk = if (pr2 == null) dr.first == null && dr.second == null
                else near(pr2.first, dr.first, 1e-2) && near(pr2.second, dr.second, 1e-2)
            add("referenz", if (dr.first == null && dr.second == null) "(keine)" else "${fm(dr.first)} – ${fm(dr.second)}",
                if (pr2 == null) "(keine)" else "${fm(pr2.first?.let { FhirBuild.rnd(it, 4) })} – ${fm(pr2.second?.let { FhirBuild.rnd(it, 4) })}",
                if (refOk) Cls.OK else Cls.WRONG,
                if (!refOk && pr2 == null && (dr.first != null || dr.second != null)) "Datenbank hat Referenz, Zeile las keine" else
                if (!refOk && pr2 != null && dr.first == null && dr.second == null) "Datenbank ohne Referenz" else "", ziel)
            // unit
            val unitOk = ParamMatcher.normUnit(r.einheit) == ParamMatcher.normUnit(entry.labUnit)
            add("einheit", entry.labUnit, r.einheit, if (unitOk) Cls.OK else Cls.WRONG, "", ziel)
        }
        for ((z, p) in exp) if (z !in seen)
            out.add(FieldCmp("", 0, -1, "", z, "zeile", "$z = ${p.display}", "", Cls.MISSED, "in der Datenbank, aber nicht gelesen (kann auch auf einer nicht fotografierten Seite stehen)"))
        return out
    }

    fun accuracy(c: List<FieldCmp>): Map<String, Pair<Int, Int>> =
        FIELDS.associateWith { f -> c.count { it.field == f && it.cls == Cls.OK } to c.count { it.field == f && it.cls != Cls.MISSED && it.cls != Cls.EXTRA } }

    private fun pct(p: Pair<Int, Int>) = if (p.second == 0) "–" else "${p.first}/${p.second} (${100 * p.first / p.second} %)"

    /** Short comparison of two parsers on the same images (correct per field, missing, surplus). */
    fun shadowMd(title: String, now: List<FieldCmp>, other: List<FieldCmp>): String {
        val a = accuracy(now); val b = accuracy(other)
        val sb = StringBuilder("\n## $title\n\n| Feld | Import | Vergleich |\n|---|---|---|\n")
        for (f in FIELDS) sb.append("| $f | ${pct(a[f]!!)} | ${pct(b[f]!!)} |\n")
        fun n(c: List<FieldCmp>, k: Cls) = c.count { it.cls == k }
        sb.append("| fehlend | ${n(now, Cls.MISSED)} | ${n(other, Cls.MISSED)} |\n| überzählig | ${n(now, Cls.EXTRA)} | ${n(other, Cls.EXTRA)} |\n")
        return sb.toString()
    }

    fun reportMd(env: Map<String, String>, date: String, sources: List<String>, c: List<FieldCmp>, warnings: List<String>): String {
        val sb = StringBuilder()
        sb.append("# OCR-Selbsttest\n\n")
        sb.append("**Enthält Gesundheitsdaten.** Nichts wurde automatisch gesendet.\n\n")
        for ((k, v) in env) sb.append("- $k: $v\n")
        sb.append("- Abnahmedatum: $date\n- Quellen: ${sources.joinToString(", ")}\n\n")
        val acc = accuracy(c)
        sb.append("## Genauigkeit je Feld (auf zugeordneten Zeilen)\n\n| Feld | richtig |\n|---|---|\n")
        for (f in FIELDS) sb.append("| $f | ${pct(acc[f]!!)} |\n")
        val rowsMatched = c.filter { it.field == "name" }.size
        sb.append("\nZugeordnete Zeilen: $rowsMatched · fehlend (in DB, nicht gelesen): ${c.count { it.cls == Cls.MISSED }} · überzählig: ${c.count { it.cls == Cls.EXTRA }}\n")
        val wrong = c.filter { it.cls == Cls.WRONG }
        sb.append("\n## Fehler nach Feld\n")
        for (f in FIELDS) {
            val w = wrong.filter { it.field == f }
            if (w.isEmpty()) continue
            sb.append("\n### $f (${w.size})\n")
            w.take(25).forEach { sb.append("- ${it.nameRead.ifEmpty { it.ziel }}: gelesen „${it.got}“, erwartet „${it.expected}“${if (it.note.isNotEmpty()) " – ${it.note}" else ""}\n") }
            if (w.size > 25) sb.append("- … ${w.size - 25} weitere (siehe comparison.csv)\n")
        }
        val missed = c.filter { it.cls == Cls.MISSED }
        if (missed.isNotEmpty()) { sb.append("\n## Nicht gelesen (${missed.size})\n"); missed.take(40).forEach { sb.append("- ${it.expected}\n") } }
        val extra = c.filter { it.cls == Cls.EXTRA }
        if (extra.isNotEmpty()) { sb.append("\n## Überzählig / nicht zuordenbar (${extra.size})\n"); extra.take(40).forEach { sb.append("- ${it.got} – ${it.note}\n") } }
        if (warnings.isNotEmpty()) { sb.append("\n## Warnungen des Parsers\n"); warnings.take(30).forEach { sb.append("- $it\n") } }
        return sb.toString()
    }

    fun csv(c: List<FieldCmp>): String {
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        return (listOf("datum,quelle,seite,zeile,name_gelesen,ziel,feld,erwartet,gelesen,klasse,hinweis") + c.map {
            listOf(it.datum, it.src, it.seite.toString(), it.row.toString(), it.nameRead, it.ziel, it.field, it.expected, it.got, it.cls.name, it.note).joinToString(",") { s -> q(s) }
        }).joinToString("\n") + "\n"
    }

    // ---- JSON for the export ----
    fun wordsJson(sources: List<ExportSource>): JSONObject = JSONObject().put("sources", JSONArray(sources.map { s ->
        JSONObject().put("file", s.name).put("mime", s.mime).put("pages", JSONArray(s.raw.map { p ->
            JSONObject().put("width", p.width).put("height", p.height).put("exif_angewendet", true)
                .put("words", JSONArray(p.words.map { w -> JSONArray(listOf(w.text, w.left, w.top, w.right, w.bottom, w.confidence, w.angle, w.line)) }))
                .put("lines", JSONArray(p.lines.map { l -> JSONArray(listOf(l.text, l.left, l.top, l.right, l.bottom, l.confidence)) }))
        }))
    })).put("word_fields", JSONArray(listOf("text", "left", "top", "right", "bottom", "confidence", "angle", "line")))

    fun rowsJson(sources: List<ExportSource>): JSONObject = JSONObject().put("sources", JSONArray(sources.map { s ->
        JSONObject().put("file", s.name).put("pages", JSONArray(s.pages.map { p ->
            JSONObject().put("abnahme", p.abnahme).put("warnings", JSONArray(p.warnings))
                .put("columns", p.columns?.let { c -> JSONObject().put("schraeg_grad", Math.toDegrees(c.th)).put("xErgebnis", c.xE).put("xReferenz", c.xR)
                    .put("xEinheit", c.xEin).put("xMaterial", c.xMat).put("wd", c.wd).put("hh", c.hh) })
                .put("rows", JSONArray(p.rows.map { r ->
                    JSONObject().put("seite", r.seite).put("name", r.name).put("wert", r.wert).put("flag", r.flag)
                        .put("referenz", r.referenz).put("einheit", r.einheit).put("gelesen", r.gelesen).put("ziel", r.ziel).put("korrigiert", r.korrigiert).put("uneinig", r.uneinig)
                }))
        }))
    }))
}
