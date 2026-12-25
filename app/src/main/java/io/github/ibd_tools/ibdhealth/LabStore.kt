package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.res.stringResource

/** Pure core (no Android UI): labs learned from the user as a JSON list under "learned_labs". */
class LabCore(private val store: PrefsStore) {
    companion object {
        const val K_LEARNED = "learned_labs"
        const val MIN_KEYWORD_LEN = 3
        const val MAX_KEYWORDS = 5

        /** Lowercase, letters/digits only, min. 3 characters, no duplicates, at most 5. */
        fun normKeywords(raw: List<String>): List<String> =
            raw.map { it.lowercase().filter { c -> c.isLetterOrDigit() } }
                .filter { it.length >= MIN_KEYWORD_LEN }.distinct().take(MAX_KEYWORDS)
    }

    fun learned(): List<LearnedLab> {
        val txt = store.getString(K_LEARNED) ?: return emptyList()
        return try {
            val arr = JSONArray(txt)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name").trim()
                if (name.isEmpty()) return@mapNotNull null
                val kw = o.optJSONArray("keywords")
                LearnedLab(name, if (kw == null) emptyList() else (0 until kw.length()).map { kw.optString(it) })
            }
        } catch (e: Exception) { emptyList() }
    }

    private fun save(list: List<LearnedLab>) {
        if (list.isEmpty()) { store.remove(K_LEARNED); return }
        val arr = JSONArray()
        list.forEach { l -> arr.put(JSONObject().put("name", l.name).put("keywords", JSONArray(l.keywords))) }
        store.putString(K_LEARNED, arr.toString())
    }

    /** Creates a lab. false for an empty name or if the name (per [Stats.labKey]) is already learned. */
    fun add(name: String, keywords: List<String>): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        val cur = learned()
        if (cur.any { Stats.labKey(it.name) == Stats.labKey(n) }) return false
        save(cur + LearnedLab(n, normKeywords(keywords)))
        return true
    }

    fun remove(name: String) {
        val k = Stats.labKey(name)
        save(learned().filter { Stats.labKey(it.name) != k })
    }
}

/** Shared SharedPreferences store (file "viewer_prefs", same as [UserPrefs]). */
class SharedPrefsStoreShared(context: Context) : PrefsStore {
    private val sp = context.applicationContext.getSharedPreferences("viewer_prefs", Context.MODE_PRIVATE)
    override fun getString(key: String): String? = sp.getString(key, null)
    override fun putString(key: String, value: String) { sp.edit().putString(key, value).apply() }
    override fun remove(key: String) { sp.edit().remove(key).apply() }
}

/** Pure helper: built-in + learned + labs seen in the data, deduplicated per labKey (longest spelling), alphabetical. */
fun mergeLabNames(builtin: Collection<String>, learned: Collection<String>, dataLabs: Collection<String>): List<String> =
    (builtin + learned + dataLabs).map { it.trim() }.filter { it.isNotEmpty() }
        .groupBy { Stats.labKey(it) }.filterKeys { it.isNotEmpty() }
        .map { (_, v) -> v.maxByOrNull { it.length }!! }
        .sortedBy { it.lowercase() }

/** Compose-observable lab management. */
class LabStore(context: Context) {
    private val core = LabCore(SharedPrefsStoreShared(context))

    var learned by mutableStateOf(core.learned())
        private set

    fun add(name: String, keywords: List<String>): Boolean = core.add(name, keywords).also { learned = core.learned() }
    fun remove(name: String) { core.remove(name); learned = core.learned() }

    fun allNames(dataLabs: Collection<String>): List<String> =
        mergeLabNames(LabDetect.BUILTIN_NAMES, learned.map { it.name }, dataLabs)
}

/** „Neues Labor“ dialog. [existing] = already known lab names (checked per [Stats.labKey]). */
@Composable
fun NewLabDialog(existing: List<String>, onCreate: (name: String, keywords: List<String>) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var kw by remember { mutableStateOf("") }
    val trimmed = name.trim()
    val dup = trimmed.isNotEmpty() && existing.any { Stats.labKey(it) == Stats.labKey(trimmed) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lab_store_new_title)) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.lab_store_name_label)) }, singleLine = true,
                    isError = dup, modifier = Modifier.fillMaxWidth())
                if (dup) Text(stringResource(R.string.lab_store_duplicate), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(kw, { kw = it }, label = { Text(stringResource(R.string.lab_store_keywords_label)) },
                    modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = trimmed.isNotEmpty() && !dup,
                onClick = { onCreate(trimmed, LabCore.normKeywords(kw.split(',', ';', '\n'))) }) { Text(stringResource(R.string.lab_store_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.lab_store_cancel)) } },
    )
}
