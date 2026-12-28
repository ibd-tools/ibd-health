package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes

/**
 * Texts created by the parsers, which have no Context. The app sets [resolve] so that they follow the app language;
 * without it (unit tests) the German fallback applies.
 */
object ParserText {
    enum class Msg(@StringRes val res: Int, val fallback: String) {
        PAGE(R.string.parser_page, "Seite %1\$d: %2\$s"),
        COLUMNS_MISMATCH(R.string.parser_columns_mismatch, "Spalten der Vorseite passten nicht, Zeilen ohne Kopfzeile gelesen"),
        DONOR_FORM(R.string.parser_donor_form, "Spendebogen (Plasma-/Blutspende) erkannt, nicht gelesen"),
        ANCHOR_FAILED(R.string.parser_anchor_failed, "Namensanker-Leser fehlgeschlagen (%1\$s), Spaltenleser verwendet"),
        NO_REPORT(R.string.parser_no_report, "kein Laborbefund erkannt (keine Ergebnisspalten, keine Zeilen aus Name, Zahl und Einheit)"),
        LINE_FAILED_ANCHOR(R.string.parser_line_failed_anchor, "Zeilen-Parser fehlgeschlagen (%1\$s), Anchor-Fallback verwendet"),
        LINE_FAILED_COLUMNS(R.string.parser_line_failed_columns, "Experimenteller Zeilen-Parser fehlgeschlagen (%1\$s), Spaltenleser verwendet"),
        NAME_ALIAS(R.string.parser_name_alias, "Name „%1\$s“ gilt als „%2\$s“ (Einheit + Referenz eindeutig)"),
        REF_DIFFERS(R.string.parser_ref_differs, "Referenz gelesen „%1\$s“, erwartet „%2\$s“ – Lesefehler oder Labor hat den Bereich geändert"),
        EMPTY_BOX(R.string.parser_empty_box, "–leer–"),
        BOX_MISMATCH(R.string.parser_box_mismatch, "Kästchen „%1\$s“ passt nicht zum Referenzbereich (erwartet „%2\$s“) – Wert oder Dezimalpunkt prüfen"),
        TEN_TIMES_ABOVE(R.string.parser_ten_times_above, "Wert über dem 10-Fachen der Obergrenze – Dezimalpunkt prüfen"),
        TENTH_BELOW(R.string.parser_tenth_below, "Wert unter einem Zehntel der Untergrenze – Dezimalpunkt prüfen"),
        TRUNCATED(R.string.parser_truncated, "Wert „%1\$s“ unvollständig"),
        MAGNITUDE(R.string.parser_magnitude, "Wert %1\$s passt nicht zur üblichen Größenordnung (%2\$s–%3\$s)"),
        BARE_REF(R.string.parser_bare_ref, "Referenz „%1\$s“ ohne Einheit, Wert evtl. zerrissen"),
        TORN(R.string.parser_torn, "Wert „%1\$s“ und Referenz „%2\$s“ sind evtl. Teile einer Zahl"),
        SEVERAL_DATES(R.string.parser_several_dates, "Tabelle mit mehreren Daten, Spalte %1\$s nicht sicher erkannt"),
        DATES_UNCLEAR(R.string.parser_dates_unclear, "Tabelle mit mehreren Daten nicht verstanden, der Wert gehört evtl. zu einem anderen Datum"),
        NUMBERS_IN_NAME(R.string.parser_numbers_in_name, "Zahlen im Namen und keine Einheit, Spalten evtl. verrutscht"),
        PLAUSIBILITY(R.string.parser_plausibility, "Plausibilität: %1\$s"),
        CROSS_VALUE(R.string.parser_cross_value, "Wert „%1\$s“"),
        CROSS_UNIT(R.string.parser_cross_unit, "Einheit „%1\$s“"),
        CROSS_REF(R.string.parser_cross_ref, "Referenz „%1\$s“"),
        CROSS_CHECK(R.string.parser_cross_check, "Gegenprobe (Anchor-Parser) las %1\$s"),
        LOW_CONFIDENCE(R.string.parser_low_confidence, "Texterkennung unsicher (%1\$d %%)"),
        NOTE_UNIT(R.string.parser_note_unit, "Einheit: %1\$s → %2\$s"),
        NOTE_REF(R.string.parser_note_ref, "Referenz: %1\$s → %2\$s"),
        NOTE_BOX(R.string.parser_note_box, "Kästchen: %1\$s → %2\$s (aus Referenz)"),
        NOTE_EMPTY(R.string.parser_note_empty, "(leer)"),
        NOTE_CONFUSION(R.string.parser_note_confusion, "(Verwechslung)"),
        FILE_OF(R.string.parser_file_of, "Datei %1\$d von %2\$d …"),
        FILE(R.string.parser_file, "Datei %1\$d"),
        PDF_PAGE(R.string.parser_pdf_page, "PDF-Seite %1\$d von %2\$d"),
        TEXT_LAYER(R.string.parser_text_layer, "%1\$s (Textebene) …"),
        OCR_MEMORY(R.string.parser_ocr_memory, "Zu wenig Arbeitsspeicher für die Texterkennung. Bitte die App neu starten und noch einmal versuchen."),
        NO_OCR(R.string.parser_no_ocr, "Keine Texterkennung verfügbar"),
        OCR_FAILED(R.string.parser_ocr_failed, "PaddleOCR latin fehlgeschlagen (%1\$s): %2\$s"),
        OCR_COMPARE(R.string.parser_ocr_compare, "PaddleOCR latin Vergleich %1\$s …"),
        OF_WHICH_FALLBACK(R.string.parser_of_which_fallback, "(davon %1\$d Fallback)"),
        PDF_UNREADABLE(R.string.parser_pdf_unreadable, "PDF nicht lesbar"),
        BITMAP_FAILED(R.string.parser_bitmap_failed, "Bitmap konnte nicht nach ARGB_8888 konvertiert werden"),
        ASSET_EMPTY(R.string.parser_asset_empty, "Asset %1\$s ist leer"),
        COPY_FAILED(R.string.parser_copy_failed, "%1\$s konnte nicht nach %2\$s kopiert werden"),
    }

    @Volatile var resolve: ((Int, Array<out Any>) -> String)? = null

    fun of(m: Msg, vararg args: Any): String =
        resolve?.invoke(m.res, args) ?: if (args.isEmpty()) m.fallback else String.format(m.fallback, *args)

    fun page(n: Int, text: String) = of(Msg.PAGE, n, text)

    /** Warnings of a column reader that no longer apply once the rows come from another reader. */
    fun isColumnWarning(w: String) = listOf(Msg.COLUMNS_MISMATCH, Msg.NO_REPORT).any { of(it).substringBefore(',').substringBefore(';') in w }
}
