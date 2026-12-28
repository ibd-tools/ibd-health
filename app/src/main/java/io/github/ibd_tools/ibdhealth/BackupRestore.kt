package io.github.ibd_tools.ibdhealth

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.annotation.StringRes
import kotlin.reflect.KClass

/**
 * Known settings with their type. A value of another type would throw when read, for the start tab on every start.
 * A new setting in one of [BackupExport.PREF_FILES] has to be added here, otherwise an import leaves it out and says so.
 */
object PrefSchema {
    private val S = String::class; private val B = Boolean::class; private val I = Int::class; private val F = Float::class
    val KEYS: Map<String, Map<String, KClass<*>>> = mapOf(
        "viewer_prefs" to listOf(PrefsCore.K_BRISTOL, PrefsCore.K_SYMPTOM_CATS, PrefsCore.K_HIDDEN, PrefsCore.K_HIDDEN_POINTS, PrefsCore.K_IGNORE,
            PrefsCore.K_RECENT, PrefsCore.K_HEAT, PrefsCore.K_BASE, LabCore.K_LEARNED, PackageCore.K_PACKAGES).associateWith { S },
        "user_params_store" to mapOf(UserParamCore.KEY to S),
        "loinc_assign_store" to mapOf(LoincAssignmentCore.KEY to S),
        "energy_calib" to mapOf("birth_year" to I, "hr_max" to I, "rest_hr" to I, "weight_kg" to F, "sex" to S),
        "hrv_prefs" to mapOf("total_s" to I, "discard_s" to I, "address" to S),
        "experimental_features" to ExperimentalFeature.entries.associate { it.preferenceKey to S },
        "trends" to listOf("calpro_high", "calpro_strong", "z_on2", "z_off2", "crp_factor", "crp_min").associateWith { F } +
            listOf("persist", "crp_prev", "lab_days", "blood_days", "sym_int", "sym_days").associateWith { I } +
            listOf("order", "hidden", "custom").associateWith { S },
        "ui" to mapOf("start_tab" to S, "lab_span" to S, "body_gran" to S, "stool_period" to S, "trends_span" to F, "language_notice_dismissed" to B, Welcome.K_SEEN to B, AppLanguagePref.K to S, ChartMarks.K to B, SymptomGoal.K to S, BodyRepo.K_WEIGHT to B,
            CheckInPrefs.K_ON to B, CheckInPrefs.K_TIME to S, CheckInPrefs.K_SYMPTOMS to S),
        "import" to mapOf("write_hc" to B, "lab" to S, "selftest_legacy" to B, "selftest_anchor_comp" to B, "selftest_paddle" to B),
    )

    /** The settings that can be taken over, and the names of the others. NaN and Infinity would pass every later limit. */
    fun check(prefs: Map<String, Map<String, Any>>): Pair<Map<String, Map<String, Any>>, List<String>> {
        val skipped = ArrayList<String>()
        val ok = prefs.mapValues { (f, m) -> m.filter { (k, v) ->
            k in BackupExport.SKIPPED_KEYS || (KEYS[f]?.get(k)?.isInstance(v) == true && (v !is Float || v.isFinite())).also { if (!it) skipped += "$f/$k" }
        } }
        return ok to skipped
    }
}

/** What the user has built up in the settings. Taking over the settings of a backup replaces it as a whole. */
enum class OwnData(val file: String, val key: String, @StringRes val label: Int) {
    PARAMS("user_params_store", UserParamCore.KEY, R.string.backup_own_params),
    PACKAGES("viewer_prefs", PackageCore.K_PACKAGES, R.string.backup_own_packages),
    CATEGORIES("viewer_prefs", PrefsCore.K_SYMPTOM_CATS, R.string.backup_own_categories),
    LOINC("loinc_assign_store", LoincAssignmentCore.KEY, R.string.backup_own_loinc),
    LABS("viewer_prefs", LabCore.K_LEARNED, R.string.backup_own_labs),
    TRACKS("trends", "custom", R.string.backup_own_tracks);

