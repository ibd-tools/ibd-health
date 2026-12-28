package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import org.json.JSONObject
import java.time.LocalDate

/** The free-text fields of the profile. SURGERIES is only shown where it was filled in before [PastEvent] existed. [key] is used in the file. */
enum class ProfileField(val key: String, @StringRes val label: Int) {
    DIAGNOSIS("diagnosis", R.string.profile_diagnosis), EXTENT("extent", R.string.profile_extent),
    SURGERIES("surgeries", R.string.profile_surgeries), OUTSIDE_GUT("outside_gut", R.string.profile_outside_gut),
    ALLERGIES("allergies", R.string.profile_allergies), VACCINATIONS("vaccinations", R.string.profile_vaccinations),
}

/** The one profile of the illness. [asOf] is the day the content was last changed by the user (not by restoring). */
data class Profile(
    override val id: String, val values: Map<ProfileField, String>, val asOf: LocalDate,
    override val modified: Long, override val deleted: Boolean = false,
    /** Also tells the text recognition which printed date is never the date of a report. */
    val birth: LocalDate? = null,
) : Stamped {
    val isBlank get() = values.isEmpty() && birth == null
    override fun emptied() = Profile(id, emptyMap(), LocalDate.EPOCH, modified, true)

    /** One "label: value" per field; a field left empty is printed as not recorded, so that it is not read as "none". */
    fun lines(missing: String, skip: Set<ProfileField> = emptySet(), label: (ProfileField) -> String): List<String> =
        ProfileField.entries.filter { it !in skip }.map { "${label(it)}: ${values[it]?.ifBlank { null } ?: missing}" }

    companion object {
        const val ID = "steckbrief"
        fun of(input: Map<ProfileField, String>, asOf: LocalDate, birth: LocalDate? = null) =
            Profile(ID, input.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }, asOf, 0, birth = birth)
        fun current(ctx: android.content.Context): Profile? = list.entries(ctx).firstOrNull { it.id == ID }

        private val DAY_FIRST = Regex("""(\d{1,2})[./ -]+(\d{1,2})[./ -]+(\d{4})""")
        /** Typed date of birth, day first as the label says, or year first with dashes; null = none or impossible. */
        fun birthOf(text: String, today: LocalDate): LocalDate? = runCatching {
            DAY_FIRST.matchEntire(text.trim())?.let { m -> val (d, mo, y) = m.destructured; LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) } ?: LocalDate.parse(text.trim())
        }.getOrNull()?.takeIf { it.year >= 1900 && !it.isAfter(today) }
        fun birthText(d: LocalDate) = "%02d.%02d.%04d".format(java.util.Locale.ROOT, d.dayOfMonth, d.monthValue, d.year)
        fun toJson(e: Profile): JSONObject = JSONObject().put("id", e.id).put("as_of", e.asOf.toString()).put("m", e.modified).put("d", e.deleted)
            .also { o -> e.birth?.let { o.put("birth", it.toString()) }; e.values.forEach { (f, v) -> o.put(f.key, v) } }
        fun fromJson(o: JSONObject) = Profile(o.getString("id"),
            ProfileField.entries.associateWith { o.optString(it.key) }.filterValues { it.isNotEmpty() },
            o.optString("as_of").takeIf { it.isNotEmpty() }?.let(LocalDate::parse) ?: LocalDate.EPOCH, o.getLong("m"), o.optBoolean("d"),
            o.optString("birth").takeIf { it.isNotEmpty() }?.let(LocalDate::parse))

        val list = ExtraList("steckbrief.json", R.string.profile_title, ::fromJson, ::toJson, { it.asOf.toEpochDay() },
            { e, m, d -> e.copy(modified = m, deleted = d) },
            { ctx, e -> ctx.getString(R.string.profile_title) to DATE_LONG.format(e.asOf) })
    }
}
