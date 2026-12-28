package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.annotation.StringRes
import org.json.JSONObject

/** Operations and complications of the past. [token] is stored and must never change; [lasts]: can still be there today. */
enum class PastKind(val token: String, @StringRes val label: Int, val surgery: Boolean, val lasts: Boolean = false) {
    COLECTOMY("kolektomie", R.string.past_colectomy, true),
    ILEOCAECAL("ileozoekal", R.string.past_ileocaecal, true),
    SMALL_BOWEL("duenndarm", R.string.past_small_bowel, true),
    LARGE_BOWEL("dickdarm", R.string.past_large_bowel, true),
    POUCH("pouch", R.string.past_pouch, true, lasts = true),
    STOMA("stoma", R.string.past_stoma, true, lasts = true),
    FISTULA_SURGERY("fistel_op", R.string.past_fistula_surgery, true),
    STRICTUREPLASTY("strikturoplastik", R.string.past_strictureplasty, true),
    OTHER_SURGERY("op", R.string.past_other_surgery, true),
    FISTULA("fistel", R.string.past_fistula, false, lasts = true),
    ABSCESS("abszess", R.string.past_abscess, false, lasts = true),
    STENOSIS("stenose", R.string.past_stenosis, false, lasts = true),
    ASUC("asuc", R.string.past_asuc, false),
    MEGACOLON("megakolon", R.string.past_megacolon, false),
    PERFORATION("perforation", R.string.past_perforation, false),
    POUCHITIS("pouchitis", R.string.past_pouchitis, false, lasts = true),
    OTHER("andere", R.string.past_other, false, lasts = true);

    companion object { fun of(token: String) = entries.firstOrNull { it.token == token } }
}

/** One operation or complication. [kind] is kept as text, so that a kind added by a newer version survives. */
data class PastEvent(
    override val id: String, val kind: String, val year: Int?, val ongoing: Boolean, val note: String,
    override val modified: Long, override val deleted: Boolean = false,
) : Stamped {
    override fun emptied() = PastEvent(id, "", null, false, "", modified, true)
    val known get() = PastKind.of(kind)

    fun line(ctx: Context): String = listOfNotNull(year?.toString(), ctx.getString((known ?: PastKind.OTHER).label),
        if (ongoing) ctx.getString(R.string.past_ongoing) else null, note.ifBlank { null }).joinToString(" · ")

    companion object {
        fun toJson(e: PastEvent): JSONObject = JSONObject().put("id", e.id).put("k", e.kind).put("y", e.year ?: 0).put("o", e.ongoing).put("n", e.note)
            .put("m", e.modified).put("d", e.deleted)
        fun fromJson(o: JSONObject) = PastEvent(o.getString("id"), o.optString("k"), o.optInt("y").takeIf { it > 0 }, o.optBoolean("o"), o.optString("n"),
            o.getLong("m"), o.optBoolean("d"))

        /** Oldest first, without a year at the end. */
        fun sorted(l: List<PastEvent>) = l.filter { !it.deleted }.sortedWith(compareBy<PastEvent> { it.year ?: Int.MAX_VALUE }.thenBy { it.modified })

        private val REMOVED = setOf(PastKind.COLECTOMY, PastKind.ILEOCAECAL, PastKind.SMALL_BOWEL, PastKind.LARGE_BOWEL)
        /** Stool counts mean something else then: part of the bowel removed, or a pouch or stoma that is still there. */
        fun changesStools(l: List<PastEvent>) = l.any { !it.deleted && (it.known in REMOVED || it.ongoing && (it.known == PastKind.POUCH || it.known == PastKind.STOMA)) }

        val LIST = ExtraList("vorgeschichte.json", R.string.past_title, ::fromJson, ::toJson, { (it.year ?: 0).toLong() },
            { e, m, d -> e.copy(modified = m, deleted = d) }, { ctx, e -> ctx.getString(R.string.past_title) to e.line(ctx) })
    }
}