    companion object {
        /** What [stored] (file, key) holds. */
        fun held(stored: (String, String) -> String?): Set<OwnData> = entries.filterTo(LinkedHashSet()) { d -> stored(d.file, d.key)?.trim().let { !it.isNullOrEmpty() && it != "[]" } }
        fun held(ctx: Context) = held { f, k -> stored(ctx, f, k) }
        private fun stored(ctx: Context, f: String, k: String) = ctx.getSharedPreferences(f, Context.MODE_PRIVATE).all[k] as? String
        /** What would be lost: held here and different in the backup. What the backup does not mention stays. */
        fun replaced(backup: Map<String, Map<String, Any>>, stored: (String, String) -> String?): List<OwnData> =
            held(stored).filter { d -> (backup[d.file]?.get(d.key) as? String).let { it != null && it != stored(d.file, d.key) } }
        fun replaced(ctx: Context, backup: Map<String, Map<String, Any>>) = replaced(backup) { f, k -> stored(ctx, f, k) }
    }
}

/**
 * Merges a [Backup] into this installation. Nothing is deleted; for diary entries the newer change wins. What was deleted here
 * after the backup, and Health Connect values that differ, are left alone and returned in [Held], so that the user can decide.
 */
object BackupRestore {
    data class Result(val reports: Int, val hcWritten: Int, val problems: List<UiText>, val held: Held = Held())

    class Held(
        val stools: List<StoolEntry> = emptyList(), val symptoms: List<SymptomEntry> = emptyList(), val flares: List<Flare> = emptyList(),
        val batches: List<Batch> = emptyList(), val reports: List<Backup.LabReport> = emptyList(), val values: List<String> = emptyList(),
        /** Differ from what is in Health Connect now. */
        val differing: List<String> = emptyList(),
        val therapies: List<TherapyEntry> = emptyList(), val documents: List<DocEntry> = emptyList(),
        val lists: List<ExtraList<*>.Incoming> = emptyList(),
    ) {
        val deleted get() = stools.size + symptoms.size + flares.size + therapies.size + documents.size + lists.sumOf { it.entries.size } + batches.size +
            (values.size - batches.sumOf { it.hcIds.size }).coerceAtLeast(0)
        fun with(t: List<TherapyEntry>, d: List<DocEntry>, l: List<ExtraList<*>.Incoming>) = Held(stools, symptoms, flares, batches, reports, values, differing, t, d, l)
    }

    /** Restores what was deleted here, on request. Returns what did not work. */
    suspend fun bringBack(ctx: Context, h: Held): List<UiText> {
        val app = ctx.applicationContext; val problems = ArrayList<UiText>(); val now = System.currentTimeMillis()
        // Newer than the deletion, even if a clock was wrong
        fun <T : Stamped> stamp(local: List<T>, e: T) = maxOf(now, (local.firstOrNull { it.id == e.id }?.modified ?: 0) + 1)
        StoolRepo.core(app).let { c ->
            c.mergeStools(h.stools.map { it.copy(modified = stamp(c.allStools(), it)) }); c.lastError?.let { problems += it }
            c.mergeSymptoms(h.symptoms.map { it.copy(modified = stamp(c.allSymptoms(), it)) }); c.lastError?.let { problems += it }
            StoolRepo.refresh(c)
        }
        FlareRepo.core(app).let { c -> c.merge(h.flares.map { it.copy(modified = stamp(c.all(), it)) }); c.lastError?.let { problems += it }; FlareRepo.refresh(c) }
        TherapyRepo.core(app).let { c -> c.merge(h.therapies.map { it.copy(modified = stamp(c.all(), it)) }); c.lastError?.let { problems += it }; TherapyRepo.refresh(app) }
        DocRepo.core(app).let { c -> c.merge(h.documents.map { it.copy(modified = stamp(c.all(), it)) }); c.lastError?.let { problems += it }; DocRepo.refresh(app) }
        for (l in h.lists) l.bringBack(app)?.let { problems += it }
        insertReports(app, h.reports)
        val refs = if (h.values.isEmpty()) emptyMap() else HealthWriter(app).upsertWithIds(h.values).let { r ->
            r.failed.forEach { problems += UiText(R.string.deleted_text, it.substringAfter(": ")) }; r.refs.associateBy { it.resourceId }
        }
        for (b in h.batches) ImportLog.record(app, b.copy(hcIds = b.hcIds.map { refs[it.resourceId] ?: it }))
        return problems
    }

