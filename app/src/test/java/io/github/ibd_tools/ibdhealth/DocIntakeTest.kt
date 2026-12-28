package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Taking in documents, with invented files. */
class DocIntakeTest {
    private fun bytes(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private fun refused(block: () -> Unit) = assertThrows(DocIntake.Refused::class.java, block).text.res

    @Test fun contentDecidesOnTheType() {
        assertEquals("pdf", DocIntake.type(bytes("%PDF-1.7\n")))
        assertEquals("pdf", DocIntake.type(bytes("\u00EF\u00BB\u00BF%PDF-1.4")))
        assertEquals("jpg", DocIntake.type(bytes("\u00FF\u00D8\u00FF\u00E0..JFIF")))
        assertEquals("png", DocIntake.type(bytes("\u0089PNG\r\n\u001A\n...")))
        assertEquals("webp", DocIntake.type(bytes("RIFF1234WEBPVP8 ")))
        assertNull(DocIntake.type(bytes("RIFF1234WAVE"))); assertNull(DocIntake.type(bytes("PK\u0003\u0004"))); assertNull(DocIntake.type(ByteArray(0)))
    }

    @Test fun emptyAndTooLargeFilesAreRefused() {
        fun copy(n: Int, max: Long) = ByteArrayOutputStream().also { DocIntake.copy(ByteArrayInputStream(ByteArray(n)), it, max) }.size()
        assertEquals(100_000, copy(100_000, 100_000))
        assertEquals(R.string.doc_damaged, refused { copy(0, 10) })
        assertEquals(R.string.doc_too_large, refused { copy(100_001, 100_000) })
    }

    @Test fun nothingStaysBehindWhenSavingFails() {
        val d = Files.createTempDirectory("intake").toFile()
        try {
            val a = File(d, "a.pdf").apply { writeText("eins") }; val empty = File(d, "b.jpg").apply { writeText("") }; val out = File(d, "berichte")
            assertThrows(IOException::class.java) { DocIntake.store(listOf(a, a), out) { assertEquals(2, out.list()!!.size); throw IOException("voll") } }
            assertEquals(0, out.list()!!.size)
            assertEquals(R.string.doc_damaged, refused { DocIntake.store(listOf(a, empty), out) { throw AssertionError("saved") } })
            assertEquals(R.string.doc_damaged, refused { DocIntake.store(listOf(File(d, "weg.pdf")), out) {} })
            assertEquals(0, out.list()!!.size)
            var names = emptyList<String>()
            DocIntake.store(listOf(a), out) { names = it }
            assertEquals(names, out.list()!!.toList()); assertEquals("eins", File(out, names.single()).readText()); assertEquals(true, DocumentFiles.valid(names.single()))
        } finally { d.deleteRecursively() }
    }

    @Test fun entryThatCouldNotBeSavedIsForgotten() {
        var full = false; val m = HashMap<String, String>()
        val io = object : StoolIo { override fun read(name: String) = m[name]; override fun write(name: String, text: String) { if (full) throw IOException("voll"); m[name] = text } }
        val c = DocEntry.core(io) { 1000L }
        fun e(id: String) = DocEntry(id, java.time.LocalDate.of(2030, 1, 5), DocCategory.MRI, "", "", emptyList(), 0)
        assertEquals(true, c.putOrForget(e("a"))); full = true
        assertEquals(false, c.putOrForget(e("b"))); assertEquals(R.string.stool_core_write_error, c.lastError!!.res)
        assertEquals(listOf("a"), c.all().map { it.id }); full = false
        assertEquals(true, c.putOrForget(e("c"))); assertEquals(listOf("a", "c"), DocEntry.core(io).all().map { it.id })
    }

    @Test fun largeImagesAreReducedAndAbsurdOnesRefused() {
        assertEquals(1, DocIntake.sample(4032, 3024, 4096)); assertEquals(2, DocIntake.sample(8064, 6048, 4096)); assertEquals(4, DocIntake.sample(100, 4096, 1024))
        assertEquals(R.string.doc_too_many_pixels, refused { DocIntake.sample(20_000, 20_000, 4096) })
        assertEquals(R.string.doc_too_many_pixels, refused { DocIntake.sample(Int.MAX_VALUE, Int.MAX_VALUE, 4096) })
    }

    @Test fun sharedAddressesNeverPointIntoTheApp() {
        fun f(scheme: String?, authority: String?) = DocIntake.foreign(scheme, authority, "org.example.app")
        assertEquals(true, f("content", "com.example.mail.provider")); assertEquals(true, f("content", "10@com.example.mail.provider"))
        for (a in listOf("org.example.app.fileprovider", "0@org.example.app.fileprovider", "org.example.app", "", null)) assertEquals(a, false, f("content", a))
        for (s in listOf("file", "http", "android.resource", null)) assertEquals(s, false, f(s, "com.example.mail.provider"))
    }
}
