package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvMirrorCoreTest {
    @Test fun folderStoredInTheWrongPlaceIsTakenOverOnlyIfItIsUsableAndTheOnlyOne() {
        val a = "content://example/tree/a"; val b = "content://example/tree/b"
        assertEquals(a, CsvMirror.adopted(a, null, listOf(b, a)))
        assertEquals(null, CsvMirror.adopted(a, b, listOf(a, b)))   // chosen elsewhere: that one stays
        assertEquals(null, CsvMirror.adopted(a, null, listOf(b)))   // access has been given back
        assertEquals(null, CsvMirror.adopted(null, null, listOf(a)))
    }

    private class Mem : MirrorDir {
        val f = mutableMapOf<String, String>()
        var failWriteOf: String? = null
        var corruptWriteOf: String? = null
        override fun exists(name: String) = f.containsKey(name)
        override fun read(name: String) = f[name]
        override fun write(name: String, text: String): Boolean {
            if (name == failWriteOf) return false
            f[name] = if (name == corruptWriteOf) text.dropLast(1) else text; return true
        }
    }
    private val parse = { t: String -> t.lines().filter { it.isNotBlank() } to t.lines().count { it == "bad" } }

    private fun run(d: Mem, merged: MutableList<List<String>>, render: String): List<UiText> {
        val pr = ArrayList<UiText>()
        CsvMirrorFile.sync(d, "x.csv", { t -> parse(t).let { it.first.filter { l -> l != "bad" } to it.second } }, { merged += it }, { render }, pr)
        return pr
    }

    @Test fun createsNewFileWithoutBak() {
        val d = Mem(); val m = ArrayList<List<String>>()
        assertTrue(run(d, m, "a\n").isEmpty())
        assertEquals("a\n", d.f["x.csv"]); assertEquals(listOf(emptyList<String>()), m); assertTrue("x.csv.bak" !in d.f)
    }

    @Test fun overwriteKeepsBakAndVerifies() {
        val d = Mem(); d.f["x.csv"] = "a\n"; val m = ArrayList<List<String>>()
        assertTrue(run(d, m, "a\nb\n").isEmpty())
        assertEquals("a\nb\n", d.f["x.csv"]); assertEquals("a\n", d.f["x.csv.bak"])
    }

    @Test fun unchangedDoesNotWrite() {
        val d = Mem(); d.f["x.csv"] = "a\n"
        assertTrue(run(d, ArrayList(), "a\n").isEmpty()); assertTrue("x.csv.bak" !in d.f)
    }

    @Test fun unreadableLinesBlockOverwrite() {
        val d = Mem(); d.f["x.csv"] = "a\nbad\n"
        val p = run(d, ArrayList(), "a\nb\n")
        assertEquals(1, p.size); assertEquals("a\nbad\n", d.f["x.csv"])
    }

    @Test fun failedVerificationRestoresOldContent() {
        val d = Mem(); d.f["x.csv"] = "a\n"; d.corruptWriteOf = "x.csv"
        val p = run(d, ArrayList(), "a\nb\n")
        assertEquals(1, p.size); assertEquals(R.string.csv_mirror_unconfirmed_restored, p[0].res)
        d.corruptWriteOf = null
        assertEquals("a\n", d.f["x.csv.bak"])
    }

    @Test fun bakFailureAbortsBeforeTouchingFile() {
        val d = Mem(); d.f["x.csv"] = "a\n"; d.failWriteOf = "x.csv.bak"
        assertEquals(1, run(d, ArrayList(), "a\nb\n").size); assertEquals("a\n", d.f["x.csv"])
    }

    private class MemIo : StoolIo { val m = HashMap<String, String>(); override fun read(name: String) = m[name]; override fun write(name: String, text: String) { m[name] = text } }
    private val file = StoolDefaults.STOOL_CSV
    private fun core() = StoolCore(MemIo(), clock = { 1_900_000_000_000L })
    private fun sync(d: Mem, c: StoolCore) = ArrayList<UiText>().also { p ->
        CsvMirrorFile.sync(d, file, { StoolCsv.parseStools(it, c.allStools()).let { r -> r.entries to r.skipped } }, { c.mergeStools(it) }, { StoolCsv.writeStools(c.allStools()) }, p) }

    /** Wherever writing stops, the next sync repairs the file and nothing is lost or comes back. */
    @Test fun interruptedWritingIsRepairedAtEveryPlace() {
        val c = core(); val d = Mem(); val gone = c.addStool(3, note = "one"); c.addStool(5, note = "two, with\nline break and \"quotes\""); c.addStool(6, note = "three"); assertTrue(sync(d, c).isEmpty())
        val before = d.f[file]!!; c.deleteStool(gone.id); assertTrue(sync(d, c).isEmpty()); val full = d.f[file]!!; assertEquals(before, d.f["$file.bak"])
        for (n in 0 until full.length) {
            d.f[file] = full.take(n); d.f["$file.bak"] = before
            assertEquals("$n", emptyList<UiText>(), sync(d, c)); assertEquals("$n", full, d.f[file]); assertTrue("$n", c.allStools().single { it.id == gone.id }.deleted)
        }
    }

    @Test fun afterReinstallingTheBackupCopyCompletesACutFile() {
        val c = core(); val d = Mem(); repeat(3) { c.addStool(4, note = "n$it") }; sync(d, c); val full = d.f[file]!!
        for (n in listOf(0, 20, StoolCsv.STOOL_HEADER.length, StoolCsv.STOOL_HEADER.length + 1, full.length / 2, full.length - 1, full.length - 12)) {
            d.f[file] = full.take(n); d.f["$file.bak"] = full
            val fresh = core(); assertEquals("$n", emptyList<UiText>(), sync(d, fresh)); assertEquals("$n", c.allStools().toSet(), fresh.allStools().toSet()); assertEquals(full, d.f[file])
        }
    }

    @Test fun aCutRowNobodyKnowsIsNeitherTakenOverNorOverwritten() {
        val c = core(); c.addStool(4); val d = Mem(); sync(d, c); val other = core().also { it.addStool(6, note = "other") }; val row = StoolCsv.writeStools(other.allStools()).lines()[1]
        val text = d.f[file]!! + row.dropLast(4); d.f[file] = text; d.f.remove("$file.bak")
        assertEquals(listOf(R.string.csv_mirror_unreadable_lines), sync(d, c).map { it.res }); assertEquals(text, d.f[file]); assertEquals(1, c.allStools().size)
    }

    @Test fun aFullStorageLeavesTheOldContentInTheCopy() {
        val c = core(); c.addStool(4); val d = Mem(); sync(d, c); val old = d.f[file]!!; c.addStool(5)
        d.corruptWriteOf = file; assertEquals(1, sync(d, c).size); assertEquals(old, d.f["$file.bak"])
        d.corruptWriteOf = null; assertTrue(sync(d, c).isEmpty()); assertEquals(StoolCsv.writeStools(c.allStools()), d.f[file])
    }

    @Test fun aMissingLineBreakAtTheEndIsNoDamage() {
        assertEquals(null, CsvMirrorFile.cutRow("id,a,b\n1,2,3")); assertEquals(null, CsvMirrorFile.cutRow("id,a,b\n1,2,3\n")); assertEquals("1,2", CsvMirrorFile.cutRow("id,a,b\n1,2"))
        assertEquals("1,2,", CsvMirrorFile.cutRow("id,a,b\n1,2,")); assertEquals("1,\"x\n", CsvMirrorFile.cutRow("id,a,b\n1,\"x\n"))
    }
}