    /** Replaces the differing Health Connect values with those of the backup, on request. */
    suspend fun useBackupValues(ctx: Context, h: Held): List<UiText> =
        HealthWriter(ctx).upsertWithIds(h.differing, h.differing.mapTo(HashSet()) { idOf(it) }).failed.map { UiText(R.string.deleted_text, it) }

    /** How many of the backup's Health Connect entries [present] lacks. */
    fun missingIn(backup: List<String>, present: List<String>): Int {
        val ids = present.mapTo(HashSet()) { idOf(it) }
        return backup.count { idOf(it) !in ids }
    }

    /**
     * Entries of the backup that this app could not show without copying them: those Health Connect does not hold yet.
     * Without the right to read, all count as missing. 0 where Health Connect cannot be used at all.
     */
    suspend fun missingInHealthConnect(ctx: Context, d: Backup.Data): Int {
        val repo = HealthRepo(ctx)
        return try {
            if (repo.status() != HealthRepo.Status.OK) 0
            else repo.rawResources().let { missingIn(d.hcLabs, it.labs) + missingIn(d.hcMeds, it.meds) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { d.hcLabs.size + d.hcMeds.size }
    }

    private fun idOf(json: String) = org.json.JSONObject(json).optString("id")

    suspend fun restore(ctx: Context, d: Backup.Data, created: Long, settings: Boolean, healthConnect: Boolean): Result {
        val app = ctx.applicationContext
        val problems = ArrayList<UiText>()
        fun step(name: Int, block: () -> Unit) {
            try { block() } catch (e: Exception) { problems += UiText(R.string.backup_step_failed, UiText(name), e.message ?: e.javaClass.simpleName) }
        }
        val held = try { ImportLogCore.held(ImportLog.all(app), d.batches, created) } catch (e: Exception) { ImportLogCore.Companion.Held(emptyList(), emptySet()) }
        val (heldReports, freeReports) = d.reports.partition { held.holds(it.fields) }
        val (heldValues, freeValues) = d.hcLabs.partition { idOf(it) in held.resourceIds }
        var h = Held(batches = held.batches, reports = heldReports, values = if (healthConnect) heldValues else emptyList())
        step(R.string.backup_part_diary) {
            val core = StoolRepo.core(app)
            h = Held(deletedHere(core.allStools(), d.stools), deletedHere(core.allSymptoms(), d.symptoms), emptyList(), h.batches, h.reports, h.values)
            core.mergeStools(d.stools); core.lastError?.let { problems += it }
            core.mergeSymptoms(d.symptoms); core.lastError?.let { problems += it }
            StoolRepo.refresh(core)
        }
        step(R.string.backup_part_flares) {
            val core = FlareRepo.core(app)
            h = Held(h.stools, h.symptoms, deletedHere(core.all(), d.flares), h.batches, h.reports, h.values)
            core.merge(d.flares); core.lastError?.let { problems += it }
            FlareRepo.refresh(core)
        }
        step(R.string.backup_part_hrv) { HrvStore.mergeIn(app, d.hrv) }
        var reports = 0
        step(R.string.backup_part_reports) { reports = insertReports(app, freeReports) }
        step(R.string.backup_part_mapping) { MappingExtra.add(app, d.mapping) }
        if (settings) step(R.string.backup_part_settings) {
            val (ok, skipped) = PrefSchema.check(d.prefs)
            writePrefs(app, ok)
            if (skipped.isNotEmpty()) problems += UiText(R.string.backup_settings_skipped, skipped.take(5).joinToString() + if (skipped.size > 5) " … (${skipped.size})" else "")
        }

        var written = 0; var batches = d.batches; var copies = emptyList<HcRef>()
        if (healthConnect) try {
            val r = toHealthConnect(HealthWriter(app), freeValues, d.hcMeds)
            h = Held(h.stools, h.symptoms, h.flares, h.batches, h.reports, h.values, freeValues.filter { idOf(it) in r.changed })
            written = r.written; problems += r.problems
            // The copies belong to this app: the log must point to them, otherwise its entries could not be deleted
            copies = r.refs
            val own = r.refs.associateBy { it.resourceId }
            batches = batches.map { b -> b.copy(hcIds = b.hcIds.map { own[it.resourceId] ?: it }) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { problems += UiText(R.string.backup_step_failed, "Health Connect", e.message ?: e.javaClass.simpleName) }
        // Entries known from an earlier import without the copy are skipped by merge and need the new references too
        try { ImportLog.merge(app, batches); if (copies.isNotEmpty()) ImportLog.adopt(app, copies) }
        catch (e: ImportLogException) { problems += e.parts }
        catch (e: Exception) { problems += UiText(R.string.backup_step_failed, UiText(R.string.backup_part_log), e.message ?: e.javaClass.simpleName) }
        return Result(reports, written, problems, h)
    }

    class HcOutcome(val written: Int, /** Of the lab values. */ val refs: List<HcRef>, val changed: Set<String>, val problems: List<UiText>)

    /** Lab values and medications, each on its own: what one of them cannot do, for example for lack of a permission, must not cost the other its result. */
    internal suspend fun toHealthConnect(w: HcStore, labs: List<String>, meds: List<String>): HcOutcome {
        val problems = ArrayList<UiText>(); var written = 0
        suspend fun <T> part(name: Int, block: suspend () -> T): T? = try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { problems += UiText(R.string.backup_step_failed, UiText(name), e.message ?: e.javaClass.simpleName); null }
        fun failed(l: List<String>) { if (l.isNotEmpty()) problems += UiText(R.string.backup_hc_failed, l.size, l.first()) }
        // Medications have no comparison of contents: existing ones stay, new ones are added. Read before anything is written, while a new device has no source yet
        val present = if (meds.isEmpty()) null else part(R.string.therapy_title) { w.readOwnMedications().mapTo(HashSet()) { idOf(it) } }
        val r = if (labs.isEmpty()) null else part(R.string.pdf_labs) { w.upsertWithIds(labs) }
        if (r != null) { written += r.written; failed(r.failed.filter { it.substringBefore(":").trim() !in r.changed }) }
        val new = if (present == null) emptyList() else meds.filter { idOf(it) !in present }
        if (new.isNotEmpty()) part(R.string.therapy_title) { w.upsertWithIds(new, compare = false) }?.let { written += it.written; failed(it.failed) }
        return HcOutcome(written, r?.refs.orEmpty(), r?.changed.orEmpty(), problems)
    }

    private fun writePrefs(ctx: Context, prefs: Map<String, Map<String, Any>>) {
        for (f in BackupExport.PREF_FILES) {
            val ed = ctx.getSharedPreferences(f, Context.MODE_PRIVATE).edit()
            for ((k, v) in prefs[f].orEmpty()) if (k !in BackupExport.SKIPPED_KEYS) when (v) {
                is String -> ed.putString(k, v); is Boolean -> ed.putBoolean(k, v); is Int -> ed.putInt(k, v)
                is Long -> ed.putLong(k, v); is Float -> ed.putFloat(k, v)
                is Set<*> -> ed.putStringSet(k, v.map { it.toString() }.toSet())
            }
            check(ed.commit()) { f }
        }
    }

    /** Inserts the reports whose fingerprint is not stored yet, all or none. Returns their number. */
    internal fun insertReports(ctx: Context, reports: List<Backup.LabReport>): Int {
        if (reports.isEmpty()) return 0
        val helper = LocalLabDatabase(ctx)
        try {
            val db = helper.writableDatabase
            var n = 0
            db.beginTransaction()
            try {
                for (r in reports) {
                    val known = db.rawQuery("SELECT 1 FROM imported_report WHERE fingerprint = ?", arrayOf(r.fields["fingerprint"].toString())).use { it.moveToFirst() }
                    if (known) continue
                    val id = db.insertOrThrow("imported_report", null, values(r.fields, BackupExport.REPORT_COLUMNS))
                    for (row in r.rows) db.insertWithOnConflict("measurement", null,
                        values(row, BackupExport.ROW_COLUMNS).apply { put("report_id", id) }, SQLiteDatabase.CONFLICT_ABORT)
                    n++
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            return n
        } finally { helper.close() }
    }

    private fun values(m: Map<String, Any?>, columns: List<String>) = ContentValues().apply {
        for (c in columns) when (val v = m[c]) { null -> putNull(c); is Long -> put(c, v); is Double -> put(c, v); else -> put(c, v.toString()) }
    }
}
