package io.github.ibd_tools.ibdhealth

/**
 * Collective PDFs/multiple photos: each page gets its own collection date and lab. Pages without their own date/lab inherit it from the
 * previous page of the same file (otherwise the default) and are marked; a date passed on from or to a portal screen has to be confirmed. Consecutive rows with the same (lab, collection date) form
 * a block; when saving, a separate report (CSV, Health Connect) is written per (lab, collection date).
 */
object ImportGroups {
    fun key(r: BefundRow) = r.labor to r.abnahme

    /** Rows of one file with date/lab per page; only = return just this page (0-based), inheritance still across all previous pages. */
    fun assignSource(si: Int, pages: List<BefundPage>, defaultLab: String, only: Int? = null): List<BefundRow> {
        var lastAb = ""; var lastLab = ""; var guessed = false; var portal = false
        val out = ArrayList<BefundRow>()
        for ((pi, p) in pages.withIndex()) {
            val ab = if (p.rowDates) p.abnahme else p.abnahme.ifEmpty { lastAb }
            val lab = p.labor.ifEmpty { lastLab.ifEmpty { defaultLab } }
            val geerbt = p.abnahme.isEmpty() || p.labor.isEmpty()
            if (p.abnahme.isNotEmpty()) { lastAb = p.abnahme; guessed = p.abnahmeGeraten; portal = p.portal }
            val ask = !p.rowDates && (guessed || (p.abnahme.isEmpty() && lastAb.isNotEmpty() && (portal || p.portal)))
            if (p.labor.isNotEmpty()) lastLab = p.labor
            if (only == null || only == pi) out += p.rows.map { it.copy(abnahme = it.abnahme.ifEmpty { ab }, labor = lab, quelle = si, kopfGeerbt = geerbt, datumGeraten = ask) }
        }
        return out
    }

    /** All files; derived rows (ElphDerive) per block directly after the block. */
    fun assign(sources: List<List<BefundPage>>, defaultLab: String, derive: (List<BefundRow>) -> List<BefundRow>): List<BefundRow> =
        withDerived(sources.flatMapIndexed { si, pages -> assignSource(si, pages, defaultLab) }, derive)

    fun withDerived(rows: List<BefundRow>, derive: (List<BefundRow>) -> List<BefundRow>): List<BefundRow> {
        val out = ArrayList<BefundRow>()
        for (b in blocks(rows)) {
            val part = rows.subList(b.first, b.last + 1)
            val h = part.first()
            out += part
            out += derive(part).map { it.copy(abnahme = h.abnahme, labor = h.labor, quelle = h.quelle, kopfGeerbt = h.kopfGeerbt, datumGeraten = h.datumGeraten) }
        }
        return out
    }

    /** Index ranges of consecutive rows with the same (lab, collection date). */
    fun blocks(rows: List<BefundRow>): List<IntRange> {
        val out = ArrayList<IntRange>(); var s = 0
        for (i in 1..rows.size) if (i == rows.size || key(rows[i]) != key(rows[i - 1])) { if (i > s) out += s until i; s = i }
        return out
    }

    /** For saving: all rows per (lab, collection date), in order of first appearance. */
    fun groups(rows: List<BefundRow>): List<Pair<Pair<String, String>, List<BefundRow>>> =
        rows.groupBy { key(it) }.toList()
}
