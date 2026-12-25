package io.github.ibd_tools.ibdhealth

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import io.github.ibd_tools.ibdhealth.R
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Own document scanner (CameraX, no Google Play Services, no network permissions): live preview with a frame around the detected sheet,
 * automatic triggering once the sheet is steady and sharp, straightening of the page (perspective) before saving.
 * Multiple pages possible; „Fertig“ returns all captures. The shutter can always be used manually.
 */
@Composable
fun ScannerScreen(onDone: (List<Uri>) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    if (!granted) {
        BackHandler(onBack = onCancel)
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.scanner_permission_info), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 16.dp)) {
                Button({ ask.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.scanner_allow_camera)) }
                OutlinedButton(onCancel) { Text(stringResource(R.string.scanner_cancel)) }
            }
        }
        return
    }
    CameraBody(onDone, onCancel)
}

private fun warp(src: Bitmap, q: Quad): Bitmap? {
    val w = src.width.toFloat(); val h = src.height.toFloat()
    // sheet completely in the image? Otherwise do not dewarp (cut-off corners would give a wrong aspect ratio)
    if ((0..3).any { q.x[it] < 0.02f || q.x[it] > 0.98f || q.y[it] < 0.02f || q.y[it] > 0.98f } || q.area < 0.25f) return null
    val cx = q.x.average().toFloat(); val cy = q.y.average().toFloat()
    val px = FloatArray(4) { ((q.x[it] + (q.x[it] - cx) * 0.02f).coerceIn(0f, 1f)) * w }     // 2 % margin outwards
    val py = FloatArray(4) { ((q.y[it] + (q.y[it] - cy) * 0.02f).coerceIn(0f, 1f)) * h }
    fun d(a: Int, b: Int) = hypot(px[a] - px[b], py[a] - py[b])
    var ow = max(d(0, 1), d(3, 2)); var oh = max(d(0, 3), d(1, 2))
    val k = min(1f, 4096f / max(ow, oh)); ow *= k; oh *= k
    if (ow < 200 || oh < 200) return null
    val m = Matrix()
    val ok = m.setPolyToPoly(floatArrayOf(px[0], py[0], px[1], py[1], px[2], py[2], px[3], py[3]), 0,
        floatArrayOf(0f, 0f, ow, 0f, ow, oh, 0f, oh), 0, 4)
    if (!ok) return null
    val out = Bitmap.createBitmap(ow.toInt(), oh.toInt(), Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
    return out
}

@Composable
private fun CameraBody(onDone: (List<Uri>) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val pages = remember { mutableStateListOf<Uri>() }
    var quad by remember { mutableStateOf<Quad?>(null) }
    var message by remember { mutableStateOf(ctx.getString(R.string.scanner_camera_starting)) }
    var ready by remember { mutableStateOf(false) }
    var aspect by remember { mutableStateOf(3f / 4f) }
    var auto by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    val state = remember { object { var lastQuad: Quad? = null; var capturedQuad: Quad? = null; var rearm = true; @Volatile var autoOn = true; @Volatile var busy = false; var handedOver = false; var closed = false } }
    state.autoOn = auto
    val imageCapture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()).build()
    }
    val exec = remember { Executors.newSingleThreadExecutor() }
    val autoCapture = remember { AutoCapture() }
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FIT_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }

    var askLeave by remember { mutableStateOf(false) }
    fun leave() { if (pages.isEmpty() && !busy) onCancel() else askLeave = true }
    BackHandler { leave() }
    if (askLeave) AlertDialog(
        onDismissRequest = { askLeave = false },
        title = { Text(stringResource(R.string.scanner_discard_title)) },
        text = { Text(pluralStringResource(R.plurals.scanner_discard_text, pages.size, pages.size)) },
        confirmButton = { TextButton({ askLeave = false; CaptureCache.delete(ctx, pages.toList()); onCancel() }) { Text(stringResource(R.string.scanner_discard)) } },
        dismissButton = { TextButton({ askLeave = false }) { Text(stringResource(R.string.scanner_keep)) } },
    )

    fun capture() {
        if (state.busy) return
        state.busy = true; busy = true
        val q = state.lastQuad
        imageCapture.takePicture(exec, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    var bmp = image.toBitmap()
                    val rot = image.imageInfo.rotationDegrees
                    if (rot != 0) {
                        val m = Matrix().apply { postRotate(rot.toFloat()) }
                        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                    }
                    val flat = q?.let { runCatching { warp(bmp, it) }.getOrNull() }
                    val out = flat ?: bmp
                    val dir = File(ctx.cacheDir, "fotos").apply { mkdirs() }
                    val f = File(dir, "scan_${System.currentTimeMillis()}.jpg")
                    f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                    val uri = Uri.fromFile(f)
                    state.capturedQuad = q; state.rearm = false
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (state.closed) { f.delete(); return@post }   // left while the picture was being taken
                        pages.add(uri); message = ctx.getString(R.string.scanner_page_saved, pages.size)
                    }
                } catch (e: Exception) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post { message = ctx.getString(R.string.scanner_capture_failed, e.message) }
                } finally {
                    image.close(); autoCapture.reset(System.currentTimeMillis(), 2500)
                    state.busy = false
                    android.os.Handler(android.os.Looper.getMainLooper()).post { busy = false }
                }
            }
            override fun onError(e: ImageCaptureException) {
                state.busy = false
                android.os.Handler(android.os.Looper.getMainLooper()).post { busy = false; message = ctx.getString(R.string.scanner_capture_failed, e.message) }
            }
        })
    }

    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(ctx)
        val main = ContextCompat.getMainExecutor(ctx)
        future.addListener({
            val provider = future.get()
            val rs = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
            val preview = Preview.Builder().setResolutionSelector(rs).build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder().setResolutionSelector(rs)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(exec) { img ->
                try {
                    val plane = img.planes[0]
                    val buf = plane.buffer; val bytes = ByteArray(buf.remaining()); buf.get(bytes)
                    val rot = img.imageInfo.rotationDegrees
                    val q = DocDetect.findQuad(bytes, img.width, img.height, plane.rowStride, rot)
                    val sharp = DocDetect.sharpness(bytes, img.width, img.height, plane.rowStride)
                    val now = System.currentTimeMillis()
                    // after a capture, only trigger again once the sheet has been removed or clearly moved
                    if (!state.rearm) { val c = state.capturedQuad; if (q == null || c == null || q.maxShift(c) > 0.08f) state.rearm = true }
                    val r = autoCapture.feed(now, q, sharp)
                    state.lastQuad = q
                    val uw = if (rot % 180 == 0) img.width else img.height; val uh = if (rot % 180 == 0) img.height else img.width
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        quad = q; ready = r.ready; aspect = uw.toFloat() / uh
                        message = if (!state.rearm && q != null) ctx.getString(R.string.scanner_next_page) else r.message
                    }
                    if (r.capture && state.autoOn && state.rearm && !state.busy) { android.os.Handler(android.os.Looper.getMainLooper()).post { capture() } }
                } finally { img.close() }
            }
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis, imageCapture)
        }, main)
        onDispose {
            runCatching { future.get().unbindAll() }; exec.shutdown()
            state.closed = true
            // Cancelled or left: the pages show complete reports and nobody else knows them
            if (!state.handedOver) CaptureCache.delete(ctx, pages.toList())
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.aspectRatio(aspect)) {
                AndroidView({ previewView }, Modifier.fillMaxSize())
                ComposeCanvas(Modifier.fillMaxSize()) {
                    quad?.let { q ->
                        val p = Path()
                        for (i in 0..3) { val o = Offset(q.x[i] * size.width, q.y[i] * size.height); if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
                        p.close()
                        drawPath(p, if (ready) Color(0xFF00C853) else Color(0xFFFFC107), style = Stroke(width = 6f))
                    }
                }
            }
        }
        Text(message, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyLarge)
        SwitchRow(auto, stringResource(R.string.scanner_auto), Modifier.padding(horizontal = 16.dp)) { auto = it }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton({ leave() }) { Text(stringResource(R.string.scanner_cancel)) }
            Button({ capture() }, enabled = !busy) { Text(stringResource(R.string.scanner_shutter)) }
            Button({ state.handedOver = true; onDone(pages.toList()) }, enabled = pages.isNotEmpty() && !busy) { Text(stringResource(R.string.scanner_done, pages.size)) }
        }
    }
}

