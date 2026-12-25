package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * Storage for HRV measurements: local filesDir/hrv_messungen.csv (authoritative), mirror in the sync folder at
 * ibd/hrv_messungen.csv (merged by timestamp, as for bowel movements), RMSSD additionally in Health Connect.
 */
object HrvStore {
    val WRITE_PERMISSION: String = HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class)

    var records by mutableStateOf<List<HrvRecord>>(emptyList())
        private set

    private val lock = Any()
    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, HrvCsv.FILE)

    fun load(ctx: Context) {
        synchronized(lock) {
            val f = file(ctx)
            records = if (f.exists()) HrvCsv.parse(f.readText()).first else emptyList()
        }
    }

    /** Saved measurements and the number of unreadable lines (for the backup). */
    fun stored(ctx: Context): Pair<List<HrvRecord>, Int> = synchronized(lock) {
        val f = file(ctx)
        if (f.exists()) HrvCsv.parse(f.readText()) else emptyList<HrvRecord>() to 0
    }

    /** Adds measurements from a backup; on the same timestamp the stored one stays. */
    fun mergeIn(ctx: Context, l: List<HrvRecord>) = synchronized(lock) {
        val f = file(ctx)
        val (cur, bad) = stored(ctx)
        if (bad > 0) f.copyTo(File(f.parentFile, HrvCsv.FILE + ".bak"), overwrite = true)
        val all = HrvCsv.merge(l, cur)
        if (all.size != cur.size) AtomicFileIo.writeText(f, HrvCsv.write(all))
        records = all
    }

    /** Adds, writes locally and syncs with the sync folder. Returns an error message (null = ok). */
    fun add(ctx: Context, r: HrvRecord): String? {
        synchronized(lock) {
            val f = file(ctx)
            val parsed = if (f.exists()) HrvCsv.parse(f.readText()) else null
            val cur = parsed?.first ?: emptyList()
            // Do not silently lose unreadable lines: back up the old file
            if (parsed != null && parsed.second > 0) f.copyTo(File(f.parentFile, HrvCsv.FILE + ".bak"), overwrite = true)
            val all = HrvCsv.merge(cur, listOf(r))
            AtomicFileIo.writeText(f, HrvCsv.write(all))
            records = all
        }
        return sync(ctx)
    }

    /** Blocking. Merges in the CSV from the sync folder and writes it back if it differs. */
    fun sync(ctx: Context): String? = try {
        val app = ctx.applicationContext
        val tree = CsvMirror.treeUri(app)
        if (tree == null) null else synchronized(lock) {
            val dir = IbdFolder.find(app, tree).let { it.dir ?: return@synchronized it.error?.resolve(app) }
            val (local, bad) = file(app).let { if (it.exists()) HrvCsv.parse(it.readText()) else emptyList<HrvRecord>() to 0 }
            if (bad > 0) file(app).let { it.copyTo(File(it.parentFile, HrvCsv.FILE + ".bak"), overwrite = true) }
            var all = local
            val problems = ArrayList<UiText>()
            CsvMirrorFile.sync(DocMirrorDir(app, dir), HrvCsv.FILE, { HrvCsv.parse(it) },
                { remote ->
                    all = HrvCsv.merge(remote, local)
                    if (all.size != local.size) { AtomicFileIo.writeText(file(app), HrvCsv.write(all)); records = all }
                }, { HrvCsv.write(all) }, problems)
            if (problems.isEmpty()) null else problems.joinResolved(ctx)
        }
    } catch (e: Exception) { ctx.getString(R.string.hrv_store_sync_failed, e.message ?: e.javaClass.simpleName) }

    sealed interface HcResult {
        data object Ok : HcResult
        data object NeedPermission : HcResult
        data class Skipped(val reason: UiText) : HcResult
    }

    /** RMSSD to Health Connect (idempotent via clientRecordId). */
    suspend fun writeToHealthConnect(ctx: Context, r: HrvRecord): HcResult {
        val app = ctx.applicationContext
        if (HealthConnectClient.getSdkStatus(app) != HealthConnectClient.SDK_AVAILABLE) return HcResult.Skipped(UiText(R.string.hrv_store_hc_unavailable))
        // Health Connect only accepts 1 … 200 ms; a value outside stays in the CSV but is not written
        if (r.s.rmssd < 1.0 || r.s.rmssd > 200.0)
            return HcResult.Skipped(UiText(R.string.hrv_store_hc_out_of_range, r.s.rmssd))
        val client = HealthConnectClient.getOrCreate(app)
        if (WRITE_PERMISSION !in client.permissionController.getGrantedPermissions()) return HcResult.NeedPermission
        return try {
            val t = Instant.ofEpochMilli(r.epochMs)
            val rec = HeartRateVariabilityRmssdRecord(
                time = t, zoneOffset = ZoneId.of(r.zoneId).rules.getOffset(t),
                heartRateVariabilityMillis = r.s.rmssd,
                metadata = Metadata.activelyRecorded(Device(type = Device.TYPE_CHEST_STRAP, manufacturer = "Polar", model = "H10"),
                    clientRecordId = "hrv-${r.epochMs}"),
            )
            client.insertRecords(listOf(rec)); HcResult.Ok
        } catch (e: Exception) { HcResult.Skipped(UiText(R.string.hrv_store_hc_error, e.message ?: e.javaClass.simpleName)) }
    }
}
