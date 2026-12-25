package io.github.ibd_tools.ibdhealth

/**
 * Geometry-first [LineParser] association. Used as default via [withLinePrimary]
 * (with automatic per-page [AnchorParser] fallback), in self-test comparison, and in offline replay.
 */
object ExperimentalRowAssociation {
    fun parsePages(pages: List<List<OcrWord>>, firstSeite: Int = 1): List<List<BefundRow>> =
        pages.mapIndexed { index, words -> LineParser.parse(words, firstSeite + index) }

    /**
     * Shared page scaffold of [withLinePrimary] and [withLineParser]: donor form suppression, call of
     * [LineParser.parse] with error protection and rebuilding of the page. Callers only define what happens on an
     * error and on an empty result. Pages without a word list (`old` longer than `pages`) remain unchanged.
     */
    private inline fun mapPages(
        old: List<BefundPage>,
        pages: List<List<OcrWord>>,
        firstSeite: Int,
        force: Set<Int>,
        onError: (i: Int, p: BefundPage, e: Exception) -> BefundPage,
        onEmpty: (i: Int, p: BefundPage) -> BefundPage,
        accept: (i: Int, p: BefundPage, rows: List<BefundRow>) -> Boolean = { _, _, _ -> true },
    ): List<BefundPage> =
        old.mapIndexed { i, p ->
            val words = pages.getOrNull(i) ?: return@mapIndexed p
            val seite = firstSeite + i
            if (i !in force && BefundParser.isDonorForm(words)) {
                return@mapIndexed BefundPage(
                    p.abnahme,
                    emptyList(),
                    listOf(ParserText.page(seite, ParserText.of(ParserText.Msg.DONOR_FORM))),
                    kind = PageKind.KEIN_BEFUND,
                    labor = p.labor,
                )
            }
            val rows = try {
                LineParser.parse(words, seite)
            } catch (e: Exception) {
                return@mapIndexed onError(i, p, e)
            }
            if (rows.isEmpty() || !accept(i, p, rows)) onEmpty(i, p) else pageWithRows(p, rows)
        }

    /**
     * Guard for pages that the page classifier rated as KEIN_BEFUND (cover letters, questionnaires):
     * [LineParser] rows turn them into a report only if the value structure is reliable,
     * i.e. at least two rows with reference and unit. Otherwise the anchor fallback decides.
     */
    internal fun hasReliableStructure(rows: List<BefundRow>): Boolean =
        rows.count { r -> r.referenz.any(Char::isDigit) && r.einheit.isNotBlank() } >= 2

    private fun pageWithRows(p: BefundPage, rows: List<BefundRow>): BefundPage =
        p.copy(
            rows = rows,
            columns = null,
            generic = null,
            kind = PageKind.BEFUND,
            warnings = p.warnings.filterNot { ParserText.isColumnWarning(it) },
        )

    /**
     * Primary import path: tries [LineParser] per page and falls back page-by-page to [AnchorParser]
     * whenever [LineParser] throws or yields no rows. Preserves donor-form suppression and `KEIN_BEFUND`.
     */
    fun withLinePrimary(
        old: List<BefundPage>,
        pages: List<List<OcrWord>>,
        anchor: AnchorParser?,
        firstSeite: Int = 1,
        force: Set<Int> = emptySet(),
    ): List<BefundPage> {
        fun fallback(i: Int, p: BefundPage, reason: String): BefundPage {
            val base = if (anchor != null) {
                val pageForce = if (i in force) setOf(0) else emptySet()
                BefundParser.withAnchor(listOf(p), listOf(pages[i]), anchor, firstSeite + i, pageForce).first()
            } else {
                p
            }
            return if (reason.isNotEmpty() && base.rows.isNotEmpty()) {
                base.copy(warnings = base.warnings + reason)
            } else {
                base
            }
        }
        return mapPages(
            old, pages, firstSeite, force,
            onError = { i, p, e ->
                fallback(i, p, ParserText.page(firstSeite + i, ParserText.of(ParserText.Msg.LINE_FAILED_ANCHOR, e.javaClass.simpleName)))
            },
            onEmpty = { i, p -> fallback(i, p, "") },
            accept = { i, p, rows -> i in force || p.kind != PageKind.KEIN_BEFUND || hasReliableStructure(rows) },
        )
    }

    /**
     * Replaces page rows using [LineParser] while preserving [BefundParser.withAnchor] safety invariants:
     * donor forms are suppressed unless forced, parser exceptions fall back to [old], and empty
     * non-forced `KEIN_BEFUND` pages stay `KEIN_BEFUND`.
     */
    fun withLineParser(
        old: List<BefundPage>,
        pages: List<List<OcrWord>>,
        firstSeite: Int = 1,
        force: Set<Int> = emptySet(),
    ): List<BefundPage> =
        mapPages(
            old, pages, firstSeite, force,
            onError = { i, p, e ->
                p.copy(
                    warnings = p.warnings + ParserText.page(firstSeite + i, ParserText.of(ParserText.Msg.LINE_FAILED_COLUMNS, e.javaClass.simpleName)),
                )
            },
            onEmpty = { i, p -> if (p.kind == PageKind.KEIN_BEFUND && i !in force) p else pageWithRows(p, emptyList()) },
        )
}
