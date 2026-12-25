package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import android.content.Context
import java.text.Normalizer

/**
 * Curated packages. "@x" refers to another package or a category.
 * [title] is the stored title (user text; for unrenamed default packages the German default, which is what
 * saved overrides contain). [titleRes] is set for unrenamed default packages and is what gets displayed.
 */
data class Preset(val id: String, val title: String, val entries: List<String>, @StringRes val titleRes: Int? = null) {
    fun displayTitle(ctx: Context): String = titleRes?.let { ctx.getString(it) } ?: title
}

object Presets {
    const val INFLAMMATION_ID = "entzuendung_erweitert"

    val DEFAULT = listOf(
        Preset("uebersicht", "Übersicht", listOf("CRP", "Calprotectin", "Hämoglobin", "Albumin", "Ferritin",
            "Thrombozyten", "Leukozyten", "25-OH-Vitamin D"),
            R.string.presets_title_uebersicht),
        Preset("entzuendung_erweitert", "Entzündung erweitert", listOf("CRP", "Calprotectin", "BSG", "Leukozyten",
            "Thrombozyten", "Neutrophile absolut", "Lymphozyten absolut", "NLR", "PLR", "LMR", "Albumin", "Ferritin"),
            R.string.presets_title_entzuendung_erweitert),
        Preset("rotes_blutbild", "Rotes Blutbild", listOf("Hämoglobin", "Hämatokrit", "Erythrozyten", "MCV", "MCH",
            "MCHC", "Erythrozytenverteilungsbreite", "Retikulozyten"),
            R.string.presets_title_rotes_blutbild),
        Preset("eisen", "Eisen", listOf("Eisen", "Ferritin", "Transferrin", "Transferrinsättigung",
            "sTFR", "sTFR/log(Ferritin)", "Hämoglobin", "MCV"),
            R.string.presets_title_eisen),
        Preset("vitamine_mineralien", "Vitamine & Mineralien", listOf("25-OH-Vitamin D", "Calcium", "Vitamin B12",
            "Holo-Transcobalamin", "Folsäure", "MCV"),
            R.string.presets_title_vitamine_mineralien),
        Preset("leberfunktion", "Leberfunktion", listOf("GPT (ALT)", "GOT (AST)", "Gamma-GT",
            "Alkalische Phosphatase", "Bilirubin", "Albumin", "Cholinesterase", "INR"),
            R.string.presets_title_leberfunktion),
        Preset("niere_elektrolyte", "Niere & Elektrolyte", listOf("Kreatinin", "eGFR", "Harnstoff", "Harnsäure",
            "Natrium", "Kalium"),
            R.string.presets_title_niere_elektrolyte),
        Preset("tdm_verlauf", "TDM-Verlauf", listOf("Infliximab-Spiegel", "Anti-Infliximab-AK",
            "Adalimumab-Spiegel", "Anti-Adalimumab-AK", "Ustekinumab-Spiegel", "Vedolizumab-Spiegel", "CRP", "Calprotectin"),
            R.string.presets_title_tdm_verlauf),
        Preset("eiweiss", "Eiweiß", listOf("Gesamteiweiß", "Albumin", "Elektrophorese-Albumin",
            "Elektrophorese-alpha-1-Globulin", "Elektrophorese-alpha-2-Globulin", "Elektrophorese-beta-1-Globulin",
            "Elektrophorese-beta-2-Globulin", "Elektrophorese-gamma-Globulin", "IgG"),
            R.string.presets_title_eiweiss),
        Preset("stoffwechsel", "Stoffwechsel", listOf("Glukose", "HbA1c", "Cholesterin gesamt", "HDL-Cholesterin",
            "LDL-Cholesterin", "Triglyceride"),
            R.string.presets_title_stoffwechsel),
        Preset("routine", "Routinekontrolle", listOf("@uebersicht", "@rotes_blutbild", "@differentialblutbild",
            "@eisen", "@leberfunktion", "@niere_elektrolyte", "@eiweiss", "@vitamine_mineralien"),
            R.string.presets_title_routine),
    )

    fun slug(s: String): String {
        val t = s.lowercase().replace("ß", "ss").replace("ä", "ae").replace("ö", "oe").replace("ü", "ue")
        return Normalizer.normalize(t, Normalizer.Form.NFKD).replace(Regex("[^a-z0-9]+"), "_").trim('_')
    }

    /** Exact name (case-insensitive) first, otherwise a unique substring. */
    fun find(token: String, series: List<LabSeries>): LabSeries? {
        series.firstOrNull { it.name.equals(token, ignoreCase = true) }?.let { return it }
        val hits = series.filter { it.name.contains(token, ignoreCase = true) }
        return hits.singleOrNull()
    }

    /** Resolves a package into time series (order is kept, duplicates are dropped, missing ones are skipped). */
    fun resolve(preset: Preset, series: List<LabSeries>, packages: List<Preset> = DEFAULT): List<LabSeries> {
        val out = LinkedHashMap<String, LabSeries>()
        fun go(entries: List<String>, seen: Set<String>) {
            for (e in entries) {
                if (e.startsWith("@")) {
                    val ref = e.drop(1)
                    if (ref in seen) continue
                    val p = packages.firstOrNull { it.id == ref }
                    if (p != null) {
                        go(p.entries, seen + ref)
                    } else {
                        series.filter { s -> s.categories.any { slug(it) == ref } }
                            .forEach { out.putIfAbsent(it.key, it) }
                    }
                } else {
                    find(e, series)?.let { out.putIfAbsent(it.key, it) }
                }
            }
        }
        go(preset.entries, setOf(preset.id))
        return out.values.filter { it.numeric }
    }

    /** Order of the categories in the list; unknown ones follow alphabetically. */
    val CATEGORY_ORDER = listOf(
        "Entzündung", "Blutbild", "Differentialblutbild", "Eisenstoffwechsel", "Vitamine", "Elektrolyte",
        "Niere", "Leber", "Pankreas", "Eiweiß/Elektrophorese", "Immunglobuline", "Gerinnung",
        "Glukosestoffwechsel", "Lipide", "Schilddrüse", "TDM", "Autoimmun/IBD-Serologie",
        "Infektionsserologie", "Tumormarker", "Enzyme (sonstige)", "Genetik", "Pharmakogenetik",
    )

    fun categorySortKey(c: String): String {
        val i = CATEGORY_ORDER.indexOf(c)
        return if (i >= 0) "%03d".format(i) else if (c == NO_CATEGORY) "zzz" else "999$c"
    }
}
