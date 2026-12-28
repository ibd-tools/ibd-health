package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Takes in documents for the reports: a copy in the cache is checked before the form opens, so that nothing is stored that cannot
 * be shown later. Type, size and name given by the other app are only claims, the content decides.
 */
object DocIntake {
    /** Above any phone camera; a small file can claim far more and would take minutes to read. */
    const val MAX_PIXELS = 250_000_000L
    /** Converted images are stored with at most this many pixels per side, as many as text recognition uses. */
    private const val MAX_SIDE = 4096
    /** Enough to tell whether an image can be read at all. */
    private const val CHECK_SIDE = 1024
    /** Why a file is not taken, in words for the user. */
    class Refused(val text: UiText, private val file: String? = null) : IOException("refused") {
        fun named(name: String?) = Refused(text, name)
        fun say(ctx: Context) = listOfNotNull(file, text.resolve(ctx)).joinToString(": ")
    }
    private fun damaged() = Refused(UiText(R.string.doc_damaged))

    /** File extension by content, or null for anything else (other image formats are converted). */
    fun type(head: ByteArray): String? {
        val s = String(head, Charsets.ISO_8859_1)
        return when {
            s.startsWith("\u00FF\u00D8\u00FF") -> "jpg"
            s.startsWith("\u0089PNG\r\n\u001A\n") -> "png"
            s.startsWith("RIFF") && s.startsWith("WEBP", 8) -> "webp"
            "%PDF-" in s -> "pdf"   // some programs write a few bytes before it
            else -> null
        }
    }

    /** Copies at most [max] bytes; nothing at all or more than that is refused. */
    fun copy(i: InputStream, o: OutputStream, max: Long = BackupArchive.MAX_FILE) {
        val buf = ByteArray(65536); var size = 0L
        while (true) {
            val n = i.read(buf); if (n < 0) break
            size += n; if (size > max) throw Refused(UiText(R.string.doc_too_large, max shr 20))
            o.write(buf, 0, n)
        }
        if (size == 0L) throw damaged()
    }

    /** Copies [files] into [dir] under new names and lets [commit] save the entry; if anything fails, no file stays behind. */
    fun store(files: List<File>, dir: File, commit: (List<String>) -> Unit) {
        val names = ArrayList<String>()
        try {
            dir.mkdirs()
            for (f in files) {
                val n = DocumentFiles.newName(f.extension); names += n
                if (!f.isFile) throw damaged()
                f.inputStream().use { i -> File(dir, n).outputStream().use { copy(i, it) } }
            }
            commit(names)
        } catch (e: Throwable) { names.forEach { File(dir, it).delete() }; throw e }
    }

    /**
     * Whether another app may hand over this address. The app reads it with its own rights: a file path or its own provider could
     * point into the app's private data.
     */
    fun foreign(scheme: String?, authority: String?, packageName: String): Boolean {
        val a = authority?.substringAfterLast('@') ?: return false   // user@authority on devices with several users
        return scheme == "content" && a.isNotEmpty() && a != packageName && !a.startsWith("$packageName.")
    }

    /** Addresses of the documents in a share from another app. */
    fun shared(i: Intent): List<Uri> = when (i.action) {
        Intent.ACTION_SEND -> runCatching { listOfNotNull(i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)) }
        Intent.ACTION_SEND_MULTIPLE -> runCatching { i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull() }
        else -> null
    }?.getOrNull().orEmpty().distinct()

    /** Checked copies of [uris] in the cache, all or none. Blocking. */
    fun receive(ctx: Context, uris: List<Uri>): List<Uri> {
        val dir = File(ctx.cacheDir, CaptureCache.INCOMING).apply { mkdirs() }; val done = ArrayList<File>()
        try {
            for (u in uris) try { done += take(ctx, u, dir) } catch (e: Refused) { throw if (uris.size == 1) e else e.named(name(ctx, u)) }
        } catch (e: Throwable) { done.forEach { it.delete() }; throw e }
        return done.map(Uri::fromFile)
    }

    private fun take(ctx: Context, u: Uri, dir: File): File {
        if (!foreign(u.scheme, u.authority, ctx.packageName)) throw Refused(UiText(R.string.doc_bad_type))
        val raw = File(dir, "${UUID.randomUUID()}.tmp")
        try {
            (ctx.contentResolver.openInputStream(u) ?: throw IOException("open")).use { i -> raw.outputStream().use { copy(i, it) } }
            val ext = type(raw.inputStream().use { it.readNBytes(1024) })
            val f = File(dir, DocumentFiles.newName(ext ?: "jpg"))
            try {
                when (ext) {
                    "pdf" -> checkPdf(raw)
                    null -> convert(raw, f, ctx.contentResolver.getType(u))
                    else -> decode(raw, CHECK_SIDE).recycle()
                }
                if (ext != null && !raw.renameTo(f)) throw IOException("rename")
            } catch (e: Throwable) { f.delete(); throw e }
            return f
        } finally { raw.delete() }
    }

    /** Divisor that brings an image down to [side] pixels before it is held in memory; too many pixels are refused. */
    fun sample(w: Int, h: Int, side: Int): Int {
        if (w.toLong() * h > MAX_PIXELS) throw Refused(UiText(R.string.doc_too_many_pixels, (MAX_PIXELS / 1_000_000).toInt()))
        return maxOf(1, (maxOf(w, h) + side - 1) / side)
    }

    private fun checkPdf(f: File) {
        val pages = try { ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } } }
            catch (_: SecurityException) { throw Refused(UiText(R.string.doc_password)) }
            catch (_: Exception) { 0 }
        if (pages < 1) throw damaged()
    }

    /** Other image formats (e.g. HEIC) become JPEG, so that they can be shown and shared everywhere. */
    private fun convert(from: File, to: File, claimed: String?) {
        val b = try { decode(from, MAX_SIDE) } catch (e: Refused) {
            throw if (e.text.res != R.string.doc_damaged || claimed?.startsWith("image/") == true || claimed == "application/pdf") e else Refused(UiText(R.string.doc_bad_type))
        }
        try { to.outputStream().use { if (!b.compress(Bitmap.CompressFormat.JPEG, 92, it)) throw IOException("JPEG") } } finally { b.recycle() }
    }

    private fun decode(f: File, side: Int): Bitmap = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
            d.setTargetSampleSize(sample(info.size.width, info.size.height, side)); d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (e: Refused) { throw e } catch (_: Exception) { throw damaged() } catch (_: OutOfMemoryError) { throw damaged() }

    /** Only to be shown when one of several files is refused; never used as a path. */
    private fun name(ctx: Context, u: Uri): String? = runCatching {
        ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.filter { !it.isISOControl() }?.take(60)
}
