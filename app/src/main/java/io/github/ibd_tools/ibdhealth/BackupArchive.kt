package io.github.ibd_tools.ibdhealth

import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Zip of [Backup] plus entries under [EXTRA]: therapies, stored documents and their files. [Backup.decode] ignores these, so the
 * core format stays the same. Pure (no Android).
 */
object BackupArchive {
    const val EXTRA = "x/"
    const val THERAPIES = EXTRA + "therapies.json"
    const val DOCUMENTS = EXTRA + "documents.json"
    const val FILES = EXTRA + "files/"
    /** One entry per [ExtraList], named after its file. */
    const val LISTS = EXTRA + "lists/"
    /** Names of the parts that could not be read when the backup was made, one per line. */
    const val GAPS = EXTRA + "gaps.txt"
    private const val MAX_CORE = 256L * 1024 * 1024
    /** [Backup.decode] refuses larger ones anyway. */
    private const val MAX_CORE_ENTRY = 64L * 1024 * 1024
    private const val MAX_JSON = 16L * 1024 * 1024
    /** All [LISTS] together; they are kept in memory. */
    private const val MAX_LISTS = 32L * 1024 * 1024
    private const val MAX_GAPS = 64L * 1024
    /** Far more than stored reports have: one file per scanned page. */
    const val MAX_ENTRIES = 50_000
    /**
     * Unpacked size of everything: this much is always allowed, beyond it only [MAX_RATIO] times what was read. PDFs and photos hardly
     * shrink when packed, so a real backup may have any size, while a small file cannot keep the device busy for hours.
     */
    const val FREE_TOTAL = 1024L * 1024 * 1024
    private const val MAX_RATIO = 20
    /** Largest document file, when storing it as well as in a backup: what can be stored can also be restored. */
    const val MAX_FILE = 512L * 1024 * 1024

    class FileEntry(val name: String, val open: () -> InputStream)
    class Content(val core: ByteArray, val therapies: String?, val documents: String?, /** Name → unpacked size. */ val sizes: Map<String, Long>, val gaps: List<String> = emptyList(),
                  val lists: Map<String, String> = emptyMap()) {
        val files get() = sizes.keys
    }

    /** Passes on at most [max] bytes of one zip entry, so that a small prepared file cannot fill the storage. */
    private class Limited(s: InputStream, private val max: Long) : FilterInputStream(s) {
        var count = 0L; private set
        private fun add(n: Int) { count += n; if (count > max) throw Backup.BackupException(Backup.Reason.DAMAGED, "too large") }
        override fun read(): Int = super.read().also { if (it >= 0) add(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) add(it) }
        override fun close() {}   // the zip goes on
    }

    private class Counting(s: InputStream) : FilterInputStream(s) {
        var count = 0L; private set
        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
    }

    /** The unpacked zip, counted over all entries, also those that are skipped. */
    private class Unpacked(private val raw: Counting, private val free: Long) : ZipInputStream(raw) {
        private var total = 0L; private var entries = 0
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
            if (it > 0) { total += it; if (total > free + MAX_RATIO * raw.count) throw Backup.BackupException(Backup.Reason.DAMAGED, "too large") }
        }
        override fun getNextEntry(): ZipEntry? = super.getNextEntry()?.also { if (++entries > MAX_ENTRIES) throw Backup.BackupException(Backup.Reason.DAMAGED, "too many entries") }
    }

    /** Space needed for the [wanted] files that are not there yet. */
    fun bytesToWrite(sizes: Map<String, Long>, wanted: Set<String>, exists: (String) -> Boolean): Long =
        sizes.entries.sumOf { (n, s) -> if (n in wanted && !exists(n)) s else 0L }

    /** Writes and closes [out]. If reading a file fails, [out] is not closed: then the end is missing and the file counts as damaged, not as complete. */
    fun write(out: OutputStream, core: ByteArray, therapies: String, documents: String, files: List<FileEntry>, gaps: List<String> = emptyList(), lists: Map<String, String> = emptyMap()) {
        ZipOutputStream(out).let { z ->
            ZipInputStream(core.inputStream()).use { i -> while (true) { val e = i.nextEntry ?: break; z.putNextEntry(ZipEntry(e.name)); i.copyTo(z); z.closeEntry() } }
            fun text(n: String, t: String) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            text(THERAPIES, therapies); text(DOCUMENTS, documents); if (gaps.isNotEmpty()) text(GAPS, gaps.joinToString("\n"))
            for ((n, t) in lists) text(LISTS + n, t)
            for (f in files) { z.putNextEntry(ZipEntry(FILES + f.name)); f.open().use { it.copyTo(z) }; z.closeEntry() }
            z.close()
        }
    }

    /**
     * Reads [input] to its very end (so that a missing last part is noticed). [onFile] gets each document file; file names that this
     * app would not have created are skipped, so that no path outside the target folder can be addressed. Throws if a file is larger than [maxFile].
     * Only the lists named in [known] are kept (null = all); others come from a newer version of the app.
     */
    fun read(input: InputStream, maxFile: Long = MAX_FILE, known: Set<String>? = null, freeTotal: Long = FREE_TOTAL, onFile: (String, InputStream) -> Unit = { _, _ -> }): Content {
        val core = ByteArrayOutputStream(); var therapies: String? = null; var documents: String? = null
        val sizes = LinkedHashMap<String, Long>(); var gaps = emptyList<String>(); val lists = HashMap<String, String>()
        ZipOutputStream(core).use { z ->
            val zin = Unpacked(Counting(input), freeTotal)
            var any = false; var coreSize = 0L; var listSize = 0L
            while (true) {
                val e = zin.nextEntry ?: break
                if (e.isDirectory) continue
                any = true
                when {
                    e.name == THERAPIES -> therapies = String(limited(zin, MAX_JSON), Charsets.UTF_8)
                    e.name == DOCUMENTS -> documents = String(limited(zin, MAX_JSON), Charsets.UTF_8)
                    e.name == GAPS -> gaps = String(limited(zin, MAX_GAPS), Charsets.UTF_8).lines().filter { it.isNotBlank() }
                    e.name.startsWith(FILES) -> e.name.removePrefix(FILES).let { n -> if (DocumentFiles.valid(n)) { val l = Limited(zin, maxFile); onFile(n, l); l.copyTo(OutputStream.nullOutputStream()); sizes[n] = l.count } }
                    e.name.startsWith(LISTS) -> e.name.removePrefix(LISTS).let { n -> if (known == null || n in known) { val b = limited(zin, minOf(MAX_JSON, MAX_LISTS - listSize)); listSize += b.size; lists[n] = String(b, Charsets.UTF_8) } }
                    e.name.startsWith(EXTRA) -> {}
                    // Passed on in pieces: only the packed form stays in memory
                    else -> { val l = Limited(zin, minOf(MAX_CORE_ENTRY, MAX_CORE - coreSize)); z.putNextEntry(ZipEntry(e.name)); l.copyTo(z); z.closeEntry(); coreSize += l.count }
                }
            }
            if (!any) throw Backup.BackupException(Backup.Reason.NOT_A_BACKUP)
            val rest = ByteArray(8192); while (input.read(rest) >= 0) Unit
        }
        return Content(core.toByteArray(), therapies, documents, sizes, gaps, lists)
    }

    private fun limited(s: InputStream, max: Long): ByteArray {
        val out = ByteArrayOutputStream(); val buf = ByteArray(16384)
        while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > max) throw Backup.BackupException(Backup.Reason.DAMAGED, "too large") }
        return out.toByteArray()
    }
}
