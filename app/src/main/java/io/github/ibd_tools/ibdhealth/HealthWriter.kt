package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.FhirResource
import androidx.health.connect.client.records.FhirVersion
import androidx.health.connect.client.records.MedicalResourceId
import androidx.health.connect.client.records.MedicalDataSource
import androidx.health.connect.client.records.MedicalResource
import androidx.health.connect.client.request.ReadMedicalResourcesInitialRequest
import androidx.health.connect.client.request.ReadMedicalResourcesPageRequest
import androidx.health.connect.client.request.CreateMedicalDataSourceRequest
import androidx.health.connect.client.request.UpsertMedicalResourceRequest
import kotlinx.coroutines.CancellationException

/** What a restore needs of [HealthWriter]. */
interface HcStore {
    suspend fun upsertWithIds(jsons: List<String>, allowOverwrite: Set<String> = emptySet(), compare: Boolean = true): HealthWriter.UpsertResult
    suspend fun readOwnMedications(): List<String>
}

/**
 * Writes reviewed report rows as FHIR Observations to Health Connect (Medical Records), into the viewer app's own
 * data source (Health Connect only allows writing to one's own sources). Resource IDs are
 * deterministic, so repeated imports cause no duplicates (HealthRepo prefers the app version for the same ID).
 */
class HealthWriter(private val context: Context) : HcStore {
    companion object {
        val WRITE = HealthPermission.PERMISSION_WRITE_MEDICAL_DATA
        private const val NAME = "IBD Health"
        private val BASE = Uri.parse(FlavorIds.FHIR_BASE + "fhir/")
    }

    private val client by lazy { HealthConnectClient.getOrCreate(context) }
    private val prefs by lazy { context.getSharedPreferences("hcwrite", Context.MODE_PRIVATE) }

