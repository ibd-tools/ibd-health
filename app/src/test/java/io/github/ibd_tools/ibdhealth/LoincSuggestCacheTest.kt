package io.github.ibd_tools.ibdhealth

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Persistent suggestion cache: round trip, invalidation, partial reuse (synthetic codes). */
class LoincSuggestCacheTest {
    private class MemIo(var text: String? = null, var writes: Int = 0) : SuggestCacheIo {
        override fun read() = text
        override fun write(text: String) { this.text = text; writes++ }
    }

    private fun code(n: Int): String = (0..9).map { "$n-$it" }.first { loincValid(it) }
    private val cK = code(9300001)
    private val cHb = code(9300002)

    private val cat = listOf(
        CatalogEntry(cK, "Potassium", "SCnc", "Ser/Plas", "Potassium [Moles/volume] in Serum or Plasma", scale = "Qn", ucum = "mmol/L",
            deLong = "Kalium im Serum oder Plasma", deComponent = "Kalium", deSystem = "Serum/Plasma"),
        CatalogEntry(cHb, "Hemoglobin", "MCnc", "Bld", "Hemoglobin [Mass/volume] in Blood", rank = 5, scale = "Qn", ucum = "g/dL",
            deLong = "Hämoglobin im Blut", deComponent = "Hämoglobin", deSystem = "Blut"),
    )
    private val byCode = cat.associateBy { it.code }

    private fun s(name: String, unit: String) =
        LabSeries("k:$name", name, null, unit, listOf("Labor"), listOf(LabPoint(LocalDate.of(2025, 1, 1), 1.0, null, "1", null, null, null)))

    private val series = listOf(s("Kalium", "mmol/L"), s("Hämoglobin", "g/dL"), s("Zzzxqy", "mg/L"))
    private val sig = SuggestCacheSignature.of(cat, 1234L)

    private fun fresh(): MutableMap<String, LoincReconcile.Item> {
        val m = HashMap<String, LoincReconcile.Item>()
        LoincReconcile.prepare(series, cat, cache = m)
        return m
    }

    @Test fun roundTripIsIdentical() {
        val m = fresh()
        assertTrue(m.values.any { it.candidates.isNotEmpty() })
        val io = MemIo(); val c = LoincSuggestCache(io)
        assertEquals(3, c.save(sig, m, series))
        val back = c.load(sig, byCode)
        assertEquals(m, back)
        val p1 = LoincReconcile.prepare(series, cat).resolve(emptyMap())
        val p2 = LoincReconcile.prepare(series, cat, cache = back).resolve(emptyMap())
        assertEquals(p1, p2)
    }

    @Test fun signatureChangeInvalidates() {
        val io = MemIo(); val c = LoincSuggestCache(io)
        c.save(sig, fresh(), series)
        assertTrue(c.load(sig.copy(version = sig.version + 1), byCode).isEmpty())
        assertTrue(c.load(sig.copy(assetBytes = 99L), byCode).isEmpty())
        assertTrue(c.load(sig.copy(entryCount = 3), byCode).isEmpty())
        assertTrue(c.load(sig.copy(fingerprint = 1L), byCode).isEmpty())
        assertTrue(c.load(SuggestCacheSignature.of(cat.reversed().take(1), 1234L), byCode).isEmpty())
        assertEquals(3, c.load(sig, byCode).size)
    }

    @Test fun corruptOrMissingFileGivesEmpty() {
        assertTrue(LoincSuggestCache(MemIo(null)).load(sig, byCode).isEmpty())
        assertTrue(LoincSuggestCache(MemIo("{kaputt")).load(sig, byCode).isEmpty())
    }

    @Test fun unknownCodeDropsOnlyThatItem() {
        val io = MemIo(); val c = LoincSuggestCache(io)
        c.save(sig, fresh(), series)
        val reduced = byCode - cK
        val back = c.load(sig, reduced)
        assertTrue(back.keys.none { it.contains("Kalium") })
        assertNotNull(back.keys.firstOrNull { it.contains("Zzzxqy") })
    }

    @Test fun partialReuseComputesOnlyNewSeries() {
        val io = MemIo(); val c = LoincSuggestCache(io)
        c.save(sig, fresh(), series)
        val loaded = c.load(sig, byCode)
        val more = series + s("Kalium", "mg/dL")   // same designation, different unit = new key
        val before = loaded.keys.toSet()
        var calls = 0
        val res = LoincReconcile.prepare(more, cat, cache = loaded) { _, _ -> calls++ }.resolve(emptyMap())
        assertEquals(setOf("k:Kalium|Kalium|mg/dL"), loaded.keys - before)
        assertEquals(LoincReconcile.prepare(more, cat).resolve(emptyMap()), res)
        // saving drops orphaned series
        c.save(sig, loaded, series)
        assertEquals(3, c.load(sig, byCode).size)
    }

    @Test fun fileIoIsAtomicAndRoundTrips() {
        val d = java.nio.file.Files.createTempDirectory("lsc").toFile()
        val f = java.io.File(d, "x.json")
        val io = FileSuggestCacheIo(f)
        assertEquals(null, io.read())
        io.write("a"); io.write("{\"b\":1}")
        assertEquals("{\"b\":1}", io.read())
        assertEquals(listOf("x.json"), d.list()!!.toList())
        d.deleteRecursively()
    }
}
