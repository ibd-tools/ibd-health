package io.github.ibd_tools.ibdhealth

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate

/** Deleted means deleted: content goes after 30 days, and no backup brings anything back silently. All values are invented. */
class DeletionTest {
    private val day = 86_400_000L
    private class Io : LogIo { var t: String? = null; override fun read() = t; override fun write(text: String) { t = text }; override fun writeBackup(name: String, text: String) {} }
    private class Mem : StoolIo { val m = HashMap<String, String>(); override fun read(name: String) = m[name]; override fun write(name: String, text: String) { m[name] = text } }
    private fun batch(id: String, fp: String? = "f$id", refs: List<String> = listOf("crp-20300102"), csv: String? = null) = Batch(id, 5, "import", "Labor A", "02.01.2030", csv, emptyList(),
        refs.map { HcRef(it, "s") }, listOf(LogItem("CRP", "12,3", "mg/l")), fingerprint = fp)

    @Test fun deletedImportLosesItsValuesAfterThirtyDays() {
        val io = Io(); var now = 100 * day; val c = ImportLogCore(io, now = { now })
        c.record(batch("a")); assertEquals(batch("a"), c.all().single())
        c.markDeleted("a"); c.tidy(); assertTrue(io.t!!.contains("12,3"))
        now += 31 * day; c.tidy()
        for (x in listOf("12,3", "CRP", "Labor A", "02.01.2030", "crp-")) assertFalse(x, io.t!!.contains(x))
        assertTrue(c.all().single().let { it.id == "a" && it.deleted })
    }

    @Test fun oldDeletedEntriesGetTheFullPeriod() {
        val io = Io(); val now = 100 * day; val c = ImportLogCore(io, now = { now })
        c.record(batch("a").copy(deleted = true)); c.tidy()
        assertEquals(now, c.all().single().deletedAt); assertTrue(io.t!!.contains("12,3"))
    }

    @Test fun backupDoesNotBringBackDeletedReports() {
        val io = Io(); val c = ImportLogCore(io, now = { 100 * day })
        val a = batch("a"); val b = batch("b", refs = listOf("crp-20300102", "kalium-20300102"), fp = null, csv = "befund_2030-01-02.csv")
        c.record(a); c.record(b); c.markDeleted("a")
        fun r(vararg p: Pair<String, Any?>) = mapOf(*p)
        ImportLogCore.held(c.all(), listOf(a, b), 50 * day).let { h ->
            assertEquals(listOf("a"), h.batches.map { it.id })
            assertTrue(h.resourceIds.isEmpty())                        // b still holds the value
            assertTrue(h.holds(r("fingerprint" to "fa"))); assertFalse(h.holds(r("fingerprint" to "x")))
        }
        c.markDeleted("b")
        ImportLogCore.held(c.all(), listOf(a, b), 50 * day).let { h ->
            assertEquals(setOf("crp-20300102", "kalium-20300102"), h.resourceIds)
            val same = r("fingerprint" to "x", "laboratory" to "Labor A", "collection_date" to "2030-01-02", "csv_filename" to "befund_2030-01-02.csv")
            assertTrue(h.holds(same)); assertFalse(h.holds(same + ("csv_filename" to "befund_2030-01-02_2.csv")))
        }
    }

    @Test fun singleValuesAreRememberedWithoutTheirContent() {
        val io = Io(); val c = ImportLogCore(io, now = { 100 * day })
        c.record(batch("a", refs = listOf("crp-1", "kalium-1")))
        c.valuesDeleted(setOf("crp-1"))
        assertEquals(listOf("kalium-1"), c.all().first { it.id == "a" }.hcIds.map { it.resourceId })
        assertEquals(setOf("crp-1"), ImportLogCore.held(c.all(), emptyList(), 99 * day).resourceIds)
        assertTrue(ImportLogCore.held(c.all(), emptyList(), 101 * day).resourceIds.isEmpty())   // backup made after the deletion
        c.valueMoved("kalium-1", HcRef("kalium-2", "s")); assertEquals("kalium-2", c.all().first { it.id == "a" }.hcIds.single().resourceId)
        c.record(batch("n", refs = listOf("crp-1")))                    // entered again
        assertTrue(ImportLogCore.held(c.all(), emptyList(), 0).resourceIds.isEmpty())
    }

