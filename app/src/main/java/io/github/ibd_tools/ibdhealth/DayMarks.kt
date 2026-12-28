package io.github.ibd_tools.ibdhealth

import android.content.Context
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/** Says something about a whole calendar day that no diary entry can express. An unknown [kind] (newer version) is kept but not evaluated. */
data class DayMark(
    override val id: String, val day: LocalDate, val kind: String,
    override val modified: Long, override val deleted: Boolean = false,
) : Stamped {
    override fun emptied() = DayMark(id, LocalDate.EPOCH, "", modified, true)

    companion object {
        const val NO_STOOL = "kein_stuhl"
        const val SYMPTOM_FREE = "beschwerdefrei"
        fun toJson(e: DayMark): JSONObject = JSONObject().put("id", e.id).put("day", e.day.toString()).put("k", e.kind).put("m", e.modified).put("d", e.deleted)
        fun fromJson(o: JSONObject) = DayMark(o.getString("id"), LocalDate.parse(o.getString("day")), o.optString("k"), o.getLong("m"), o.optBoolean("d"))
        fun labelRes(kind: String) = when (kind) { NO_STOOL -> R.string.diary_no_stool; SYMPTOM_FREE -> R.string.diary_symptom_free; else -> R.string.diary_marks }

        val LIST: ExtraList<DayMark> = ExtraList("tage.json", R.string.diary_marks, ::fromJson, ::toJson, { it.day.toEpochDay() },
            { e, m, d -> e.copy(modified = m, deleted = d) }, { ctx, e -> ctx.getString(labelRes(e.kind)) to DATE_LONG.format(e.day) }) { Reminders.changed(it) }

        /** null = saved. Setting again revives the deleted mark, so that switching to and fro does not pile up deleted ones. */
        fun set(ctx: Context, day: LocalDate, kind: String, on: Boolean): UiText? {
            val same = LIST.core(ctx).all().filter { it.day == day && it.kind == kind }
            val live = same.filter { !it.deleted }
            return when {
                !on -> live.mapNotNull { LIST.delete(ctx, it.id) }.firstOrNull()
                live.isNotEmpty() -> null
                same.isNotEmpty() -> LIST.undoDelete(ctx, same.first().id)
                else -> LIST.put(ctx, DayMark(UUID.randomUUID().toString(), day, kind, 0))
            }
        }
    }
}

/** The marks that hold: an entry of the same day outweighs its mark, wherever the entry came from (widget, sync folder, backup). */
data class DayMarks(val noStool: Set<LocalDate> = emptySet(), val symptomFree: Set<LocalDate> = emptySet()) {
    companion object {
        val NONE = DayMarks()
        /** Blood, mucus or fatigue ends a symptom-free day too, whichever way it was recorded. Fatigue 0 („none“) does not. */
        fun of(marks: List<DayMark>, stools: List<StoolEntry>, symptoms: List<SymptomEntry>, fatigue: List<FatigueEntry> = emptyList()): DayMarks {
            fun days(kind: String) = marks.filter { !it.deleted && it.kind == kind }.mapTo(HashSet()) { it.day }
            return DayMarks(
                days(DayMark.NO_STOOL).also { d -> for (e in stools) if (!e.deleted) d -= StoolStats.localDate(e.time, e.zoneId) },
                days(DayMark.SYMPTOM_FREE).also { d ->
                    for (e in symptoms) if (!e.deleted) d -= StoolStats.localDate(e.time, e.zoneId)
                    d -= FindingDays.of(stools, symptoms).any
                    d -= Fatigue.daysWith(fatigue)
                })
        }
    }
}