    fun available(): Boolean =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE &&
            client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_PERSONAL_HEALTH_RECORD) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    suspend fun hasPermission(): Boolean = WRITE in client.permissionController.getGrantedPermissions()

    /** The source and whether it was only just created. */
    private suspend fun dataSource(): Pair<MedicalDataSource, Boolean> {
        prefs.getString("source_id", null)?.let { id ->
            client.getMedicalDataSources(listOf(id)).firstOrNull()?.let { return it to false }
        }
        val src = try {
            client.createMedicalDataSource(CreateMedicalDataSourceRequest(BASE, NAME, FhirVersion(4, 0, 1)))
        } catch (e: Exception) {
            // Name is unique per app: with an orphaned old source, fall back to a name with timestamp
            client.createMedicalDataSource(CreateMedicalDataSourceRequest(BASE, "$NAME ${System.currentTimeMillis() / 1000}", FhirVersion(4, 0, 1)))
        }
        prefs.edit().putString("source_id", src.id).apply()
        return src to true
    }

    data class UpsertResult(val written: Int, val failed: List<String>, val refs: List<HcRef>, /** IDs in [failed] whose stored value differs. */ val changed: Set<String> = emptySet())

    /** Writes (upsert). Returns: number written and error messages per rejected resource. */
    suspend fun upsert(jsons: List<String>): Pair<Int, List<String>> =
        upsertWithIds(jsons, jsons.map { org.json.JSONObject(it).optString("id") }.toSet()).let { it.written to it.failed }

    /**
     * Like [upsert], additionally returns the references (resource ID + source ID) of the written resources,
     * e.g. for deleting them later. An existing value of the same parameter and day that differs is never replaced silently:
     * it is reported in [UpsertResult.failed] unless its ID is in [allowOverwrite]. [compare] false: the caller has already left out what exists. The ID is the FHIR ID from the JSON (adopted unchanged by Health Connect).
     */
    override suspend fun upsertWithIds(jsons: List<String>, allowOverwrite: Set<String>, compare: Boolean): UpsertResult {
        val (src, fresh) = dataSource()
        var ok = 0
        val failed = ArrayList<String>()
        // ID = parameter + date: a value from another lab on the same day would overwrite the existing one
        // A new source is empty: nothing to read, and no permission needed for it
        val existing = if (fresh || !compare) emptyList() else try { readOwnObservations() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // Without the existing values an overwrite would go unnoticed: write nothing
            throw IllegalStateException(context.getString(R.string.health_writer_check_failed, e.message ?: e.javaClass.simpleName), e)
        }
        val changed = FhirBuild.changes(jsons, existing).associateBy { it.id } - allowOverwrite
        val colliding = FhirBuild.collisions(jsons, existing) - allowOverwrite + changed.keys
        // callers split at the first colon to get the resource ID, so it must stay the prefix
        for (id in colliding) failed += changed[id]?.let { context.getString(R.string.health_writer_changed, id, it.old, it.new) } ?: context.getString(R.string.health_writer_collision, id)
        val toWrite = if (colliding.isEmpty()) jsons else jsons.filter { org.json.JSONObject(it).optString("id") !in colliding }
        val refs = ArrayList<HcRef>()
        fun idOf(j: String) = org.json.JSONObject(j).optString("id")
        for (chunk in toWrite.chunked(50)) {
            try {
                client.upsertMedicalResources(chunk.map { UpsertMedicalResourceRequest(src.id, src.fhirVersion, it) })
                ok += chunk.size
                chunk.forEach { j -> idOf(j).takeIf { it.isNotEmpty() }?.let { refs += HcRef(it, src.id) } }
            } catch (e: Exception) {
                for (j in chunk) {
                    try {
                        client.upsertMedicalResources(listOf(UpsertMedicalResourceRequest(src.id, src.fhirVersion, j)))
                        ok++
                        idOf(j).takeIf { it.isNotEmpty() }?.let { refs += HcRef(it, src.id) }
                    } catch (e2: Exception) {
                        failed += "${idOf(j)}: ${e2.message}"
                    }
                }
            }
        }
        return UpsertResult(ok, failed, refs, changed.keys)
    }

    /**
     * Deletes resources from Health Connect, exclusively from our own data source (prefs source_id);
     * references to other sources are skipped and NOT counted as deleted.
     * Returns: requested / actually deleted / skipped; callers check [HcDeleteResult.complete].
     */
    suspend fun delete(refs: List<HcRef>): HcDeleteResult {
        val all = refs.distinctBy { it.sourceId to it.resourceId }
        if (all.isEmpty()) return HcDeleteResult(0, 0, 0)
        val own = prefs.getString("source_id", null) ?: throw IllegalStateException(context.getString(R.string.health_writer_no_own_source))
        val mine = all.filter { it.sourceId == own }
        var n = 0
        for (chunk in mine.chunked(50)) {
            client.deleteMedicalResources(chunk.map { MedicalResourceId(it.sourceId, FhirResource.FHIR_RESOURCE_TYPE_OBSERVATION, it.resourceId) })
            n += chunk.size
        }
        return HcDeleteResult(all.size, n, all.size - mine.size)
    }

    /**
     * Reads only lab results of our own data source (dataSourceIds filter), as FHIR JSON.
     * Empty if no source has been created yet (never written); resources of other apps are never read.
     */
    suspend fun readOwnObservations(): List<String> = readOwn(MedicalResource.MEDICAL_RESOURCE_TYPE_LABORATORY_RESULTS)
    override suspend fun readOwnMedications(): List<String> = readOwn(MedicalResource.MEDICAL_RESOURCE_TYPE_MEDICATIONS)

    /** Read permissions without which this device does not show the app its own entries; usually none, as writing implies reading them. */
    suspend fun missingReads(labs: Boolean, meds: Boolean): Set<String> {
        val granted = client.permissionController.getGrantedPermissions(); val out = HashSet<String>()
        suspend fun probe(p: String, read: suspend () -> Unit) { if (p !in granted) try { read() } catch (e: SecurityException) { out += p } catch (e: CancellationException) { throw e } catch (e: Exception) { } }
        if (labs) probe(HealthRepo.LAB) { readOwnObservations() }
        if (meds) probe(HealthRepo.MEDS) { readOwnMedications() }
        return out
    }

    private suspend fun readOwn(type: Int): List<String> {
        val id = prefs.getString("source_id", null) ?: return emptyList()
        if (client.getMedicalDataSources(listOf(id)).isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var resp = client.readMedicalResources(
            ReadMedicalResourcesInitialRequest(type, setOf(id), 1000))
        out += resp.medicalResources.map { it.fhirResource.data }
        while (resp.nextPageToken != null) {
            resp = client.readMedicalResources(ReadMedicalResourcesPageRequest(resp.nextPageToken!!, 1000))
            out += resp.medicalResources.map { it.fhirResource.data }
        }
        return out
    }
}