    @Test fun trashItemRoundTrip() {
        val i = ImportTrash.Item(batch("a"), "id", 7).apply {
            values = listOf("""{"id":"crp-1"}"""); report = Backup.LabReport(mapOf("fingerprint" to "fa"), listOf(mapOf("value_text" to "12,3")))
            files["befunde/geloescht/x.csv"] = "befunde/x.csv"
        }
        val r = ImportTrash.decode(ImportTrash.encode(i))
        assertEquals(listOf(i.batch, i.id, i.time, i.values, i.report, i.files.toMap()), listOf(r.batch, r.id, r.time, r.values, r.report, r.files.toMap()))
    }

    @Test fun diaryEntriesDeletedLaterAreOffered() {
        fun s(id: String, m: Long, del: Boolean = false) = StoolEntry(id, 1, "UTC", 4, false, "erfunden", m, del)
        val local = listOf(s("a", 9, true), s("b", 3, true), s("c", 9)); val backup = listOf(s("a", 5), s("b", 5), s("c", 5), s("d", 5))
        assertEquals(listOf("a"), deletedHere(local, backup).map { it.id })
        assertEquals(setOf("b", "c", "d"), mergeStools(local, backup, 10).filter { !it.deleted }.map { it.id }.toSet())
        assertFalse(mergeStools(local, listOf(s("a", 10)), 10).first { it.id == "a" }.deleted)
    }

    @Test fun emptiedEntriesCannotBeRestored() {
        var now = 100 * day; val c = StoolCore(Mem(), { now }, { "UTC" })
        val e = c.addStool(4, note = "erfunden"); c.deleteStool(e.id); now += 31 * day; c.tidy()
        assertEquals("", c.allStools().single().note); assertFalse(c.undoDeleteStool(e.id))
        val f = Flare("f", LocalDate.of(2030, 1, 1), null, 2, setOf(FlareKind.LABOR), "erfunden", 1, true).emptied()
        assertEquals(f, FlareCore.fromJson(FlareCore.toJson(f)))
    }

    @Test fun correctedMedicationKeepsReplacing() {
        val hc = listOf(Therapy("Medikament A", LocalDate.of(2030, 1, 5), null, ""))
        val own = TherapyEntry("i", "Medikament A", "", LocalDate.of(2030, 1, 12), null, 1, replaces = TherapyEntry.key("Medikament A", LocalDate.of(2030, 1, 5)))
        assertEquals(LocalDate.of(2030, 1, 12), TherapyEntry.combine(hc, listOf(TherapyEntry.fromJson(TherapyEntry.toJson(own)))).single().start)
    }

    @Test fun filesWithoutEntryStayAfterDamage() {
        val n = DocumentFiles.newName("pdf"); val now = 1000 * day
        assertTrue(DocumentFiles.expired(emptyList(), listOf(n to now - 90 * day), now, leftovers = false).isEmpty())
        assertEquals(listOf(n), DocumentFiles.expired(emptyList(), listOf(n to now - 90 * day), now))
        assertTrue(DocumentFiles.expired(emptyList(), listOf(n to now - 2 * day), now).isEmpty())
    }

    @Test fun interruptedArchiveIsNoBackup() {
        val core = Backup.encode(Backup.Data(), "app", 1); val n = DocumentFiles.newName("pdf")
        val ok = ByteArrayOutputStream(); BackupArchive.write(BackupCrypto.encrypt(ok, "passwort123"), core, "[]", "[]", emptyList(), listOf("DIARY"))
        assertEquals(listOf("DIARY"), BackupArchive.read(BackupCrypto.decrypt(ByteArrayInputStream(ok.toByteArray()), "passwort123")).gaps)
        val broken = object : InputStream() { var k = 200_000; override fun read(): Int = if (k-- > 0) 7 else throw IOException("weg") }
        val out = ByteArrayOutputStream()
        try { BackupArchive.write(BackupCrypto.encrypt(out, "passwort123"), core, "[]", "[]", listOf(BackupArchive.FileEntry(n) { broken })); fail() } catch (e: IOException) {}
        try { BackupArchive.read(BackupCrypto.decrypt(ByteArrayInputStream(out.toByteArray()), "passwort123")) { _, i -> i.readBytes() }; fail("accepted") } catch (e: Exception) {}
    }
}
