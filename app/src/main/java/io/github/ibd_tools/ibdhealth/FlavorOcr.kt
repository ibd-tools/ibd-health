package io.github.ibd_tools.ibdhealth

/** No proprietary OCR; the import always uses PaddleOCR (ONNX). */
object FlavorOcr {
    const val HAS_MLKIT = false
    fun mlKit(): LatinOcr? = null
}
