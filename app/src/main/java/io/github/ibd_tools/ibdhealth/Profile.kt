package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import org.json.JSONObject
import java.time.LocalDate

/** The fields of the profile; all free text, deliberately without a classification or presets. [key] is used in the file. */
enum class ProfileField(val key: String, @StringRes val label: Int) {
    DIAGNOSIS("diagnosis", R.string.profile_diagnosis), EXTENT("extent", R.string.profile_extent),
    SURGERIES("surgeries", R.string.profile_surgeries), OUTSIDE_GUT("outside_gut", R.string.profile_outside_gut),
    ALLERGIES("allergies", R.string.profile_allergies), VACCINATIONS("vaccinations", R.string.profile_vaccinations),
}

/** The one profile of the illness. [asOf] is the day the content was last changed by the user (not by restoring). */
data class Profile(
    override val id: String, val values: Map<ProfileField, String>, val asOf: LocalDate,
    override val modified: Long, override val deleted: Boolean = false,
) : Stamped {
    override fun emptied() = Profile(id, emptyMap(), LocalDate.EPOCH, modified, true)

    /** One "label: value" per field; a field left empty is printed as not recorded, so that it is not read as "none". */
    fun lines(missing: String, label: (ProfileField) -> String): List<String> =
        ProfileField.entries.map { "${label(it)}: ${values[it]?.ifBlank { null } ?: missing}" }

    companion object {
        const val ID = "steckbrief"
        fun of(input: Map<ProfileField, String>, asOf: LocalDate) =
            Profile(ID, input.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }, asOf, 0)
        fun toJson(e: Profile): JSONObject = JSONObject().put("id", e.id).put("as_of", e.asOf.toString()).put("m", e.modified).put("d", e.deleted)
            .also { o -> e.values.forEach { (f, v) -> o.put(f.key, v) } }
        fun fromJson(o: JSONObject) = Profile(o.getString("id"),
            ProfileField.entries.associateWith { o.optString(it.key) }.filterValues { it.isNotEmpty() },
            o.optString("as_of").takeIf { it.isNotEmpty() }?.let(LocalDate::parse) ?: LocalDate.EPOCH, o.getLong("m"), o.optBoolean("d"))

        val list = ExtraList("steckbrief.json", R.string.profile_title, ::fromJson, ::toJson, { it.asOf.toEpochDay() },
            { e, m, d -> e.copy(modified = m, deleted = d) },
            { ctx, e -> ctx.getString(R.string.profile_title) to DATE_LONG.format(e.asOf) })
    }
}
