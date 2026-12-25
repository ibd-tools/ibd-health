package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

/** Searches the real bundled catalog (asset loinc_labor.tsv.gz); skipped if the asset is not found. */
class LoincRealAssetTest {
    companion object {
        private var catalog: List<CatalogEntry> = emptyList()

        private fun findAsset(): File? {
            val rel = listOf("src/main/assets", "app/src/main/assets", "android-viewer/app/src/main/assets")
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            repeat(5) {
                for (r in rel) for (n in listOf("loinc_labor.tsv.gz", "loinc_labor.tsv")) File(dir, "$r/$n").takeIf { it.isFile }?.let { return it }
                dir = dir?.parentFile
            }
            return null
        }

        @BeforeClass @JvmStatic fun load() {
            val f = findAsset() ?: return
            val raw = f.inputStream().buffered()
            val ins = if (f.name.endsWith(".gz")) GZIPInputStream(raw, 1 shl 16) else raw
            catalog = ins.bufferedReader(Charsets.UTF_8).use { LoincCatalog.parseTsv(it, "LOINC") }
        }
    }

    private fun codes(q: String, n: Int = 10) = LoincSearch.search(q, catalog, max = n).map { it.entry.code }

    @Test fun findsCommonQueries() {
        assumeTrue("Asset nicht gefunden", catalog.isNotEmpty())
        for (q in listOf("ana", "anti nuclear", "nuklear", "antinukleär", "nuclear", "crp", "calprotectin", "tsh", "ferritin",
            "hämoglobin", "haemoglobin", "dsdna", "ena", "ana serum")) {
            assertTrue("keine Treffer für '$q'", codes(q, 5).isNotEmpty())
        }
    }

    @Test fun anaCodesRankHigh() {
        assumeTrue("Asset nicht gefunden", catalog.isNotEmpty())
        // 5378-8 does not exist in the catalog; ANA ("Nuclear Ab") is 8061-4 (serum, rank 720) or 13066-6 (body fluid)
        for (q in listOf("ana", "anti nuclear")) {
            val c = codes(q, 10)
            assertTrue("$q -> $c", "8061-4" in c)
        }
        assertTrue("13066-6" in codes("nukleärer antikörper körperflüssigkeit", 10))
    }

    @Test fun searchIsFast() {
        assumeTrue("Asset nicht gefunden", catalog.isNotEmpty())
        codes("ana")   // warm up the index
        val t = System.nanoTime()
        for (q in listOf("ana", "anti nuclear", "nuklear", "crp", "dsdna", "hämoglobin")) codes(q)
        val ms = (System.nanoTime() - t) / 1_000_000 / 6
        println("Durchschnitt je Suche: $ms ms")
        assertTrue("zu langsam: $ms ms", ms < 1000)
    }
}
