package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentalFeaturePrefsTest {
    private class MemoryPrefs : PrefsStore {
        private val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String) {
            values[key] = value
        }
        override fun remove(key: String) {
            values.remove(key)
        }
    }

    @Test fun experimentalFeaturesDefaultOffAndCanBeToggledIndependently() {
        val prefs = ExperimentalFeatureCore(MemoryPrefs())

        assertFalse(prefs.enabled(ExperimentalFeature.LEGACY_ANCHOR_PARSER))
        assertFalse(prefs.enabled(ExperimentalFeature.EXPERIMENTAL_PADDLE_OCR))
        prefs.setEnabled(ExperimentalFeature.LEGACY_ANCHOR_PARSER, true)
        assertTrue(prefs.enabled(ExperimentalFeature.LEGACY_ANCHOR_PARSER))
        assertFalse(prefs.enabled(ExperimentalFeature.EXPERIMENTAL_PADDLE_OCR))
        prefs.setEnabled(ExperimentalFeature.EXPERIMENTAL_PADDLE_OCR, true)
        assertTrue(prefs.enabled(ExperimentalFeature.EXPERIMENTAL_PADDLE_OCR))
        prefs.setEnabled(ExperimentalFeature.LEGACY_ANCHOR_PARSER, false)
        assertFalse(prefs.enabled(ExperimentalFeature.LEGACY_ANCHOR_PARSER))
        assertTrue(prefs.enabled(ExperimentalFeature.EXPERIMENTAL_PADDLE_OCR))
    }
}
