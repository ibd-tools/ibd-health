package io.github.ibd_tools.ibdhealth

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/** A question for the next appointment. [created] = epoch millis. */
data class Question(
    override val id: String, val text: String, val created: Long, val done: Boolean,
    override val modified: Long, override val deleted: Boolean = false,
) : Stamped {
    override fun emptied() = Question(id, "", 0, false, modified, true)

    companion object {
        fun toJson(e: Question): JSONObject = JSONObject().put("id", e.id).put("t", e.text).put("c", e.created).put("done", e.done)
            .put("m", e.modified).put("d", e.deleted)
        fun fromJson(o: JSONObject) = Question(o.getString("id"), o.optString("t"), o.optLong("c"), o.optBoolean("done"), o.getLong("m"), o.optBoolean("d"))

        /** Open questions in the order they were written down. */
        fun open(l: List<Question>) = l.filter { !it.deleted && !it.done }.sortedWith(compareBy({ it.created }, { it.id }))
        fun done(l: List<Question>) = l.filter { !it.deleted && it.done }.sortedWith(compareByDescending<Question> { it.created }.thenBy { it.id })

        val list = ExtraList("fragen.json", R.string.questions_title, ::fromJson, ::toJson, { it.created }, { e, m, d -> e.copy(modified = m, deleted = d) },
            { _, e -> e.text to DATE_LONG.format(Instant.ofEpochMilli(e.created).atZone(ZoneId.systemDefault())) })
    }
}
