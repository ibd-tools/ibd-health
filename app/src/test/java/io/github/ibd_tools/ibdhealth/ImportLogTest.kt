package io.github.ibd_tools.ibdhealth

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class ImportLogTest {
    private class MemIo(var text: String? = null) : LogIo {
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }

    private fun b(id: String, t: Long, deleted: Boolean = false) = Batch(
        id, t, "import", "Labor A", "05.03.2024", "befund_2024-03-05.csv", listOf("befund_2024-03-05_s1.pdf"),
        listOf(HcRef("ferritin-20240305", "src1")), listOf(LogItem("Ferritin", "55", "ng/ml")), deleted)

    @Test fun recordAndRoundTrip() {
        val io = MemIo(); val c = ImportLogCore(io)
        assertTrue(c.all().isEmpty())
        c.record(b("a", 1000))
        assertEquals(b("a", 1000), ImportLogCore(io).all().single())
        val nullCsv = b("n", 2000).copy(csvName = null, scanNames = emptyList(), hcIds = emptyList())
        c.record(nullCsv)
        assertEquals(nullCsv, c.all().first())
    }

    @Test fun newestFirst() {
        val c = ImportLogCore(MemIo())
        c.record(b("a", 1)); c.record(b("c", 3)); c.record(b("b", 2))
        assertEquals(listOf("c", "b", "a"), c.all().map { it.id })
    }

    @Test fun pruneKeepsNewestMax() {
        val c = ImportLogCore(MemIo(), max = 200)
        for (i in 1..205) c.record(b("x$i", i.toLong()))
        val all = c.all()
        assertEquals(200, all.size)
        assertEquals("x205", all.first().id); assertEquals("x6", all.last().id)
    }

    @Test fun sameReportElsewhereProtectsTheSharedCopy() {
        val x = b("x", 1); val twin = b("y", 2)
        assertTrue(ImportLogCore.sameReportElsewhere(x, listOf(x, twin)))
        assertFalse(ImportLogCore.sameReportElsewhere(x, listOf(x, twin.copy(deleted = true))))
        assertFalse(ImportLogCore.sameReportElsewhere(x, listOf(x, twin.copy(items = emptyList()))))
        assertFalse(ImportLogCore.sameReportElsewhere(x, listOf(x, twin.copy(lab = "Labor Z"))))
    }

    @Test fun markDeleted() {
        val c = ImportLogCore(MemIo())
        c.record(b("a", 1)); c.record(b("b", 2))
        assertTrue(c.markDeleted("a"))
        assertFalse(c.markDeleted("zzz"))
        assertEquals(listOf(false, true), c.all().map { it.deleted })
    }

    @Test fun corruptFile() {
        val io = MemIo("{nicht json")
        val c = ImportLogCore(io)
        assertTrue(c.all().isEmpty())
        // without a way to back up, nothing is ever overwritten
        assertTrue(runCatching { c.record(b("a", 1)) }.isFailure)
        assertEquals("{nicht json", io.text)
        io.text = "[{\"id\":\"ok\",\"t\":5},{\"kaputt\":1},3]"
        assertEquals(listOf("ok"), c.all().map { it.id })
    }

    @Test fun itemsFromRowsAndTitle() {
        val rows = listOf(
            BefundRow(1, "Ferritin im Serum", "55", "", "20 - 250", "ng/ml", ziel = "Ferritin"),
            BefundRow(1, "Kalium", "4,1", "", "", "mmol/l"),
            BefundRow(1, "", "", "", "", ""))
        val items = ImportLogCore.itemsFromRows(rows)
        assertEquals(listOf(LogItem("Ferritin", "55", "ng/ml"), LogItem("Kalium", "4,1", "mmol/l")), items)
        assertEquals("Ferritin: 55 ng/ml", ImportLogCore.itemLine(items[0]))
        val t = ImportLogCore.title(b("a", 0).copy(items = items), ZoneId.of("UTC"))
        assertEquals(LogTitle("01.01.1970 00:00", "Labor A", "05.03.2024", 2), t)
    }

    @Test fun uniqueNameTest() {
        assertEquals("a.csv", ImportLogCore.uniqueName({ false }, "a.csv"))
        assertEquals("a_3.csv", ImportLogCore.uniqueName({ it == "a.csv" || it == "a_2.csv" }, "a.csv"))
    }

    private class BakIo(var text: String?, val failBackup: Boolean = false) : LogIo {
        val backups = HashMap<String, String>()
        override fun read() = text
        override fun write(text: String) { this.text = text }
        override fun writeBackup(name: String, text: String) { if (failBackup) error("voll"); backups[name] = text }
    }

    @Test fun corruptFileIsBackedUpBeforeOverwrite() {
        val io = BakIo("{nicht json")
        val c = ImportLogCore(io, now = { 777L })
        assertTrue(runCatching { c.allOrThrow() }.isFailure)
        c.record(b("a", 1))
        assertEquals("{nicht json", io.backups["importe.json.bak-777"])
        assertEquals(1, c.all().size)
        assertEquals(1, c.allOrThrow().size)
    }

    @Test fun corruptFileNotOverwrittenWhenBackupFails() {
        val io = BakIo("{nicht json", failBackup = true)
        val c = ImportLogCore(io)
        assertTrue(runCatching { c.record(b("a", 1)) }.isFailure)
        assertEquals("{nicht json", io.text)
    }

    @Test fun partiallyCorruptEntriesAreBackedUp() {
        val io = BakIo("[{\"id\":\"ok\",\"t\":5},{\"kaputt\":1}]")
        val c = ImportLogCore(io, now = { 5L })
        c.record(b("n", 9))
        assertEquals(1, io.backups.size)
        assertEquals(listOf("n", "ok"), c.all().map { it.id })
    }

    @Test fun validFileNeedsNoBackup() {
        val io = BakIo(null); val c = ImportLogCore(io)
        c.record(b("a", 1)); c.record(b("b", 2))
        assertTrue(io.backups.isEmpty())
    }

    @Test fun exclusiveRefsSkipsRefsHeldByOtherBatches() {
        val shared = HcRef("x-20240101", "s"); val own = HcRef("y-20240101", "s")
        val one = b("1", 1).copy(hcIds = listOf(shared, own))
        val two = b("2", 2).copy(hcIds = listOf(shared))
        val gone = b("3", 3, deleted = true).copy(hcIds = listOf(own))
        assertEquals(listOf(own), ImportLogCore.exclusiveRefs(one, listOf(one, two, gone)))
        assertEquals(listOf(shared), ImportLogCore.exclusiveRefs(two, listOf(two)))
    }
}
