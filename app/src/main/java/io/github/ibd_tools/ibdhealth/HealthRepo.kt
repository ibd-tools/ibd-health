package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.MedicalResource
import androidx.health.connect.client.request.GetMedicalDataSourcesRequest
import androidx.health.connect.client.request.ReadMedicalResourcesInitialRequest
import androidx.health.connect.client.request.ReadMedicalResourcesPageRequest

/** Reads lab values (Observation) and therapies (MedicationStatement) from Health Connect. Read-only. */
class HealthRepo(private val context: Context) {

    companion object {
        val LAB = HealthPermission.PERMISSION_READ_MEDICAL_DATA_LABORATORY_RESULTS
        val MEDS = HealthPermission.PERMISSION_READ_MEDICAL_DATA_MEDICATIONS
        val PERMISSIONS = setOf(LAB, MEDS)
        private const val PAGE = 1000
    }

    enum class Status { OK, NOT_INSTALLED, UPDATE_REQUIRED, NO_MEDICAL_RECORDS }

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    fun status(): Status = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_UNAVAILABLE -> Status.NOT_INSTALLED
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Status.UPDATE_REQUIRED
        else -> if (client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_PERSONAL_HEALTH_RECORD) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) Status.OK else Status.NO_MEDICAL_RECORDS
    }

    suspend fun granted(): Set<String> = client.permissionController.getGrantedPermissions()

    /** All resources of one type as FHIR JSON with Health Connect identity, page by page across all data sources. */
    private suspend fun readAll(type: Int): List<Fhir.HcResource> {
        val ownId = context.getSharedPreferences("hcwrite", Context.MODE_PRIVATE).getString("source_id", null)
        val out = ArrayList<Fhir.HcResource>()
        fun add(list: List<MedicalResource>) {
            list.mapTo(out) {
                val src = it.id.dataSourceId
                Fhir.HcResource(it.fhirResource.data, HcRef(it.id.fhirResourceId, src), ownId != null && src == ownId)
            }
        }
        var resp = client.readMedicalResources(ReadMedicalResourcesInitialRequest(type, emptySet(), PAGE))
        add(resp.medicalResources)
        while (resp.nextPageToken != null) {
            resp = client.readMedicalResources(ReadMedicalResourcesPageRequest(resp.nextPageToken!!, PAGE))
            add(resp.medicalResources)
        }
        // Same FHIR ID from several data sources: the version from our own source wins (including its Ref)
        return Fhir.dedupe(out)
    }

    /** How many of the resources [ids] just deleted from the own source this app still finds in another one (earlier installation). */
    suspend fun elsewhere(ids: Set<String>): Int = try {
        if (LAB !in granted()) 0 else readAll(MedicalResource.MEDICAL_RESOURCE_TYPE_LABORATORY_RESULTS).count { it.ref?.resourceId in ids && FhirBuild.SOURCE_TAG in it.json }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { 0 }

    /** FHIR JSON of all lab results and medications for the backup; [complete] = lab results may be read. Without the permission for medications, the user left them out on purpose. */
    class Raw(val labs: List<String>, val meds: List<String>, val complete: Boolean)

    suspend fun rawResources(): Raw {
        if (status() != Status.OK) return Raw(emptyList(), emptyList(), false)
        val g = granted()
        return Raw(
            if (LAB in g) readAll(MedicalResource.MEDICAL_RESOURCE_TYPE_LABORATORY_RESULTS).map { it.json } else emptyList(),
            if (MEDS in g) readAll(MedicalResource.MEDICAL_RESOURCE_TYPE_MEDICATIONS).map { it.json } else emptyList(),
            LAB in g,
        )
    }

    suspend fun load(): LabData {
        val g = granted()
        val labs = if (LAB in g) readAll(MedicalResource.MEDICAL_RESOURCE_TYPE_LABORATORY_RESULTS) else emptyList()
        val meds = if (MEDS in g) readAll(MedicalResource.MEDICAL_RESOURCE_TYPE_MEDICATIONS) else emptyList()
        val sources = runCatching {
            client.getMedicalDataSources(GetMedicalDataSourcesRequest(emptyList()))
                .joinToString("\n") { "• ${it.displayName} (${it.packageName})" }
        }.getOrElse { context.getString(R.string.health_repo_sources_unreadable, "${it.message}") }
        val res = context.resources
        val diag = context.getString(
            R.string.health_repo_diagnostics,
            g.filter { "MEDICAL" in it }.joinToString { it.substringAfterLast('.') },
            res.getQuantityString(R.plurals.health_repo_lab_results, labs.size, labs.size),
            res.getQuantityString(R.plurals.health_repo_medications, meds.size, meds.size),
            sources.ifEmpty { context.getString(R.string.health_repo_no_sources) },
        )
        return Fhir.parseResources(labs, meds).copy(diagnostics = diag)
    }
}
