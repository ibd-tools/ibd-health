package io.github.ibd_tools.ibdhealth

import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object LocalLabImportIdentity {
    private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT)

    fun dateIso(dateDdMmYyyy: String): String =
        LocalDate.parse(dateDdMmYyyy, dateFormat).toString()

    fun fingerprint(laboratory: String, dateDdMmYyyy: String, rows: List<BefundRow>): String {
        val reportRows = rows.map { row ->
            canonical(
                listOf(
                    row.name,
                    row.wert,
                    row.flag,
                    row.referenz,
                    row.einheit,
                    row.ziel,
                    row.labor.ifBlank { laboratory },
                    if (row.manuell) "manuell" else "",
                ),
            )
        }.sorted()
        val fields = listOf(laboratory, dateIso(dateDdMmYyyy)) + reportRows
        val canonical = canonical(fields)
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    private fun canonical(fields: List<String>): String =
        buildString {
            fields.forEach { field -> append(field.length).append(':').append(field) }
        }

    internal fun canonicalFields(fields: List<String>): String = canonical(fields)
}
