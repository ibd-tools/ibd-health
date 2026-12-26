package io.github.ibd_tools.ibdhealth

import android.content.Context
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/** The user's answer to a weight loss: intended or not, with the loss as it was shown. An unknown [kind] (newer version) is kept but not evaluated. */
data class WeightNote(
    override val id: String, val since: LocalDate, val until: LocalDate, val from: Double, val to: Double, val kind: String,
    override val modified: Long, override val deleted: Boolean = false,
) : Stamped {
    override fun emptied() = WeightNote(id, LocalDate.EPOCH, LocalDate.EPOCH, 0.0, 0.0, "", modified, true)

    /** Still about [l]? A loss that began after the answer, or that went on by more than the limit since, is a new question. */
    fun covers(l: WeightLoss) = !l.since.isAfter(until) && !until.isAfter(l.until) && l.to >= to * (1 - WEIGHT_LOSS_PCT / 100)

    companion object {
        const val INTENDED = "gewollt"
        const val UNINTENDED = "ungewollt"
        fun toJson(e: WeightNote): JSONObject = JSONObject().put("id", e.id).put("s", e.since.toString()).put("u", e.until.toString())
            .put("from", e.from).put("to", e.to).put("k", e.kind).put("m", e.modified).put("d", e.deleted)
        fun fromJson(o: JSONObject) = WeightNote(o.getString("id"), LocalDate.parse(o.getString("s")), LocalDate.parse(o.getString("u")),
            o.getDouble("from"), o.getDouble("to"), o.optString("k"), o.getLong("m"), o.optBoolean("d"))
        fun labelRes(kind: String) = when (kind) { INTENDED -> R.string.weight_intended; UNINTENDED -> R.string.weight_unintended; else -> R.string.weight_note }
        private fun kg(x: Double) = "%.1f".format(x)
        fun describe(ctx: Context, e: WeightNote): String = ctx.getString(R.string.weight_note_line,
            DATE_LONG.format(e.since), DATE_LONG.format(e.until), kg(e.from), kg(e.to), ctx.getString(labelRes(e.kind)))

        val LIST = ExtraList("gewicht.json", R.string.weight_note, ::fromJson, ::toJson, { it.until.toEpochDay() },
            { e, m, d -> e.copy(modified = m, deleted = d) }, { ctx, e -> ctx.getString(R.string.weight_note) to describe(ctx, e) })

        fun of(notes: List<WeightNote>, l: WeightLoss): WeightNote? = notes.filter { !it.deleted && it.covers(l) }.maxByOrNull { it.until }

        /** The entry to store for [kind]; an answer to the same loss is replaced, also a deleted one, so that switching does not pile up entries. */
        fun answer(all: List<WeightNote>, l: WeightLoss, kind: String, newId: () -> String = { UUID.randomUUID().toString() }): WeightNote {
            val same = of(all, l) ?: all.firstOrNull { it.deleted && !it.isEmptied && it.covers(l) }
            return WeightNote(same?.id ?: newId(), l.since, l.until, l.from, l.to, kind, same?.modified ?: 0)
        }
        /** null = saved. Choosing the current answer again takes it back. */
        fun toggle(ctx: Context, l: WeightLoss, kind: String): UiText? {
            val all = LIST.core(ctx).all(); val cur = of(all, l)
            return if (cur?.kind == kind) LIST.delete(ctx, cur.id) else LIST.put(ctx, answer(all, l, kind))
        }
        /** Answers whose loss overlaps the period, oldest first. */
        fun within(notes: List<WeightNote>, from: LocalDate, to: LocalDate) =
            notes.filter { !it.deleted && (it.kind == INTENDED || it.kind == UNINTENDED) && !it.until.isBefore(from) && !it.since.isAfter(to) }.sortedBy { it.until }
    }
}
