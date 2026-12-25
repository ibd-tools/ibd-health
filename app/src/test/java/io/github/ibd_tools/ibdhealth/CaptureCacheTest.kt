package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CaptureCacheTest {
    private val dir = "/data/user/0/app/cache/fotos"
    private fun own(scheme: String?, authority: String?, path: String?) = CaptureCache.ownPhotoName(scheme, authority, path, dir, "app")

    @Test fun onlyPhotosTakenByTheAppAreRecognised() {
        assertEquals("scan_1.jpg", own("file", null, "$dir/scan_1.jpg"))
        assertEquals("befund_1.jpg", own("content", "app.fileprovider", "/fotos/befund_1.jpg"))
        assertNull(own("content", "com.android.providers.media.documents", "/fotos/befund_1.jpg"))
        assertNull(own("file", null, "/sdcard/DCIM/scan_1.jpg"))
        assertNull(own("file", null, "$dir/.."))
        assertNull(own("file", null, "$dir/../databases/x.db"))
        assertNull(own("content", "app.fileprovider", "/debug/ocr.zip"))
        assertNull(own(null, null, null))
    }

    @Test fun staleKeepsRecentFiles() {
        val d = Files.createTempDirectory("captures").toFile()
        try {
            val now = 1_900_000_000_000L
            val old = File(d, "old.jpg").apply { writeText("x"); setLastModified(now - CaptureCache.MAX_AGE_MS - 1000) }
            File(d, "new.jpg").apply { writeText("x"); setLastModified(now - 1000) }
            assertEquals(listOf(old), CaptureCache.stale(d, now))
            assertTrue(CaptureCache.stale(File(d, "missing"), now).isEmpty())
        } finally { d.deleteRecursively() }
    }

    @Test fun pdfBitmapIsBounded() {
        assertEquals(2200 to 842 * 2200 / 595, BefundOcr.pdfBitmapSize(595, 842))
        val (w, h) = BefundOcr.pdfBitmapSize(10, 14400)
        assertTrue(w in 1..2200 && h <= 8000)
        assertEquals(2200, BefundOcr.pdfBitmapSize(0, 0).first)
    }
}
