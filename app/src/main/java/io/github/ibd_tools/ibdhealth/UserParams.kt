package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import io.github.ibd_tools.ibdhealth.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Custom parameter. [loinc] only takes effect if [loincVerified] is set (only then Health Connect export). */
data class UserParamSource(
    val laboratory: String,
    val name: String,
    val unit: String,
    val reference: String,
)

data class UserParam(
    val name: String, val unit: String, val category: String,
    val loinc: String, val loincVerified: Boolean, val referenz: String,
    /** Date (YYYY-MM-DD) on which the user confirmed the code; empty for old entries or without confirmation. */
    val geprueftAm: String = "",
    /** Lab designations from which this parameter was learned. Missing for older or manually created parameters. */
    val sources: List<UserParamSource> = emptyList(),
)

/** Core of the custom parameters (JSON in the key „user_params“), testable without Android using an in-memory PrefsStore. */
class UserParamCore(private val store: PrefsStore) {
    companion object { const val KEY = "user_params" }

    fun all(): List<UserParam> {
        val s = store.getString(KEY) ?: return emptyList()
        return try {
            val a = JSONArray(s)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val sourcesJson = o.optJSONArray("sources")
                val sources = if (sourcesJson == null) emptyList() else (0 until sourcesJson.length()).mapNotNull { si ->
                    val source = sourcesJson.optJSONObject(si) ?: return@mapNotNull null
                    val sourceName = source.optString("name").trim()
                    if (sourceName.isEmpty()) return@mapNotNull null
                    UserParamSource(
                        source.optString("laboratory").trim(),
                        sourceName,
                        source.optString("unit").trim(),
                        source.optString("reference").trim(),
                    )
                }
                UserParam(o.optString("name"), o.optString("unit"), o.optString("category"), o.optString("loinc"),
                    o.optBoolean("loincVerified"), o.optString("referenz"), o.optString("geprueftAm"), sources)
            }.filter { it.name.isNotBlank() }
        } catch (_: Exception) { emptyList() }
    }

    private fun save(l: List<UserParam>) {
        if (l.isEmpty()) { store.remove(KEY); return }
        val a = JSONArray()
        l.forEach {
            val sources = JSONArray()
            it.sources.forEach { source ->
                sources.put(JSONObject()
                    .put("laboratory", source.laboratory)
                    .put("name", source.name)
                    .put("unit", source.unit)
                    .put("reference", source.reference))
            }
            a.put(JSONObject().put("name", it.name).put("unit", it.unit).put("category", it.category)
                .put("loinc", it.loinc).put("loincVerified", it.loincVerified).put("referenz", it.referenz)
                .put("geprueftAm", it.geprueftAm).put("sources", sources))
        }
        store.putString(KEY, a.toString())
    }

    /**
     * Creates. Error text or null on success. Rejected: empty name, name (after normName) already present as
     * custom parameter or in [existing] (e.g. matcher.zielNames), invalid LOINC check digit when „geprüft“.
     */
    fun add(p: UserParam, existing: Collection<String> = emptyList(), today: String = java.time.LocalDate.now().toString()): UiText? {
        val name = p.name.trim()
        if (name.isEmpty()) return UiText(R.string.user_params_error_name_missing)
        val n = ParamMatcher.normName(name)
        if (n.isEmpty()) return UiText(R.string.user_params_error_name_no_chars)
        val cur = all()
        if (cur.any { ParamMatcher.normName(it.name) == n }) return UiText(R.string.user_params_error_custom_exists, name)
        if (existing.any { sameName(it, n) }) return UiText(R.string.user_params_error_exists, name)
        val code = p.loinc.trim()
        if (p.loincVerified && !loincValid(code)) return UiText(R.string.user_params_error_loinc)
        val sources = p.sources.map { source ->
            source.copy(
                laboratory = source.laboratory.trim(),
                name = source.name.trim(),
                unit = source.unit.trim(),
                reference = source.reference.trim(),
            )
        }.distinctBy(::sourceKey)
        if (sources.any { it.name.isEmpty() }) return UiText(R.string.user_params_error_source_name_missing)
        val existingSources = cur.flatMap { it.sources }.map(::sourceKey).toSet()
        if (sources.any { sourceKey(it) in existingSources })
            return UiText(R.string.user_params_error_source_taken)
        save(cur + p.copy(name = name, unit = p.unit.trim(), category = p.category.trim(), loinc = code, referenz = p.referenz.trim(),
            sources = sources,
            geprueftAm = if (p.loincVerified) p.geprueftAm.ifBlank { today } else ""))
        return null
    }

    private fun sourceKey(source: UserParamSource): String = listOf(
        Stats.labKey(source.laboratory),
        ParamMatcher.normName(source.name),
        ParamMatcher.normUnit(source.unit),
        ParamMatcher.parseRef(source.reference)?.toString().orEmpty(),
    ).joinToString("|")

    fun remove(name: String) {
        val n = ParamMatcher.normName(name)
        save(all().filterNot { ParamMatcher.normName(it.name) == n })
    }
}

