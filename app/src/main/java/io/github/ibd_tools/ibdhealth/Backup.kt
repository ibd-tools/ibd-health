package io.github.ibd_tools.ibdhealth

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup file with all app data: a zip of JSON/CSV files plus manifest.json with a SHA-256 per file.
 * Pure (no Android), so the round trip is testable. [decode] either returns everything or throws; nothing is half-read.
 */
object Backup {
    const val FORMAT = "ibd-health-backup"
    const val VERSION = 1
    private const val MANIFEST = "manifest.json"
    private const val MAX_ENTRY = 64 * 1024 * 1024

    enum class Reason { NOT_A_BACKUP, NEWER_VERSION, DAMAGED }
    class BackupException(val reason: Reason, detail: String = "") : Exception("$reason $detail".trim())

    /** One report of the local lab database: columns by name (String, Long, Double or null). */
    data class LabReport(val fields: Map<String, Any?>, val rows: List<Map<String, Any?>>)

    data class Data(
        val stools: List<StoolEntry> = emptyList(),
        val symptoms: List<SymptomEntry> = emptyList(),
        val flares: List<Flare> = emptyList(),
        val hrv: List<HrvRecord> = emptyList(),
        val batches: List<Batch> = emptyList(),
        val reports: List<LabReport> = emptyList(),
        /** Preference file → key → value (String, Int, Long, Float, Boolean or Set<String>). */
        val prefs: Map<String, Map<String, Any>> = emptyMap(),
        /** FHIR JSON of the lab results and medications in Health Connect. */
        val hcLabs: List<String> = emptyList(),
        val hcMeds: List<String> = emptyList(),
        /** Name table of the exporting app (format of mapping.csv), empty if there is none beyond the bundled one. */
        val mapping: String = "",
    )

    data class Loaded(val app: String, val createdMillis: Long, val data: Data)

