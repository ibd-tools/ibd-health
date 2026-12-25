package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Backup round trip and rejection of damaged files. All values are invented. */
class BackupTest {
    private val data = Backup.Data(
        stools = listOf(StoolEntry("s1", 1_900_000_000_000, "Europe/Berlin", 4, true, "Notiz, mit \"Zeichen\"\nund Umbruch", 5, false, true),
            StoolEntry("s2", 1_900_000_100_000, "Europe/Berlin", 6, false, "", 9, true, false)),
        symptoms = listOf(SymptomEntry("y1", 1_900_000_000_000, "Europe/Berlin", "Müdigkeit", 2, "ä€", 7, false)),
        flares = listOf(Flare("f1", LocalDate.of(2030, 1, 2), null, 2, setOf(FlareKind.LABOR), "x", 3)),
        hrv = listOf(HrvRecord(1_900_000_000_000, "Europe/Berlin", 30, HrvStats(40.0, 3.689, 50.0, 60.0, 1.0, 300, 0, 300.0, 800.0, 700.0), HrvType.SPOT)),
        batches = listOf(Batch("b1", 1_900_000_000_000, "import", "Labor A", "02.01.2030", null, listOf("a.pdf"), listOf(HcRef("r", "s")), listOf(LogItem("Kalium", "4,4", "mmol/l")))),
        reports = listOf(Backup.LabReport(mapOf("fingerprint" to "abc", "csv_filename" to null, "row_count" to 1L),
            listOf(mapOf("source_name" to "Kalium", "target_factor" to 1.5, "page" to 1L, "value_text" to "4,4")))),
        prefs = mapOf("ui" to mapOf("s" to "a\nb", "b" to true, "i" to 7, "l" to 8_000_000_000L, "f" to 0.1f, "set" to setOf("x", "y"))),
        hcLabs = listOf("""{"resourceType":"Observation","id":"kalium-20300102"}"""),
        hcMeds = listOf("""{"resourceType":"MedicationStatement","id":"m"}"""),
        mapping = "lab_name,lab_unit,ziel,faktor,lab_ref\nKalium,mmol/l,Kalium,1,\n",
    )

    private fun reasonOf(b: ByteArray): Backup.Reason {
        try { Backup.decode(b) } catch (e: Backup.BackupException) { return e.reason }
        fail("accepted"); throw AssertionError()
    }

    /** Rewrites the zip; [edit] returns the new content or null to drop the entry. */
    private fun rezip(b: ByteArray, edit: (String, String) -> String?): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { o -> ZipInputStream(ByteArrayInputStream(b)).use { z ->
            while (true) { val e = z.nextEntry ?: break
                val t = edit(e.name, String(z.readBytes(), Charsets.UTF_8)) ?: continue
                o.putNextEntry(ZipEntry(e.name)); o.write(t.toByteArray(Charsets.UTF_8)); o.closeEntry() }
        } }
        return out.toByteArray()
    }

    @Test fun roundTripKeepsEverything() {
        val l = Backup.decode(Backup.encode(data, "app", 42))
        assertEquals(data, l.data); assertEquals("app", l.app); assertEquals(42L, l.createdMillis)
        assertEquals(Backup.Data(), Backup.decode(Backup.encode(Backup.Data(), "app", 1)).data)
    }

    @Test fun damagedFilesAreRejected() {
        val ok = Backup.encode(data, "app", 42)
        assertEquals(Backup.Reason.DAMAGED, reasonOf(rezip(ok) { n, t -> if (n == "stools.json") t.replace("\"b\":4", "\"b\":5") else t }))
        assertEquals(Backup.Reason.DAMAGED, reasonOf(rezip(ok) { n, t -> if (n == "flares.json") null else t }))
        assertEquals(Backup.Reason.DAMAGED, reasonOf(ok.copyOf(ok.size / 2)))
        assertEquals(Backup.Reason.NEWER_VERSION, reasonOf(rezip(ok) { n, t -> if (n == "manifest.json") t.replace("\"version\": 1", "\"version\": 2") else t }))
        assertEquals(Backup.Reason.NOT_A_BACKUP, reasonOf(rezip(ok) { n, t -> if (n == "manifest.json") null else t }))
        assertEquals(Backup.Reason.NOT_A_BACKUP, reasonOf("no zip".toByteArray())); assertEquals(Backup.Reason.NOT_A_BACKUP, reasonOf(ByteArray(0)))
    }

    /** Optional check across app versions: BACKUP_OUT writes the sample, BACKUP_IN must decode to the same data. */
    @Test fun sampleFileFromAnotherBuild() {
        System.getenv("BACKUP_OUT")?.let { File(it).writeBytes(Backup.encode(data, "app", 42)) }
        System.getenv("BACKUP_IN")?.let { assertEquals(data, Backup.decode(File(it).readBytes()).data) }
    }

    @Test fun privateMappingRowsComeFirstAndUnknownParametersAreIgnored() {
        val base = "lab_name,lab_unit,ziel,faktor,lab_ref\nKalium,mmol/l,Kalium,1,\n"
        val merged = MappingExtra.merge(base, "lab_name,lab_unit,ziel,faktor,lab_ref\n\"Kalium, S\",mmol/l,Kalium,1,3.1-5.2\nX,g/l,Unbekannt,1,\nKalium,mmol/l,Kalium,1,\n")
        assertEquals(listOf("Kalium, S", "Kalium"), ParamMatcher.load(merged, "parameter,loinc,ucum,faktor,export\n").mapping.map { it.labName })
        assertEquals(base, MappingExtra.merge(base, "")); assertEquals(base, MappingExtra.merge(base, "other,columns\n1,2\n"))
    }

    @Test fun knownEntriesFollowTheirValuesWhenTheyAreCopiedLater() {
        var stored: String? = null; var writes = 0
        val core = ImportLogCore(object : LogIo { override fun read() = stored; override fun write(text: String) { stored = text; writes++ } })
        fun batch(id: String, vararg refs: HcRef, deleted: Boolean = false) = Batch(id, 1, "import", "Labor A", "02.01.2030", null, emptyList(), refs.toList(), emptyList(), deleted)
        // First import without the copy: the references point to the old app
        core.merge(listOf(batch("a", HcRef("x", "old"), HcRef("y", "old")), batch("b", HcRef("z", "old")), batch("gone", HcRef("x", "old"), deleted = true)))
        // z belongs to an entry made here, so the restored one must not claim it
        core.record(batch("here", HcRef("z", "own")))
        val own = listOf(HcRef("x", "own"), HcRef("z", "own"))
        assertTrue(core.adopt(own))
        val m = core.all().associate { it.id to it.hcIds }
        assertEquals(listOf(HcRef("x", "own"), HcRef("y", "old")), m["a"])
        assertEquals(listOf(HcRef("z", "old")), m["b"]); assertEquals(listOf(HcRef("x", "old")), m["gone"])
        val n = writes; assertFalse(core.adopt(own)); assertEquals(n, writes)
    }

    @Test fun importLogKeepsKnownBatchesAndAddsNewOnes() {
        var stored: String? = null
        val core = ImportLogCore(object : LogIo { override fun read() = stored; override fun write(text: String) { stored = text } })
        val b = data.batches[0]
        core.record(b.copy(deleted = true)); core.merge(listOf(b, b.copy(id = "b2")))
        assertEquals(mapOf("b1" to true, "b2" to false), core.all().associate { it.id to it.deleted })
    }
}
