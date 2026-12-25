package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoolCoreTest {
    private class MemIo : StoolIo {
        val files = mutableMapOf<String, String>()
        var failWrites = false
        override fun read(name: String) = files[name]
        override fun write(name: String, text: String) { if (failWrites) error("voll"); files[name] = text }
    }

    private var clock = 1_000_000L
    private fun core(io: MemIo = MemIo()) = StoolCore(io, { clock }, { "Europe/Berlin" })

    @Test fun addPersistsAndReloads() {
        val io = MemIo()
        val e = core(io).addStool(6, note = "n")
        val again = core(io)
        assertEquals(listOf(e), again.stools())
        assertEquals("Europe/Berlin", e.zoneId)
        assertTrue(io.files.containsKey("stuhlgang.json"))
    }

    @Test fun mucusPersistsAndJsonWithoutKeyIsFalse() {
        val io = MemIo()
        val c = core(io)
        c.addStool(4, mucus = true)
        assertTrue(core(io).stools().single().mucus)
        val old = "{\"v\":1,\"entries\":[{\"id\":\"o\",\"t\":5,\"z\":\"UTC\",\"b\":3,\"blood\":true,\"note\":\"\",\"m\":1,\"d\":false}]}"
        io.files["stuhlgang.json"] = old
        val o = core(io).stools().single()
        assertFalse(o.mucus); assertTrue(o.blood)
        val c2 = core(io); clock += 10
        val n = c2.updateStool(o.copy(mucus = true))!!
        assertTrue(n.mucus); assertTrue(n.modified > o.modified)
    }

    @Test fun newestFirstAndTombstoneHidden() {
        val c = core()
        val a = c.addStool(3, time = 100); val b = c.addStool(4, time = 300); val d = c.addStool(5, time = 200)
        assertEquals(listOf(b.id, d.id, a.id), c.stools().map { it.id })
        assertTrue(c.deleteStool(d.id))
        assertEquals(listOf(b.id, a.id), c.stools().map { it.id })
        assertEquals(3, c.allStools().size)            // tombstone stays
        assertTrue(c.allStools().first { it.id == d.id }.deleted)
    }

    @Test fun undoDeleteRestoresAndModifiedIncreases() {
        val c = core()
        val e = c.addStool(4, time = 10)
        c.deleteStool(e.id)
        val mDel = c.allStools()[0].modified
        c.undoDeleteStool(e.id)
        assertEquals(1, c.stools().size)
        assertTrue(c.allStools()[0].modified > mDel)   // strictly ascending despite identical clock
    }

    @Test fun updateChangesFieldsAndUnknownIsNull() {
        val c = core()
        val e = c.addStool(4, time = 10)
        val u = c.updateStool(e.copy(bristol = 7, blood = true, note = "x"))!!
        assertEquals(7, u.bristol); assertTrue(u.blood); assertTrue(u.modified > e.modified)
        assertEquals(u, c.stools()[0])
        assertNull(c.updateStool(e.copy(id = "nope")))
        assertFalse(c.deleteStool("nope"))
    }

    @Test fun validationRejectsBadValues() {
        val c = core()
        assertTrue(runCatching { c.addStool(0) }.isFailure)
        assertTrue(runCatching { c.addStool(8) }.isFailure)
        assertTrue(runCatching { c.addSymptom("Fieber", 4) }.isFailure)
        assertTrue(runCatching { c.addSymptom("  ", 1) }.isFailure)
    }

    @Test fun symptomsLifecycle() {
        val io = MemIo()
        val c = core(io)
        val s = c.addSymptom(" Fieber ", 2, "n", time = 5)
        assertEquals("Fieber", s.category)
        c.deleteSymptom(s.id)
        assertTrue(core(io).symptoms().isEmpty())
        c.undoDeleteSymptom(s.id)
        assertEquals(1, core(io).symptoms().size)
        assertFalse(core(io).isEmpty())
    }

    @Test fun mergeFromCsvReportsChange() {
        val c = core()
        val e = c.addStool(4, time = 10)
        assertFalse(c.mergeStools(listOf(e)))                          // identical
        assertFalse(c.mergeStools(listOf(e.copy(bristol = 2, modified = e.modified - 1))))  // older
        assertTrue(c.mergeStools(listOf(e.copy(bristol = 2, modified = e.modified + 5))))
        assertEquals(2, c.stools()[0].bristol)
        assertTrue(c.mergeStools(listOf(StoolEntry("z", 1, "UTC", 1, false, "", 3))))
        assertEquals(2, c.stools().size)
    }

    @Test fun restoreIntoEmptyStoreFromCsv() {
        val src = core(); src.addStool(5, true, "a,b", time = 111); src.addSymptom("Fieber", 3, time = 222)
        val csvS = StoolCsv.writeStools(src.allStools()); val csvY = StoolCsv.writeSymptoms(src.allSymptoms())
        val fresh = core()
        assertTrue(fresh.isEmpty())
        fresh.mergeStools(StoolCsv.parseStools(csvS).entries); fresh.mergeSymptoms(StoolCsv.parseSymptoms(csvY).entries)
        assertEquals(src.stools(), fresh.stools()); assertEquals(src.symptoms(), fresh.symptoms())
    }

    @Test fun corruptFileIsBackedUpNotLost() {
        val io = MemIo(); io.files["stuhlgang.json"] = "{kaputt"
        val c = core(io)
        assertTrue(c.stools().isEmpty())
        val bak = io.files.keys.single { it.startsWith("stuhlgang.json.defekt-") }
        assertEquals("{kaputt", io.files[bak])
        assertNotNull(c.loadError)
    }

    @Test fun corruptFileNotOverwrittenWhenBackupFails() {
        val io = MemIo(); io.files["stuhlgang.json"] = "{kaputt"; io.failWrites = true
        val c = core(io)
        c.addStool(4)                      // store ok, file locked
        assertEquals("{kaputt", io.files["stuhlgang.json"])
        assertNotNull(c.lastError); assertNotNull(c.loadError)
        io.failWrites = false
        assertTrue(c.reload())             // can be backed up now -> unlocked
        c.addStool(5)
        assertTrue(io.files.keys.any { it.startsWith("stuhlgang.json.defekt-") })
        assertEquals(2, core(io).stools().size)
    }

    @Test fun readErrorLocksWritesUntilReload() {
        val io = object : StoolIo {
            val files = mutableMapOf("stuhlgang.json" to "")
            var failRead = true
            override fun read(name: String): String? { if (failRead) throw java.io.IOException("E/A"); return files[name] }
            override fun write(name: String, text: String) { files[name] = text }
        }
        io.files.clear()
        val c = StoolCore(io, { clock }, { "Europe/Berlin" })
        val e = c.addStool(4)
        assertTrue(io.files.isEmpty())                 // nothing written
        assertNotNull(c.lastError); assertNotNull(c.loadError)
        io.files["stuhlgang.json"] = StoolCore.stoolToJson(e.copy(id = "alt", bristol = 2)).let { """{"v":1,"entries":[$it]}""" }
        io.failRead = false
        assertTrue(c.reload())
        assertNull(c.loadError)
        assertEquals(setOf("alt", e.id), c.stools().map { it.id }.toSet())   // old state + entry in the store
        c.addStool(5)
        assertEquals(3, StoolCore(io, { clock }).stools().size)
    }

    @Test fun brokenSingleEntriesAreSkippedAndFileBackedUp() {
        val io = MemIo()
        val good = StoolCore.stoolToJson(StoolEntry("g", 5, "Europe/Berlin", 3, false, "", 1, false))
        io.files["stuhlgang.json"] = """{"v":1,"entries":[$good,{"id":"x"},{"id":"y","t":"nan"}]}"""
        val c = core(io)
        assertEquals(listOf("g"), c.stools().map { it.id })
        assertTrue(c.loadError!!.any { it.res == R.string.stool_core_skipped && it.args.first() == 2 })
        assertEquals(1, io.files.keys.count { it.startsWith("stuhlgang.json.defekt-") })
        c.addStool(4)                                   // may write (original backed up)
        assertEquals(2, core(io).stools().size)
    }

    @Test fun writeFailureKeepsMemoryAndReportsError() {
        val io = MemIo(); io.failWrites = true
        val c = core(io)
        c.addStool(4)
        assertEquals(1, c.stools().size)
        assertNotNull(c.lastError)
        io.failWrites = false
        c.addStool(5)
        assertNull(c.lastError)
        assertEquals(2, core(io).stools().size)   // second write contains both
    }
}
