package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AtomicFileIoTest {
    private fun tmpDir(): File = java.nio.file.Files.createTempDirectory("atomic").toFile().also { it.deleteOnExit() }

    @Test fun writesReplacesAndLeavesNoTmp() {
        val d = tmpDir(); val io = AtomicFileIo(d)
        assertNull(io.read("a.json"))
        io.write("a.json", "eins äöü"); assertEquals("eins äöü", io.read("a.json"))
        io.write("a.json", "zwei"); assertEquals("zwei", io.read("a.json"))
        assertFalse(File(d, "a.json.tmp").exists())
        assertEquals(listOf("a.json"), d.list()!!.toList())
    }

    @Test fun failedWriteKeepsOldContent() {
        val d = tmpDir(); val io = AtomicFileIo(d)
        io.write("a.json", "alt")
        File(d, "a.json.tmp").mkdir()                     // tmp path blocked (directory) -> writing fails
        var failed = false
        try { io.write("a.json", "neu") } catch (e: Exception) { failed = true }
        assertTrue(failed)
        assertEquals("alt", io.read("a.json"))
    }

    @Test fun unreadableThrowsInsteadOfNull() {
        val d = tmpDir(); File(d, "dir.json").mkdir()
        var threw = false
        try { AtomicFileIo(d).read("dir.json") } catch (e: Exception) { threw = true }
        assertTrue(threw)
    }
}
