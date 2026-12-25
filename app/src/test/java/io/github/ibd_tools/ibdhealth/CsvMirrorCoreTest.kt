package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvMirrorCoreTest {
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
}
