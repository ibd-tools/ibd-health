package io.github.ibd_tools.ibdhealth

import android.content.Context

enum class ExperimentalFeature(val preferenceKey: String) {
    LEGACY_ANCHOR_PARSER("legacy_anchor_parser"),
    EXPERIMENTAL_PADDLE_OCR("experimental_paddle_ocr"),
    DEBUG_TOOLS("debug_tools"),
}

class ExperimentalFeatureCore(private val store: PrefsStore) {
    fun enabled(feature: ExperimentalFeature): Boolean =
        store.getString(feature.preferenceKey) == "true"

    fun setEnabled(feature: ExperimentalFeature, enabled: Boolean) {
        store.putString(feature.preferenceKey, enabled.toString())
    }
}

class ExperimentalFeaturePrefs(context: Context) : PrefsStore {
    private val preferences = context.applicationContext.getSharedPreferences("experimental_features", Context.MODE_PRIVATE)
    private val core = ExperimentalFeatureCore(this)

    override fun getString(key: String): String? = preferences.getString(key, null)
    override fun putString(key: String, value: String) {
        preferences.edit().putString(key, value).apply()
    }
    override fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }

    fun enabled(feature: ExperimentalFeature): Boolean = core.enabled(feature)
    fun setEnabled(feature: ExperimentalFeature, enabled: Boolean) = core.setEnabled(feature, enabled)
}
