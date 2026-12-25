package io.github.ibd_tools.ibdhealth

import android.graphics.Bitmap

/** On-device OCR engine that can be plugged in next to PaddleOCR; none is bundled (see [FlavorOcr]). */
interface LatinOcr : AutoCloseable {
    suspend fun recognize(bmp: Bitmap): Pair<List<OcrWord>, RawPage>
}