private class UserParamPrefs(context: Context) : PrefsStore {
    private val sp = context.applicationContext.getSharedPreferences("user_params_store", Context.MODE_PRIVATE)
    override fun getString(key: String): String? = sp.getString(key, null)
    override fun putString(key: String, value: String) { sp.edit().putString(key, value).apply() }
    override fun remove(key: String) { sp.edit().remove(key).apply() }
}

/** Compose-observable store of custom parameters. */
class UserParamStore(context: Context) {
    private val core = UserParamCore(UserParamPrefs(context))
    private val list = mutableStateListOf<UserParam>().also { it.addAll(core.all()) }

    /** Observable list (snapshot state). */
    fun all(): List<UserParam> = list.toList()

    /** Error text or null on success (see [UserParamCore.add]). */
    fun add(p: UserParam, existing: Collection<String> = emptyList()): UiText? {
        val err = core.add(p, existing)
        if (err == null) { list.clear(); list.addAll(core.all()) }
        return err
    }

    fun remove(name: String) { core.remove(name); list.clear(); list.addAll(core.all()) }
}

// ---- LOINC ----------------------------------------------------------------------------------------------------

/** [norm] = normalised new name. Also true for the English name of a built-in parameter: two entries would look the same in the list. */
private fun sameName(existing: String, norm: String): Boolean =
    ParamMatcher.normName(existing) == norm || ParamNames.english(existing)?.let { ParamMatcher.normName(it) == norm } == true

/** Format „digits-check digit“ (e.g. 2345-7) and LOINC modulo-10 check digit (Luhn over the digits before the hyphen). */
fun loincValid(code: String): Boolean {
    val m = Regex("""^(\d{1,7})-(\d)$""").matchEntire(code.trim()) ?: return false
    var sum = 0
    m.groupValues[1].reversed().forEachIndexed { i, c ->
        var d = c - '0'
        if (i % 2 == 0) { d *= 2; if (d > 9) d -= 9 }
        sum += d
    }
    return (10 - sum % 10) % 10 == m.groupValues[2].toInt()
}

/** Source for [suggestLoinc]: MatcherFactory.create sets the content of the asset file loinc.csv. */
object LoincSuggestSource { @Volatile var csv: String = "" }

/** Suggestions from the asset file loinc.csv (only codes present there, offline). */
fun suggestLoinc(name: String, unit: String): List<String> = suggestLoinc(name, unit, LoincSuggestSource.csv)

/**
 * Codes from the columns loinc_vorschlag/loinc for parameters with a similar name (one normName contains the other
 * or common prefix of 5 characters or more). Hits with the same unit first. No codes are invented;
 * suggestions are unconfirmed and must be checked by the user.
 */
fun suggestLoinc(name: String, unit: String, loincCsv: String): List<String> {
    val q = ParamMatcher.normName(name)
    if (q.length < 3 || loincCsv.isBlank()) return emptyList()
    val rows = ParamMatcher.parseCsv(loincCsv)
    if (rows.isEmpty()) return emptyList()
    val ix = rows.first().withIndex().associate { it.value to it.index }
    fun g(r: List<String>, k: String) = ix[k]?.let { r.getOrNull(it) }?.trim().orEmpty()
    val u = ParamMatcher.normUnit(unit)
    val hits = rows.drop(1).mapNotNull { r ->
        val p = ParamMatcher.normName(g(r, "parameter"))
        val code = g(r, "loinc").ifEmpty { g(r, "loinc_vorschlag") }
        if (p.isEmpty() || code.isEmpty() || !loincValid(code)) return@mapNotNull null
        val similar = p == q || (p.length >= 3 && (p.contains(q) || q.contains(p))) ||
            (p.length >= 5 && q.length >= 5 && p.take(5) == q.take(5))
        if (!similar) null else Triple(code, p == q, u.isNotEmpty() && ParamMatcher.normUnit(g(r, "ucum")) == u)
    }
    return hits.sortedWith(compareByDescending<Triple<String, Boolean, Boolean>> { it.second }.thenByDescending { it.third })
        .map { it.first }.distinct().take(5)
}

