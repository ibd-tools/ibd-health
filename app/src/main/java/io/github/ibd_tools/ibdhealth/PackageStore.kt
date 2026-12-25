package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure core (without Compose/Android) for user customizations of the packages.
 * A JSON list is stored: per package ID either {id,title,entries} (modified default or custom package)
 * or {id,deleted:true} (deleted default).
 */
class PackageCore(private val store: PrefsStore, private val defaults: List<Preset> = Presets.DEFAULT) {
    companion object {
        const val K_PACKAGES = "packages_json"
    }

    private class Ov(val id: String, val title: String?, val entries: List<String>?, val deleted: Boolean)

    private val defaultIds: Set<String> = defaults.map { it.id }.toSet()

    private fun load(): List<Ov> {
        val raw = store.getString(K_PACKAGES) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<Ov>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                if (id.isEmpty()) continue
                if (o.optBoolean("deleted", false)) {
                    out.add(Ov(id, null, null, true)); continue
                }
                val ea = o.optJSONArray("entries")
                val entries = if (ea == null) null else (0 until ea.length()).map { ea.optString(it, "") }.filter { it.isNotBlank() }
                val title = if (o.has("title")) o.optString("title", "") else null
                out.add(Ov(id, title, entries, false))
            }
            out
        } catch (e: Exception) {
            emptyList()   // corrupted data: use default packages
        }
    }

    private fun persist(list: List<Ov>) {
        if (list.isEmpty()) { store.remove(K_PACKAGES); return }
        val arr = JSONArray()
        for (o in list) {
            val j = JSONObject()
            j.put("id", o.id)
            if (o.deleted) {
                j.put("deleted", true)
            } else {
                j.put("title", o.title ?: "")
                val ea = JSONArray()
                (o.entries ?: emptyList()).forEach { ea.put(it) }
                j.put("entries", ea)
            }
            arr.put(j)
        }
        store.putString(K_PACKAGES, arr.toString())
    }

    private fun upsert(ov: Ov) {
        val list = load().toMutableList()
        val i = list.indexOfFirst { it.id == ov.id }
        if (i >= 0) list[i] = ov else list.add(ov)
        persist(list)
    }

    private fun toPreset(o: Ov, fallback: Preset?): Preset =
        Preset(o.id, o.title ?: fallback?.title ?: o.id, o.entries ?: fallback?.entries ?: emptyList(),
            fallback?.titleRes?.takeIf { o.title == null || o.title == fallback.title })

    /** Default packages (with overrides, without deleted ones) followed by custom packages. */
    fun packages(): List<Preset> {
        val ovs = load()
        val byId = ovs.associateBy { it.id }
        val out = ArrayList<Preset>()
        for (d in defaults) {
            val o = byId[d.id]
            when {
                o == null -> out.add(d)
                o.deleted -> {}
                else -> out.add(toPreset(o, d))
            }
        }
        for (o in ovs) {
            if (o.id !in defaultIds && !o.deleted) out.add(toPreset(o, null))
        }
        return out
    }

    fun get(id: String): Preset? = packages().firstOrNull { it.id == id }

    /** Deleted default packages (for restoring). */
    fun deletedDefaults(): List<Preset> {
        val deleted = load().filter { it.deleted }.map { it.id }.toSet()
        return defaults.filter { it.id in deleted }
    }

    /** Saves a package; if it equals the unmodified default, the override is removed. */
    fun save(preset: Preset) {
        val title = preset.title.trim()
        val entries = preset.entries.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val d = defaults.firstOrNull { it.id == preset.id }
        if (d != null && d.title == title && d.entries == entries) {
            persist(load().filter { it.id != preset.id })
        } else {
            upsert(Ov(preset.id, title, entries, false))
        }
    }

    /** Custom package: remove. Default package: mark as deleted. */
    fun delete(id: String) {
        if (id in defaultIds) upsert(Ov(id, null, null, true))
        else persist(load().filter { it.id != id })
    }

    fun resetToDefault(id: String) {
        if (id in defaultIds) persist(load().filter { it.id != id })
    }

    fun resetAll() { store.remove(K_PACKAGES) }

    fun isCustom(id: String): Boolean = id !in defaultIds && load().any { it.id == id && !it.deleted }

    /** Modified default (incl. deleted). */
    fun isModified(id: String): Boolean = id in defaultIds && load().any { it.id == id }

    /** New, still unused ID from the title (deleted default IDs also count as taken). */
    fun newId(title: String): String {
        val used = defaultIds + load().map { it.id }
        val base = Presets.slug(title).ifEmpty { "paket" }
        if (base !in used) return base
        var n = 2
        while ("${base}_$n" in used) n++
        return "${base}_$n"
    }
}

private class PackagePrefsStore(context: Context) : PrefsStore {
    private val sp = context.applicationContext.getSharedPreferences("viewer_prefs", Context.MODE_PRIVATE)
    override fun getString(key: String): String? = sp.getString(key, null)
    override fun putString(key: String, value: String) { sp.edit().putString(key, value).apply() }
    override fun remove(key: String) { sp.edit().remove(key).apply() }
}

/** Compose-observable package list. */
class PackageStore(context: Context) {
    private val core = PackageCore(PackagePrefsStore(context))

    var packages by mutableStateOf(core.packages())
        private set
    var deletedDefaults by mutableStateOf(core.deletedDefaults())
        private set

    private fun refresh() {
        packages = core.packages()
        deletedDefaults = core.deletedDefaults()
    }

    fun save(preset: Preset) { core.save(preset); refresh() }
    fun delete(id: String) { core.delete(id); refresh() }
    fun resetToDefault(id: String) { core.resetToDefault(id); refresh() }
    fun resetAll() { core.resetAll(); refresh() }
    fun isCustom(id: String): Boolean = core.isCustom(id)
    fun isModified(id: String): Boolean = core.isModified(id)
    fun newId(title: String): String = core.newId(title)
}
