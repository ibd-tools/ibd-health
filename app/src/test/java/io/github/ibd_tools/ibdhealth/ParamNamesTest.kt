package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale

class ParamNamesTest {
    private object NoStore : PrefsStore {
        override fun getString(key: String): String? = null
        override fun putString(key: String, value: String) = Unit
        override fun remove(key: String) = Unit
    }

    private fun rows(f: String) = ParamMatcher.parseCsv(File("src/main/assets/$f").readText()).drop(1)
    private val names = (rows("mapping.csv").map { it[2] } + rows("loinc.csv").map { it[0] }).distinct()
    private fun ser(name: String, categories: List<String> = emptyList(), key: String = "text:x|mg/l") =
        LabSeries(key, name, null, "mg/l", categories, listOf(LabPoint(LocalDate.of(2026, 1, 2), 1.0, null, "1", null, null, null)))

    @Test fun everyParameterHasOneEnglishName() {
        assertEquals(emptyList<String>(), names.filter { ParamNames.english(it) == null })
        val twice = names.groupBy { ParamMatcher.normName(ParamNames.english(it)!!) }.filter { it.value.size > 1 }.values
        // Share and absolute value differ only by “(%)”, which normName drops
        assertEquals(emptyList<String>(), names.groupBy { ParamNames.english(it)!!.lowercase() }.filter { it.value.size > 1 }.values.flatten())
        assertEquals(emptyList<List<String>>(), twice.toList())
    }

    @Test fun noGermanLeftInTheEnglishNames() {
        val german = Regex("[äöüß]|spiegel|anteil|absolut\\b|-ak\\b|zyten|quotient", RegexOption.IGNORE_CASE)
        assertEquals(emptyList<String>(), names.map { ParamNames.english(it)!! }.filter { german.containsMatchIn(it) })
    }

    @Test fun languageDecidesOnlyTheDisplay() {
        assertEquals("Hämoglobin", ParamNames.label("Hämoglobin", Locale.GERMAN))
        assertEquals("Hämoglobin", ParamNames.label("Hämoglobin", Locale.forLanguageTag("de-AT")))
        assertEquals("Haemoglobin", ParamNames.label("Hämoglobin", Locale.UK))
        assertEquals("Haemoglobin", ParamNames.label("Hämoglobin", Locale.FRENCH))   // resources fall back to English too
        assertEquals("LDL/HDL ratio (calculated)", ParamNames.label("LDL/HDL-Quotient (berechnet)", Locale.UK))
        assertEquals("Mein Testwert", ParamNames.label("Mein Testwert", Locale.UK))   // entered by the user
    }

    @Test fun categoriesAreTranslatedForDisplayOnly() {
        val left = Presets.CATEGORY_ORDER.filter { it !in setOf("TDM") && ParamNames.category(it, Locale.UK) == it }
        assertEquals(emptyList<String>(), left)
        assertEquals("Inflammation", ParamNames.category("Entzündung", Locale.UK)); assertEquals("Entzündung", ParamNames.category("Entzündung", Locale.GERMAN))
        assertEquals("My group", ParamNames.category("My group", Locale.UK))
        for (c in Presets.CATEGORY_ORDER) assertEquals(c, ParamNames.storedCategories(ParamNames.category(c, Locale.UK)))
        assertEquals("Entzündung;My group", ParamNames.storedCategories(" inflammation ; My group;"))
        assertEquals("", ParamNames.storedCategories(" "))
    }

    @Test fun storedNameNeverDependsOnTheLanguage() {
        val s = ser("Thrombozyten")
        assertEquals("Platelets", displayName(s, Locale.UK)); assertEquals("Thrombozyten", storedName(s))
        val nameless = ser("", key = "text:abc|mg/l")
        assertEquals("(no name, code abc)", displayName(nameless, Locale.UK)); assertEquals("(ohne Namen, Code abc)", storedName(nameless))
    }

    @Test fun searchFindsBothLanguages() {
        for (q in listOf("hämo", "Haemo", "hemoglobin", " HAEMOGLOBIN ")) assertTrue(q, ParamNames.matches("Hämoglobin", q))
        for (q in listOf("leuko", "leuco", "Leukocytes")) assertTrue(q, ParamNames.matches("Leukozyten", q))
        assertFalse(ParamNames.matches("Thrombozyten", "haemo"))
        assertEquals(listOf("Thrombozyten"), AddValueHelp.filterNames(listOf("Thrombozyten", "Kalium"), "platelet"))
    }

    @Test fun ownParameterCannotTakeAnEnglishNameInUse() {
        assertEquals(R.string.user_params_error_exists, UserParamCore(NoStore).add(UserParam("Haemoglobin", "g/dl", "", "", false, ""), names)?.res)
    }

    @Test fun englishDatesPutTheDayFirst() {
        assertEquals(Locale.UK, dateLocale(Locale.ENGLISH)); assertEquals(Locale.US, dateLocale(Locale.US)); assertEquals(Locale.GERMAN, dateLocale(Locale.GERMAN))
    }
}