// ---- Category suggestions ---------------------------------------------------------------------------------------

private fun splitCats(c: String): List<String> = c.split(';').map { it.trim() }.filter { it.isNotEmpty() && it != NO_CATEGORY }

/** All categories of the series (semicolon-separated multiple categories split), sorted, without duplicates (for the selection). */
fun allCategories(series: List<LabSeries>): List<String> =
    series.flatMap { s -> s.categories.flatMap { splitCats(it) } }.distinct().sorted()

private fun nameSim(a: String, b: String): Double {
    val ta = a.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).map { ParamMatcher.normName(it) }.filter { it.length >= 2 }.toSet()
    val tb = b.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).map { ParamMatcher.normName(it) }.filter { it.length >= 2 }.toSet()
    if (ta.isEmpty() || tb.isEmpty()) return 0.0
    return ta.intersect(tb).size.toDouble() / ta.union(tb).size
}

/**
 * Category suggestions from the existing series: first series with the same LOINC code, then series with a similar
 * name (token overlap of 0.5 or more) and the same unit, finally the most frequent categories of this unit.
 */
fun suggestCategories(name: String, unit: String, loinc: String?, series: List<LabSeries>, max: Int = 3): List<String> {
    if (max <= 0 || series.isEmpty()) return emptyList()
    val out = LinkedHashSet<String>()
    val code = loinc?.trim().orEmpty()
    if (code.isNotEmpty()) series.filter { it.loinc?.trim() == code }.forEach { s -> s.categories.forEach { out += splitCats(it) } }
    val u = ParamMatcher.normUnit(unit)
    fun sameUnit(s: LabSeries) = u.isNotEmpty() && ParamMatcher.normUnit(s.unit) == u
    series.filter { sameUnit(it) }.map { it to nameSim(name, it.name) }.filter { it.second >= 0.5 }
        .sortedByDescending { it.second }.forEach { (s, _) -> s.categories.forEach { out += splitCats(it) } }
    if (u.isNotEmpty()) {
        series.filter { sameUnit(it) }.flatMap { s -> s.categories.flatMap { splitCats(it) } }
            .groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .forEach { out += it.key }
    }
    return out.take(max)
}

// ---- CSV export --------------------------------------------------------------------------------------

private fun csvField(s: String): String =
    if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

fun toCsv(params: List<UserParam>): String {
    val sb = StringBuilder(
        "name,einheit,kategorie,loinc,loinc_geprueft,referenz,geprueft_am," +
            "source_laboratory,source_name,source_unit,source_reference\n",
    )
    params.forEach {
        val sources = it.sources.ifEmpty { listOf(UserParamSource("", it.name, it.unit, it.referenz)) }
        sources.forEach { source ->
            sb.append(listOf(
                it.name, it.unit, it.category, it.loinc, if (it.loincVerified) "1" else "0", it.referenz, it.geprueftAm,
                source.laboratory, source.name, source.unit, source.reference,
            ).joinToString(",") { field -> csvField(field) }).append('\n')
        }
    }
    return sb.toString()
}

/** Writes (overwrites) befunde/neue_parameter.csv in the selected sync folder. */
fun writeNewParamCsv(ctx: Context, tree: Uri, params: List<UserParam>) {
    val root = DocumentFile.fromTreeUri(ctx, tree) ?: error(ctx.getString(R.string.user_params_folder_unreadable))
    val dir = root.findFile("befunde")?.takeIf { it.isDirectory } ?: root.createDirectory("befunde") ?: error(ctx.getString(R.string.user_params_folder_not_creatable))
    val f = dir.findFile("neue_parameter.csv") ?: dir.createFile("text/csv", "neue_parameter.csv") ?: error(ctx.getString(R.string.user_params_file_not_creatable))
    ctx.contentResolver.openOutputStream(f.uri, "wt")?.use { it.write(toCsv(params).toByteArray(Charsets.UTF_8)) }
        ?: error(ctx.getString(R.string.user_params_file_not_writable))
}

// ---- Dialog -------------------------------------------------------------------------------------------------------

