package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Result for one read source (photo or PDF with several pages). */
/** legacy: result of the old column parser (BefundParser) for comparison in the self-test, for one version. */
data class ReadSource(
    val uri: Uri,
    val mime: String,
    val pages: List<BefundPage>,
    val raw: List<RawPage> = emptyList(),
    val legacy: List<BefundPage> = emptyList(),
    val anchorComparison: List<BefundPage> = emptyList(),
    val paddleComparisonPages: List<BefundPage> = emptyList(),
    val paddleComparisonRaw: List<RawPage> = emptyList(),
    val pdfTextPages: Int = 0,
    val ocrPages: Int = 0,
    val ocrEngineLabel: String = "",
    /** Pages (0-based) read from the text layer of a PDF. */
    val digital: Set<Int> = emptySet(),
    /** Pages without a result table in a resumed draft, whose words are no longer available. */
    val skippedPages: List<Int> = emptyList(),
)


/**
 * Text recognition entirely on the device (without Internet permission):
 * 1. Digital PDFs first use the embedded text layer (`PdfTextExtractor`).
 * 2. Photos and scan/image PDFs use PaddleOCR PP-OCRv5 mobile latin.
 */
object BefundOcr {
    private const val PDF_WIDTH_PX = 2200

    /** Common checks after parsing: unit repair, cross-check, plausibility, specimen and recognition score. */
    fun finish(pages: List<BefundPage>, check: List<BefundPage>?, raw: List<RawPage>, digital: Set<Int>, matcher: ParamMatcher): List<BefundPage> =
        RowRepair.apply(pages.map { p -> p.copy(rows = p.rows.filterNot { EnglishLayout.isExplanation(it.name) }) }, matcher).let { if (check != null) ParserCrossCheck.annotate(it, check) else it }
            .let { PlausibilityCheck.annotate(it, matcher) }
            .mapIndexed { i, p -> raw.getOrNull(i)?.let { r -> MisreadRows.add(p, r, matcher, i + 1).let { it.copy(rows = RowContext.annotate(it.rows, r, i in digital)) } } ?: p }
    private const val PDF_MAX_HEIGHT_PX = 8000

    /** Bitmap size for a PDF page: [PDF_WIDTH_PX] wide, narrower for extremely long pages (memory). */
    internal fun pdfBitmapSize(width: Int, height: Int): Pair<Int, Int> {
        val w = width.coerceAtLeast(1); val h = height.coerceAtLeast(1)
        val scale = minOf(PDF_WIDTH_PX.toDouble() / w, PDF_MAX_HEIGHT_PX.toDouble() / h)
        return (w * scale).toInt().coerceAtLeast(1) to (h * scale).toInt().coerceAtLeast(1)
    }

    private const val PHOTO_MAX_SIDE = 4096   // camera photos with 4032 px stay at full size (at 3200, power-of-two sampling halved them to 2016 px)

