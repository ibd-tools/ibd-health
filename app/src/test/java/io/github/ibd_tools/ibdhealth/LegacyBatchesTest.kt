package io.github.ibd_tools.ibdhealth

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class LegacyBatchesTest {
    private fun p(d: String, own: Boolean = true, ref: HcRef? = HcRef("r-$d", "s"), lab: String? = null, disp: String = "5") =
        LabPoint(LocalDate.parse(d), 5.0, null, disp, null, null, null, lab, ref, own)
    private fun s(name: String, vararg pts: LabPoint) = LabSeries(name, name, null, "mg/dl", emptyList(), pts.toList())

    @Test fun excludesForeignAndLoggedAndNoRef() {
        val a = p("2024-03-05", ref = HcRef("a", "s"))
        val b = p("2024-03-05", ref = HcRef("b", "s"))
        val foreign = p("2024-03-05", own = false, ref = HcRef("f", "s"))
        val noRef = p("2024-03-05", ref = null)
        val r = LegacyBatches.group(listOf(s("X", a, b, foreign, noRef)), setOf(HcRef("b", "s")))
        assertEquals(1, r.size)
        assertEquals(listOf(HcRef("a", "s")), r[0].hcIds)
    }

    @Test fun sourceIdMustMatchToBeLogged() {
        val a = p("2024-03-05", ref = HcRef("a", "s1"))
        assertEquals(1, LegacyBatches.group(listOf(s("X", a)), setOf(HcRef("a", "other"))).size)
        assertTrue(LegacyBatches.group(listOf(s("X", a)), setOf(HcRef("a", "s1"))).isEmpty())
    }

    @Test fun oneEntryPerDateAndLabNewestFirst() {
        val r = LegacyBatches.group(listOf(
            s("Ferritin", p("2024-01-02", lab = "L1"), p("2024-03-05", lab = "L2", disp = "<5")),
            s("TSH", p("2024-03-05", lab = "L2", ref = HcRef("y", "s")), p("2024-03-05", lab = "L1", ref = HcRef("z", "s"))),
        ), emptySet())
        assertEquals(listOf("legacy-2024-03-05-L1", "legacy-2024-03-05-L2", "legacy-2024-01-02-L1"), r.map { it.id })
        val b = r[1]
        assertEquals("alt", b.kind); assertEquals("L2", b.lab); assertEquals("05.03.2024", b.dateDdMmYyyy)
        assertNull(b.csvName); assertEquals(2, b.hcIds.size)
        assertEquals(LogItem("Ferritin", "<5", "mg/dl"), b.items[0])
        assertTrue(r.first().timeMillis > r.last().timeMillis)
    }

    @Test fun valuesWithoutAnEntryAreLoggedOnce() {
        var stored: String? = null
        val core = ImportLogCore(object : LogIo { override fun read() = stored; override fun write(text: String) { stored = text } })
        val a = p("2024-03-05", ref = HcRef("a", "s"), lab = "L1"); val b = p("2024-03-05", ref = HcRef("b", "s"), lab = "L1")
        core.addUnlogged(core.unlogged(listOf(s("A", a))))
        core.addUnlogged(core.unlogged(listOf(s("A", a), s("B", b))))   // later more values of the same report
        assertEquals(listOf("a", "b"), core.all().single().hcIds.map { it.resourceId }); assertEquals(2, core.all().single().items.size)
        assertTrue(core.unlogged(listOf(s("A", a), s("B", b))).isEmpty())
        // Deleted: gone for good, but the same values restored later get their entry back
        core.valuesDeleted(setOf("a", "b")); core.markDeleted(core.all().first { it.kind == "alt" }.id)
        core.addUnlogged(core.unlogged(listOf(s("A", a))))
        assertEquals(listOf("a"), core.all().single { !it.deleted }.hcIds.map { it.resourceId })
    }

    @Test fun aDamagedLogIsNeverReplaced() {
        var stored: String? = "[{broken"
        val core = ImportLogCore(object : LogIo { override fun read() = stored; override fun write(text: String) { stored = text } })
        val a = s("A", p("2024-03-05"))
        for (f in listOf<() -> Unit>({ core.unlogged(listOf(a)) }, { core.adopt(listOf(HcRef("a", "s"))) }, { core.addUnlogged(LegacyBatches.group(listOf(a), emptySet())) }))
            assertThrows(ImportLogException::class.java) { f() }
        assertEquals("[{broken", stored)
    }

    @Test fun emptyLabAndDuplicateRefs() {
        val x = p("2024-03-05", ref = HcRef("a", "s"))
        val r = LegacyBatches.group(listOf(s("A", x), s("B", x)), emptySet())
        assertEquals("", r.single().lab); assertEquals(1, r.single().hcIds.size)
    }
}