@Composable
fun NewParamDialog(
    existingNames: List<String>, categories: List<String>,
    onCreate: (UserParam) -> Unit, onDismiss: () -> Unit,
    initialName: String = "", initialUnit: String = "", initialRef: String = "",
    series: List<LabSeries> = emptyList(),
    error: UiText? = null,
) {
    var name by remember { mutableStateOf(initialName) }
    var unit by remember { mutableStateOf(initialUnit) }
    var cat by remember { mutableStateOf("") }
    var ref by remember { mutableStateOf(initialRef) }
    var loinc by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf(false) }
    var catMenu by remember { mutableStateOf(false) }
    val norm = ParamMatcher.normName(name)
    val dup = norm.isNotEmpty() && existingNames.any { sameName(it, norm) }
    val code = loinc.trim()
    val valid = loincValid(code)
    val ctx = LocalContext.current
    var catalog by remember { mutableStateOf<List<CatalogEntry>>(emptyList()) }
    LaunchedEffect(ctx) { catalog = withContext(Dispatchers.IO) { LoincCatalog.load(ctx) } }
    val suggestions = remember(name, unit, catalog) {
        if (name.isBlank()) emptyList() else LoincCatalog.suggest(name, unit, catalog, 3)
    }
    val catSuggestions = remember(name, unit, code, series) {
        if (name.isBlank()) emptyList() else suggestCategories(name, unit, code.takeIf { loincValid(it) }, series, 3)
    }
    val allCats = remember(categories, series) { (categories + allCategories(series)).filter { it.isNotBlank() && it != NO_CATEGORY }.distinct().sortedBy { ParamNames.category(it).lowercase() } }
    val canCreate = name.isNotBlank() && norm.isNotEmpty() && !dup && (code.isEmpty() || !checked || valid)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.user_params_dialog_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.user_params_name_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    isError = dup, supportingText = { if (dup) Text(stringResource(R.string.user_params_duplicate)) })
                OutlinedTextField(unit, { unit = it }, label = { Text(stringResource(R.string.user_params_unit_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Column {
                    OutlinedTextField(cat, { cat = it; catMenu = false }, label = { Text(stringResource(R.string.user_params_category_label)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                        trailingIcon = { TextButton({ catMenu = !catMenu }) { Text("▾") } })
                    DropdownMenu(catMenu, { catMenu = false }) {
                        allCats.forEach { c ->
                            DropdownMenuItem(text = { Text(ParamNames.category(c)) }, onClick = { cat = ParamNames.category(c); catMenu = false })
                        }
                    }
                }
                if (catSuggestions.isNotEmpty()) {
                    Text(stringResource(R.string.user_params_category_suggestions), style = MaterialTheme.typography.bodySmall)
                    Row { catSuggestions.forEach { c -> ParamNames.category(c).let { l -> TextButton({ cat = l }) { Text(l) } } } }
                }
                OutlinedTextField(ref, { ref = it }, label = { Text(stringResource(R.string.user_params_reference_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(loinc, { loinc = it }, label = { Text(stringResource(R.string.user_params_loinc_label)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), isError = code.isNotEmpty() && !valid,
                    supportingText = {
                        when {
                            code.isEmpty() -> {}
                            valid -> Text(stringResource(R.string.user_params_loinc_valid))
                            else -> Text(stringResource(R.string.user_params_loinc_invalid))
                        }
                    })
                if (suggestions.isNotEmpty()) {
                    Text(stringResource(R.string.user_params_loinc_suggestions),
                        style = MaterialTheme.typography.bodySmall)
                    suggestions.forEach { s ->
                        TextButton({ loinc = s.code }) {
                            Column {
                                Text(stringResource(R.string.user_params_suggestion_unconfirmed, s.code))
                                Text(s.longName + " · " + s.source, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                } else if (catalog.none { it.source == "Katalog" }) {
                    Text(stringResource(R.string.user_params_more_suggestions, LoincCatalog.LICENSE_NOTICE),
                        style = MaterialTheme.typography.bodySmall)
                }
                CheckRow(checked, stringResource(R.string.user_params_checked), enabled = valid) { checked = it }
                Text(
                    stringResource(R.string.user_params_health_connect_note),
                    style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it.text(), Modifier.announced(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = canCreate, onClick = {
                onCreate(UserParam(name.trim(), unit.trim(), ParamNames.storedCategories(cat), code, checked && valid, ref.trim()))
            }) { Text(stringResource(R.string.user_params_create)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.user_params_cancel)) } },
    )
}