    fun encode(d: Data, app: String, createdMillis: Long): ByteArray {
        val files = linkedMapOf(
            "stools.json" to arr(d.stools) { StoolCore.stoolToJson(it) },
            "symptoms.json" to arr(d.symptoms) { StoolCore.symptomToJson(it) },
            "flares.json" to arr(d.flares) { FlareCore.toJson(it) },
            "hrv.csv" to HrvCsv.write(d.hrv),
            "import_log.json" to arr(d.batches) { ImportLogCore.toJson(it) },
            "lab_reports.json" to arr(d.reports) { r ->
                JSONObject().put("report", fields(r.fields)).put("rows", JSONArray().also { a -> r.rows.forEach { a.put(fields(it)) } })
            },
            "settings.json" to JSONObject().also { o -> d.prefs.forEach { (f, m) -> o.put(f, prefsToJson(m)) } }.toString(),
            "health_connect_labs.json" to arr(d.hcLabs) { it },
            "health_connect_medications.json" to arr(d.hcMeds) { it },
            "mapping.csv" to d.mapping,
        ).mapValues { it.value.toByteArray(Charsets.UTF_8) }
        val hashes = JSONObject().also { h -> files.forEach { (n, b) -> h.put(n, sha256(b)) } }
        val manifest = JSONObject().put("format", FORMAT).put("version", VERSION).put("app", app).put("created", createdMillis).put("files", hashes)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            put(MANIFEST, manifest.toString(1).toByteArray(Charsets.UTF_8))
            files.forEach { (n, b) -> put(n, b) }
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): Loaded {
        val files = HashMap<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                while (true) { val e = z.nextEntry ?: break; if (!e.isDirectory) files[e.name] = readLimited(z) }
            }
        } catch (e: Exception) { throw BackupException(if (files.containsKey(MANIFEST)) Reason.DAMAGED else Reason.NOT_A_BACKUP, e.message.orEmpty()) }
        val manifest = try { JSONObject(String(files[MANIFEST] ?: throw BackupException(Reason.NOT_A_BACKUP), Charsets.UTF_8)) }
            catch (e: org.json.JSONException) { throw BackupException(Reason.NOT_A_BACKUP) }
        if (manifest.optString("format") != FORMAT) throw BackupException(Reason.NOT_A_BACKUP)
        if (manifest.optInt("version") > VERSION) throw BackupException(Reason.NEWER_VERSION)
        try {
            val hashes = manifest.getJSONObject("files")
            fun text(n: String): String {
                val b = files[n] ?: throw BackupException(Reason.DAMAGED, n)
                if (sha256(b) != hashes.getString(n)) throw BackupException(Reason.DAMAGED, n)
                return String(b, Charsets.UTF_8)
            }
            fun objects(n: String): List<JSONObject> = JSONArray(text(n)).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            fun strings(n: String): List<String> = JSONArray(text(n)).let { a -> (0 until a.length()).map { a.getString(it) } }
            val hrv = HrvCsv.parse(text("hrv.csv"))
            if (hrv.second > 0) throw BackupException(Reason.DAMAGED, "hrv.csv")
            val prefs = JSONObject(text("settings.json"))
            return Loaded(manifest.optString("app"), manifest.getLong("created"), Data(
                stools = objects("stools.json").map { StoolCore.stoolFromJson(it) },
                symptoms = objects("symptoms.json").map { StoolCore.symptomFromJson(it) },
                flares = objects("flares.json").map { FlareCore.fromJson(it) },
                hrv = hrv.first,
                batches = objects("import_log.json").map { ImportLogCore.fromJson(it) },
                reports = objects("lab_reports.json").map { o ->
                    val rows = o.getJSONArray("rows")
                    LabReport(toMap(o.getJSONObject("report")), (0 until rows.length()).map { toMap(rows.getJSONObject(it)) })
                },
                prefs = prefs.keys().asSequence().associateWith { prefsFromJson(prefs.getJSONObject(it)) },
                hcLabs = strings("health_connect_labs.json"),
                hcMeds = strings("health_connect_medications.json"),
                mapping = text("mapping.csv"),
            ))
        } catch (e: BackupException) { throw e }
        catch (e: Exception) { throw BackupException(Reason.DAMAGED, e.message.orEmpty()) }
    }

    private fun <T> arr(l: List<T>, f: (T) -> Any): String = JSONArray().also { a -> l.forEach { a.put(f(it)) } }.toString()
    private fun fields(m: Map<String, Any?>) = JSONObject().also { o -> m.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } }
    private fun toMap(o: JSONObject): Map<String, Any?> = o.keys().asSequence().associateWith { k ->
        when (val v = o.get(k)) { JSONObject.NULL -> null; is Int -> v.toLong(); is Number -> if (v is Long) v else v.toDouble(); else -> v }
    }

    /** Values as text with a type letter, so that Int/Long/Float come back as exactly the stored type. */
    private fun prefsToJson(m: Map<String, Any>) = JSONObject().also { o ->
        m.forEach { (k, v) ->
            val t = when (v) { is String -> "s"; is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is Set<*> -> "S"; else -> return@forEach }
            o.put(k, JSONObject().put("t", t).put("v", if (v is Set<*>) JSONArray(v.map { it.toString() }.sorted()) else v.toString()))
        }
    }

    private fun prefsFromJson(o: JSONObject): Map<String, Any> = o.keys().asSequence().associateWith { k ->
        val e = o.getJSONObject(k)
        when (e.getString("t")) {
            "s" -> e.getString("v"); "b" -> e.getString("v").toBooleanStrict(); "i" -> e.getString("v").toInt()
            "l" -> e.getString("v").toLong(); "f" -> e.getString("v").toFloat()
            "S" -> e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
            else -> throw IllegalArgumentException("type of $k")
        }
    }

    private fun readLimited(s: InputStream): ByteArray {
        val out = ByteArrayOutputStream(); val buf = ByteArray(16384)
        while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > MAX_ENTRY) throw IllegalStateException("too large") }
        return out.toByteArray()
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
