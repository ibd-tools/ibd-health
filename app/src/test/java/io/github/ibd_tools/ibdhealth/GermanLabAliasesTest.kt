package io.github.ibd_tools.ibdhealth

import java.io.File
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class GermanLabAliasesTest {
    private fun loadCatalog(): List<CatalogEntry>? {
        val asset = findBundledCatalogAsset() ?: return null
        val raw = asset.inputStream().buffered()
        val ins = if (asset.name.endsWith(".gz")) GZIPInputStream(raw, 1 shl 16) else raw
        return ins.bufferedReader(Charsets.UTF_8).use { LoincCatalog.parseTsv(it, "LOINC") }.takeIf { it.isNotEmpty() }
    }

    @Test fun aliasTableContainsNoLoincCodesAndHasLargeCoverage() {
        val loincLike = Regex("""\b\d{3,7}-\d\b""")
        assertTrue(
            "Expected >= 250 German lab alias keys, got ${GermanLabAliases.aliases.size}",
            GermanLabAliases.aliases.size >= 250,
        )
        for ((key, alias) in GermanLabAliases.aliases) {
            val allTerms = listOf(alias.canonicalConcept) + alias.synonyms
            for (term in allTerms) {
                assertFalse("Alias '$key' contains LOINC-like code in '$term'", loincLike.containsMatchIn(term))
            }
        }
        assertNull(GermanLabAliases.lookup("   "))
        assertNull(GermanLabAliases.lookup("Unbekannter Spezialparameter XYZ"))
        assertEquals(GermanLabAliases.lookup("Bili ges."), GermanLabAliases.lookup("  bili  ges  "))
        assertEquals(GermanLabAliases.lookup("TSH basal"), GermanLabAliases.lookup("tsh-basal"))
    }

    @Test fun everyAliasConceptMatchesBundledLoincCatalog() {
        val realCatalog = loadCatalog()
        assumeTrue("Bundled LOINC catalog not found", realCatalog != null)

        // Pick one representative key per distinct alias object
        val sampleKeys = GermanLabAliases.aliases.entries
            .groupBy { it.value }
            .map { (_, entries) -> entries.first().key }

        val dead = ArrayList<String>()
        for (key in sampleKeys) {
            val hits = GermanLabAliases.suggest(key, "", realCatalog!!, max = 5)
            val best = hits.firstOrNull()?.score ?: 0.0
            if (best < 0.6) {
                val alias = GermanLabAliases.aliases.getValue(key)
                dead += "$key ('${alias.canonicalConcept}', spec=${alias.specimen}) -> best=${"%.2f".format(best)}"
            }
        }
        assertTrue(
            "Aliases failing to match bundled catalog with score >= 0.6 (${dead.size}/${sampleKeys.size}):\n" +
                dead.joinToString("\n"),
            dead.isEmpty(),
        )
    }

    @Test fun realCatalogRanksCommonGermanAbbreviationsFirstWithoutAutoConfirming() {
        val realCatalog = loadCatalog()
        assumeTrue("Bundled LOINC catalog not found", realCatalog != null)

        val cases = listOf(
            Triple("GPT", "U/L", "1742-6"),
            Triple("GOT", "U/L", "1920-8"),
            Triple("GGT", "U/L", "2324-2"),
            Triple("y-GT", "U/L", "2324-2"),
            Triple("Alk. Phosphatase", "U/L", "6768-6"),
            Triple("Krea", "mg/dL", "2160-0"),
            Triple("Bili ges.", "mg/dL", "1975-2"),
            Triple("AP", "U/L", "6768-6"),
            Triple("Quick", "%", "5894-1"),
            Triple("TPZ", "%", "5894-1"),
            Triple("TfS", "%", "2502-3"),
            Triple("TSAT", "%", "2502-3"),
            Triple("iFOBT", "ug/g", "27396-1"),
            Triple("Ferr", "ng/mL", "2276-4"),
            Triple("TSH basal", "mIU/L", "3016-3"),
            Triple("HoloTC", "pmol/L", "32341-0"),
            Triple("HbA1c", "%", "4548-4"),
        )
        for ((label, unit, expectedCode) in cases) {
            assertNotNull("Expected alias for '$label'", GermanLabAliases.lookup(label))
            val item = LoincReconcile.itemFor(label, label, unit, realCatalog!!)
            assertTrue("Expected candidates for '$label' ($unit)", item.candidates.isNotEmpty())
            assertEquals(
                "Expected '$expectedCode' at rank 1 for '$label' ($unit), got ${item.candidates.map { it.entry.code to it.score }}",
                expectedCode,
                item.candidates.first().entry.code,
            )
            assertTrue(
                "Alias-expanded match for '$label' must not be auto-marked EINDEUTIG",
                item.kind != LoincReconcile.Kind.EINDEUTIG,
            )
        }
    }

    private fun findBundledCatalogAsset(): File? {
        val rel = listOf("src/main/assets", "app/src/main/assets", "android-viewer/app/src/main/assets")
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(5) {
            for (r in rel) for (n in listOf("loinc_labor.tsv.gz", "loinc_labor.tsv")) {
                File(dir, "$r/$n").takeIf { it.isFile }?.let { return it }
            }
            dir = dir?.parentFile
        }
        return null
    }
}
