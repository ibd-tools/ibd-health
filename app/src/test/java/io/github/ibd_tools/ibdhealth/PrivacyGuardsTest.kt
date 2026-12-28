package io.github.ibd_tools.ibdhealth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class PrivacyGuardsTest {
    @Test fun withoutDeviceLockTheAppOpensButSaysSo() {
        val s = LockState()
        assertEquals(LockGate.OPEN, s.gate(false, true, 0))
        assertEquals(LockGate.LOCKED, s.gate(true, true, 10)); assertFalse(s.unlocked)
        assertEquals(LockGate.UNPROTECTED, s.gate(true, false, 20)); assertTrue(s.unlocked)
        s.left(1000); assertEquals(LockGate.OPEN, s.gate(true, true, 2000))
        s.left(3000); assertEquals(LockGate.LOCKED, s.gate(true, true, 6000))
    }

    @Test fun nothingIsLeftToTheSystemBackup() {
        val rules = java.io.File("src/main/res/xml/data_extraction_rules.xml").readText()
        for (part in listOf("cloud-backup", "device-transfer")) {
            val body = rules.substringAfter("<$part>").substringBefore("</$part>")
            for (d in listOf("root", "file", "database", "sharedpref", "external")) assertTrue("$part $d", "<exclude domain=\"$d\" path=\".\" />" in body)
            assertFalse("<include" in body)
        }
    }

    @Test fun settingsOfTheWrongTypeAreLeftOut() {
        val (ok, skipped) = PrefSchema.check(mapOf("ui" to mapOf("start_tab" to 3, "trends_span" to 92f, "unknown" to "x"),
            "import" to mapOf("write_hc" to true, "tree" to "content://x"), "other_file" to mapOf("a" to "b"), "trends" to mapOf("persist" to 2L)))
        assertEquals(mapOf("trends_span" to 92f), ok["ui"])
        assertEquals(setOf("write_hc", "tree"), ok["import"]!!.keys)   // "tree" is skipped silently when writing
        assertEquals(setOf("ui/start_tab", "ui/unknown", "other_file/a", "trends/persist"), skipped.toSet())
        assertEquals(BackupExport.PREF_FILES.toSet(), PrefSchema.KEYS.keys)
    }

    @Test fun settingsSurviveTheBackupWithTheirTypes() {
        val p = mapOf("energy_calib" to mapOf("birth_year" to 1990, "weight_kg" to 70.5f, "sex" to "F"), "ui" to mapOf("language_notice_dismissed" to true))
        assertEquals(p to emptyList<String>(), PrefSchema.check(Backup.decode(Backup.encode(Backup.Data(prefs = p), "app", 1)).data.prefs))
    }

    private fun archive(vararg f: Pair<String, ByteArray>) = ByteArrayOutputStream().also { o ->
        BackupArchive.write(o, Backup.encode(Backup.Data(), "app", 1), "[]", "[]", f.map { (n, b) -> BackupArchive.FileEntry(n) { b.inputStream() } })
    }.toByteArray()

    @Test fun tooLargeFilesAreRefusedEvenIfNobodyReadsThem() {
        val n = DocumentFiles.newName("pdf"); val a = archive(n to ByteArray(500_000))
        assertTrue(a.size < 50_000)
        assertEquals(500_000L, BackupArchive.read(a.inputStream(), 500_000).sizes[n])
        val e = assertThrows(Backup.BackupException::class.java) { BackupArchive.read(a.inputStream(), 499_999) }
        assertEquals(Backup.Reason.DAMAGED, e.reason)
        var got = 0L
        assertThrows(Backup.BackupException::class.java) { BackupArchive.read(a.inputStream(), 100_000) { _, i -> val b = ByteArray(8192); while (true) { val r = i.read(b); if (r < 0) break; got += r } } }
        assertTrue(got <= 100_000)
    }

    @Test fun onlyListedAndMissingFilesNeedSpace() {
        val sizes = mapOf("a" to 10L, "b" to 20L, "stranger" to 4000L)
        assertEquals(10L, BackupArchive.bytesToWrite(sizes, setOf("a", "b", "c")) { it == "b" })
    }

    @Test fun plainFileWithTheEncryptedNameIsSuspicious() {
        assertTrue(FullBackup.unexpectedlyPlain("ibd-health-2030-01-02.ibdbackup", false)); assertTrue(FullBackup.unexpectedlyPlain("X.IBDBACKUP", false))
        assertTrue(FullBackup.unexpectedlyPlain(null, false))
        assertFalse(FullBackup.unexpectedlyPlain("ibd-health-2030-01-02.zip", false)); assertFalse(FullBackup.unexpectedlyPlain(null, true))
    }

    @Test fun forcedRunWaitsAndOrdinaryOneIsDropped() = runBlocking {
        val q = RunQueue(); val gate = CompletableDeferred<Unit>(); val log = ArrayList<String>(); var folder = "old"
        val first = launch { q.run(false) { val f = folder; gate.await(); log += f } }
        yield()
        folder = "new"
        q.run(false) { log += "dropped" }
        val forced = List(3) { launch { q.run(true) { log += folder } } }
        yield(); assertEquals(emptyList<String>(), log)
        gate.complete(Unit); first.join(); forced.forEach { it.join() }
        assertEquals(listOf("old", "new"), log)
        q.run(true) { log += "again" }; assertEquals("again", log.last())
    }

    @Test fun onlyUnusedFoldersAreGivenBack() {
        assertEquals(listOf("c"), FolderAccess.unused(listOf("a", "b", "c"), listOf("a", "b")))
        assertEquals(listOf("a"), FolderAccess.unused(listOf("a"), listOf(null, null)))
    }

    @Test fun bodyCacheGoesWithItsPermissions() {
        assertTrue(BodyCache.revoked(setOf("hr", "sleep"), setOf("hr"))); assertTrue(BodyCache.revoked(setOf("hr"), emptySet()))
        assertFalse(BodyCache.revoked(setOf("hr"), setOf("hr", "sleep")))
    }
}
