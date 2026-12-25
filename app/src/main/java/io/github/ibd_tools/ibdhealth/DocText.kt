package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Reads the text of stored reports on the device: text layer of a PDF if there is one, otherwise text recognition. */
object DocText {
    /** Enough for a few hundred pages; keeps the list and the backup small. */
    private const val MAX_CHARS = 400_000
    private const val MAX_TRIES = 2
    private val lock = Mutex()   // one recognition at a time (memory)

    /** Text of all pages; [onPage] gets the text so far after each page. Throws if a file cannot be read. */
    suspend fun read(ctx: Context, uris: List<Uri>, onPage: suspend (String) -> Unit = {}): String = lock.withLock { withContext(Dispatchers.Default) {
        val out = StringBuilder(); val engine = lazy { PaddleOcrEngine(ctx) }
        suspend fun page(words: List<OcrWord>) {
            currentCoroutineContext().ensureActive()
            if (out.isNotEmpty()) out.append("\n\n")
            out.append(DocSuggest.lines(words)); onPage(out.toString())
        }
        try {
            for (u in uris) {
                val mime = if (u.scheme == "file") DocumentFiles.mime(u.lastPathSegment.orEmpty()) else ctx.contentResolver.getType(u)
                if (mime == "application/pdf") readPdf(ctx, u, { engine.value }) { if (out.length < MAX_CHARS) { page(it); true } else false }
                else if (out.length < MAX_CHARS) { val b = BefundOcr.loadBitmap(ctx, u); try { page(engine.value.recognize(b).words) } finally { b.recycle() } }
            }
        } finally { if (engine.isInitialized()) engine.value.close() }
        out.toString().take(MAX_CHARS)
    } }

    private suspend fun readPdf(ctx: Context, u: Uri, engine: () -> PaddleOcrEngine, onPage: suspend (List<OcrWord>) -> Boolean) {
        val doc = PdfTextExtractor.openDocument(ctx, u)
        try {
            (ctx.contentResolver.openFileDescriptor(u, "r") ?: throw IOException("open")).use { fd -> PdfRenderer(fd).use { r ->
                for (p in 0 until r.pageCount) {
                    val layer = doc?.let { runCatching { PdfTextExtractor.extractPage(ctx, it, p).words }.getOrNull() }?.takeIf(PdfWordAssembler::hasUsableTextLayer)
                    val words = layer ?: r.openPage(p).use { page ->
                        val (w, h) = BefundOcr.pdfBitmapSize(page.width, page.height)
                        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try { b.eraseColor(Color.WHITE); page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); engine().recognize(b).words } finally { b.recycle() }
                    }
                    if (!onPage(words)) break
                }
            } }
        } finally { runCatching { doc?.close() } }
    }

    /** Reads all stored reports whose text is not known yet, one after the other, until done or cancelled. */
    suspend fun catchUp(ctx: Context) {
        while (true) {
            val e = DocRepo.entries.firstOrNull { it.text == null } ?: return
            val text = if (!mayTry(ctx, e.id)) "" else try {
                read(ctx, e.files.map { Uri.fromFile(File(DocumentFiles.dir(ctx), it)) })
            } catch (x: CancellationException) { triedBefore(ctx, null); throw x }
            catch (x: Exception) { Log.w("DocText", "not readable: ${x.javaClass.simpleName}"); continue }
            catch (x: OutOfMemoryError) { Log.w("DocText", "not enough memory"); continue }
            triedBefore(ctx, null)
            if (!DocRepo.setText(ctx, e.id, text)) return
        }
    }

    /** A report that makes the reading fail or the app crash is given up after [MAX_TRIES] attempts; its title and note can still be searched. */
    private fun mayTry(ctx: Context, id: String): Boolean {
        val n = file(ctx).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }?.split(' ')?.takeIf { it[0] == id }?.getOrNull(1)?.toIntOrNull() ?: 0
        if (n >= MAX_TRIES) return false
        triedBefore(ctx, "$id ${n + 1}"); return true
    }
    private fun triedBefore(ctx: Context, state: String?) { runCatching { if (state == null) file(ctx).delete() else file(ctx).writeText(state) } }
    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, "doctext-attempt")
}