    /** Default import path: PDF text layer or PaddleOCR latin + [ExperimentalRowAssociation.withLinePrimary]. */
    suspend fun read(
        context: Context,
        uris: List<Uri>,
        legacy: Boolean = false,
        forceAnchorParser: Boolean = false,
        usePaddle: Boolean = false,
        withAnchorComparison: Boolean = false,
        withPaddleComparison: Boolean = false,
        progress: (String) -> Unit,
    ): List<ReadSource> =
        withContext(Dispatchers.Default) {
            // PaddleOCR is the only bundled engine; a second one could be plugged in via FlavorOcr
            val paddleFirst = usePaddle || !FlavorOcr.HAS_MLKIT
            val paddleEngine = if (paddleFirst || withPaddleComparison) PaddleOcrEngine(context) else null
            var mlKitRecognizer: LatinOcr? = null
            fun getMlKit(): LatinOcr? = mlKitRecognizer ?: FlavorOcr.mlKit()?.also { mlKitRecognizer = it }

            fun asset(n: String) = context.assets.open(n).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val matcher = runCatching { ParamMatcher.load(MappingExtra.mappingCsv(context), asset("loinc.csv")) }.getOrNull()
            val anchor = matcher?.let { AnchorParser(it) }
            fun fix(p: List<BefundPage>) = if (matcher != null) RowRepair.apply(p, matcher) else p
            try {
                uris.mapIndexed { i, uri ->
                    val mime = context.contentResolver.getType(uri) ?: ""
                    progress(ParserText.of(ParserText.Msg.FILE_OF, i + 1, uris.size))
                    val isPdf = mime == "application/pdf" || uri.toString().lowercase().endsWith(".pdf")
                    val raws = ArrayList<RawPage>()
                    val pageWords = ArrayList<List<OcrWord>>()
                    val paddleCompRaws = ArrayList<RawPage>()
                    val paddleCompPages = ArrayList<BefundPage>()
                    var usedMlKitCount = 0
                    var usedPaddleCount = 0
                    var fallbackCount = 0

                    suspend fun recognizeBitmap(bmp: Bitmap, label: String): Pair<List<OcrWord>, RawPage> {
                        if (paddleFirst && paddleEngine != null) {
                            progress("PaddleOCR latin $label …")
                            val run = runCatching { paddleEngine.recognize(bmp) }
                            val res = run.getOrNull()
                            if (res != null && res.words.isNotEmpty()) {
                                usedPaddleCount++
                                return EnglishLayout.clean(res.words) to res.raw
                            }
                            // Without a second engine a failure must be shown, not look like a page without a report
                            run.exceptionOrNull()?.let { e ->
                                if (!FlavorOcr.HAS_MLKIT) throw java.io.IOException(
                                    if (e is OutOfMemoryError) ParserText.of(ParserText.Msg.OCR_MEMORY) else ParserText.of(ParserText.Msg.OCR_FAILED, label, e.message ?: e.javaClass.simpleName), e)
                            }
                            val mlKit = getMlKit() ?: return (res?.words ?: emptyList()) to
                                (res?.raw ?: RawPage(bmp.width, bmp.height, emptyList(), emptyList()))
                            fallbackCount++
                            progress("ML Kit Fallback $label …")
                            usedMlKitCount++
                            return mlKit.recognize(bmp)
                        }
                        val mlKit = getMlKit() ?: error(ParserText.of(ParserText.Msg.NO_OCR))
                        usedMlKitCount++
                        return mlKit.recognize(bmp)
                    }

                    fun runPaddleComp(bmp: Bitmap, label: String, seite: Int) {
                        if (!withPaddleComparison || paddleFirst || paddleEngine == null) return
                        progress(ParserText.of(ParserText.Msg.OCR_COMPARE, label))
                        val res = try {
                            paddleEngine.recognize(bmp)
                        } catch (e: Exception) {
                            val warn = ParserText.of(ParserText.Msg.OCR_FAILED, label, e.message ?: e.javaClass.simpleName)
                            paddleCompRaws += RawPage(bmp.width, bmp.height, emptyList(), emptyList())
                            paddleCompPages += BefundPage("", emptyList(), listOf(warn), kind = PageKind.KEIN_BEFUND)
                            return
                        }
                        paddleCompRaws += res.raw
                        val singleWords = listOf(res.words)
                        val pOld = BefundParser.parseDocument(singleWords, firstSeite = seite)
                        val pParsed = if (forceAnchorParser && anchor != null) {
                            BefundParser.withAnchor(pOld, singleWords, anchor, firstSeite = seite)
                        } else {
                            ExperimentalRowAssociation.withLinePrimary(pOld, singleWords, anchor, firstSeite = seite)
                        }
                        paddleCompPages += fix(pParsed).first()
                    }

                    var pdfTextPageCount = 0; val digital = HashSet<Int>()
                    var ocrPageCount = 0
                    val old = if (isPdf) {
                        val (parsedPdf, ptCount, ocCount) = readPdf(
                            context, uri, progress, raws, pageWords, digital,
                            needBitmapForTextPages = withPaddleComparison && !paddleFirst,
                            recognizeOcr = { bmp, p, total -> recognizeBitmap(bmp, ParserText.of(ParserText.Msg.PDF_PAGE, p + 1, total)) },
                            onBitmap = { bmp, p, total -> runPaddleComp(bmp, ParserText.of(ParserText.Msg.PDF_PAGE, p + 1, total), p + 1) },
                        )
                        pdfTextPageCount = ptCount
                        ocrPageCount = ocCount
                        parsedPdf
                    } else {
                        val bmp = loadBitmap(context, uri)
                        try {
                            val (ws, rp) = recognizeBitmap(bmp, ParserText.of(ParserText.Msg.FILE, i + 1))
                            raws += rp
                            pageWords += ws
                            ocrPageCount = 1
                            runPaddleComp(bmp, ParserText.of(ParserText.Msg.FILE, i + 1), 1)
                            BefundParser.parseDocument(pageWords)
                        } finally { bmp.recycle() }
                    }

                    // Default: LineParser with per-page AnchorParser fallback; Anchor can optionally be forced
                    val parsed = if (forceAnchorParser && anchor != null) {
                        BefundParser.withAnchor(old, pageWords, anchor)
                    } else {
                        ExperimentalRowAssociation.withLinePrimary(old, pageWords, anchor)
                    }
                    val pages = PortalParser.apply(parsed, pageWords, raws)
                    // Anchor on the same words: self-test comparison and cross-check during import (ParserCrossCheck)
                    val anchorRun = if (anchor != null && (withAnchorComparison || !forceAnchorParser)) {
                        runCatching { fix(PortalParser.apply(BefundParser.withAnchor(old, pageWords, anchor), pageWords, raws)) }.getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                    val anchorComp = if (withAnchorComparison) anchorRun else emptyList()
                    val fixedPages = if (matcher != null) finish(pages, anchorRun.takeIf { !forceAnchorParser }, raws, digital, matcher) else pages
                    val engineLabel = buildList {
                        if (pdfTextPageCount > 0) add("PDF-Text: $pdfTextPageCount")
                        if (usedMlKitCount > 0) add("ML Kit: $usedMlKitCount" + if (fallbackCount > 0) " " + ParserText.of(ParserText.Msg.OF_WHICH_FALLBACK, fallbackCount) else "")
                        if (usedPaddleCount > 0) add("PaddleOCR latin: $usedPaddleCount")
                    }.joinToString(", ")
                    ReadSource(
                        uri = uri,
                        mime = if (isPdf) "application/pdf" else mime,
                        pages = fixedPages,
                        raw = raws,
                        legacy = if (anchor != null && legacy) fix(old) else emptyList(),
                        anchorComparison = anchorComp,
                        paddleComparisonPages = paddleCompPages,
                        paddleComparisonRaw = paddleCompRaws,
                        pdfTextPages = pdfTextPageCount,
                        ocrPages = ocrPageCount,
                        ocrEngineLabel = engineLabel,
                        digital = digital,
                    )
                }
            } finally {
                mlKitRecognizer?.close()
                paddleEngine?.close()
            }
        }

    private suspend fun readPdf(
        context: Context, uri: Uri,
        progress: (String) -> Unit,
        raws: MutableList<RawPage>, wordsOut: MutableList<List<OcrWord>>, digital: MutableSet<Int>,
        needBitmapForTextPages: Boolean = false,
        recognizeOcr: suspend (Bitmap, Int, Int) -> Pair<List<OcrWord>, RawPage>,
        onBitmap: suspend (Bitmap, Int, Int) -> Unit = { _, _, _ -> },
    ): Triple<List<BefundPage>, Int, Int> {
        var pdfTextCount = 0
        var ocrCount = 0
        val pdfDoc = PdfTextExtractor.openDocument(context, uri)
        try {
            val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: error(ParserText.of(ParserText.Msg.PDF_UNREADABLE))
            pfd.use {
                PdfRenderer(it).use { renderer ->
                    val perPage = (0 until renderer.pageCount).map { p ->
                        val pdfPage = pdfDoc?.let { doc ->
                            runCatching { PdfTextExtractor.extractPage(context, doc, p, PDF_WIDTH_PX) }.getOrNull()
                        }
                        if (pdfPage != null && PdfWordAssembler.hasUsableTextLayer(pdfPage.words)) {
                            progress(ParserText.of(ParserText.Msg.TEXT_LAYER, ParserText.of(ParserText.Msg.PDF_PAGE, p + 1, renderer.pageCount)))
                            pdfTextCount++; digital += p
                            raws += pdfPage.raw
                            if (needBitmapForTextPages) {
                                renderer.openPage(p).use { page ->
                                    val (bw, bh) = pdfBitmapSize(page.width, page.height)
                                    val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                                    bmp.eraseColor(Color.WHITE)
                                    try {
                                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        onBitmap(bmp, p, renderer.pageCount)
                                    } finally { bmp.recycle() }
                                }
                            }
                            EnglishLayout.clean(pdfPage.words)
                        } else {
                            progress(ParserText.of(ParserText.Msg.PDF_PAGE, p + 1, renderer.pageCount) + " (OCR) …")
                            ocrCount++
                            renderer.openPage(p).use { page ->
                                val (bw, bh) = pdfBitmapSize(page.width, page.height)
                                val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                try {
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    val (ws, rp) = recognizeOcr(bmp, p, renderer.pageCount)
                                    raws += rp
                                    onBitmap(bmp, p, renderer.pageCount)
                                    ws
                                } finally { bmp.recycle() }
                            }
                        }
                    }
                    wordsOut += perPage
                    return Triple(BefundParser.parseDocument(perPage), pdfTextCount, ocrCount)
                }
            }
        } finally {
            runCatching { pdfDoc?.close() }
        }
    }

    /** Load a photo downscaled and with EXIF rotation (full camera resolution would exceed memory). */
    internal fun loadBitmap(context: Context, uri: Uri): Bitmap {
        val src = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > PHOTO_MAX_SIDE) decoder.setTargetSampleSize(((longest + PHOTO_MAX_SIDE - 1) / PHOTO_MAX_SIDE))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
}
