package io.github.ibd_tools.ibdhealth

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class RepeatUnit(val token: String, val chrono: ChronoUnit, @StringRes val label: Int, @PluralsRes val every: Int) {
    DAYS("d", ChronoUnit.DAYS, R.string.repeat_days, R.plurals.repeat_every_days), WEEKS("w", ChronoUnit.WEEKS, R.string.repeat_weeks, R.plurals.repeat_every_weeks),
    MONTHS("m", ChronoUnit.MONTHS, R.string.repeat_months, R.plurals.repeat_every_months), YEARS("y", ChronoUnit.YEARS, R.string.repeat_years, R.plurals.repeat_every_years);
}

/** An interval chosen by the user; [n] = 0: none. */
data class Repeat(val n: Int = 0, val unit: RepeatUnit = RepeatUnit.WEEKS) : java.io.Serializable {
    val on get() = n > 0
    /** The [k]-th date after [anchor]. Counted from the anchor, so that the 31st or 29 February comes back after a shorter month or year. */
    fun nth(anchor: LocalDate, k: Long): LocalDate = anchor.plus(k * n, unit.chrono)
    /** First date of the series that lies after [after]. */
    fun nextAfter(anchor: LocalDate, after: LocalDate): LocalDate {
        require(on)
        var k = maxOf(1L, unit.chrono.between(anchor, after) / n)
        while (!nth(anchor, k).isAfter(after)) k++
        return nth(anchor, k)
    }
    fun write(o: JSONObject): JSONObject = o.put("n", n).put("u", unit.token)
    companion object {
        const val MAX = 999
        /** An unknown unit (newer version) means no interval: a guessed one would give wrong dates. */
        fun read(o: JSONObject): Repeat = RepeatUnit.entries.firstOrNull { it.token == o.optString("u") }?.let { Repeat(o.optInt("n").coerceIn(0, MAX), it) } ?: Repeat()
        /** Input field: empty = no interval, null = not a usable number. */
        fun parse(text: String, unit: RepeatUnit): Repeat? = if (text.isBlank()) Repeat(0, unit) else text.trim().toIntOrNull()?.takeIf { it in 1..MAX }?.let { Repeat(it, unit) }
    }
}

/** A reminder set by the user. [anchor] = start of the repetition. */
data class Reminder(
    override val id: String, val title: String, val date: LocalDate, val time: LocalTime, val repeat: Repeat = Repeat(), val anchor: LocalDate = date,
    val lastDone: LocalDate? = null, /** Only without repetition. */ val finished: Boolean = false,
    /** Also enter it in the calendar of the device, see [CalendarSync]. */ val calendar: Boolean = false,
    override val modified: Long = 0, override val deleted: Boolean = false,
) : Stamped {
    override fun emptied() = Reminder(id, "", LocalDate.EPOCH, LocalTime.MIDNIGHT, modified = modified, deleted = true)

    /** The next date keeps the rhythm and lies after today; without repetition the reminder is finished. */
    fun done(today: LocalDate): Reminder =
        if (repeat.on) copy(date = repeat.nextAfter(anchor, maxOf(date, today)), lastDone = today) else copy(finished = true, lastDone = today)
    fun edited(title: String, date: LocalDate, time: LocalTime, repeat: Repeat) = copy(title = title, date = date, time = time, repeat = repeat,
        anchor = if (date != this.date || repeat != this.repeat) date else anchor, finished = finished && date == this.date && !repeat.on)

    companion object {
        const val FILE = "erinnerungen.json"
        fun toJson(e: Reminder): JSONObject = JSONObject().put("id", e.id).put("t", e.title).put("date", e.date.toString()).put("time", e.time.toString())
            .put("r", e.repeat.write(JSONObject())).put("a", e.anchor.toString()).put("done", e.lastDone?.toString() ?: "").put("f", e.finished)
            .put("cal", e.calendar).put("m", e.modified).put("d", e.deleted)
        fun fromJson(o: JSONObject): Reminder {
            val date = LocalDate.parse(o.getString("date"))
            return Reminder(o.getString("id"), o.optString("t"), date, time(o), o.optJSONObject("r")?.let(Repeat::read) ?: Repeat(), day(o, "a") ?: date,
                day(o, "done"), o.optBoolean("f"), o.optBoolean("cal"), o.optLong("m"), o.optBoolean("d"))
        }
        val DEFAULT_TIME: LocalTime = LocalTime.of(9, 0)
        internal fun time(o: JSONObject) = o.optString("time").takeIf { it.isNotEmpty() }?.let(LocalTime::parse) ?: DEFAULT_TIME
        private fun day(o: JSONObject, k: String) = o.optString(k).takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
    }
}

/**
 * Date on which the dose of a medication changes, e.g. of tablets after the first weeks: an ordinary reminder with an ID that belongs to the
 * medication. The induction of [DosePlan] does not fit there, as it counts single doses and would replace the daily rhythm.
 */
object DoseChange {
    fun id(medication: String) = "dose-change:$medication"
    /** The date to show in the form; one that is done belongs to the past. */
    fun date(old: Reminder?): LocalDate? = old?.takeIf { !it.finished }?.date
    /** The reminder to store for [date], or null if there is nothing to store. A changed time or calendar entry stays. */
    fun edited(old: Reminder?, medication: String, title: String, date: LocalDate?): Reminder? = when {
        date == null || date == date(old) && title == old?.title -> null
        old == null -> Reminder(id(medication), title, date, Reminder.DEFAULT_TIME)
        else -> old.edited(title, date, old.time, Repeat()).copy(finished = false)
    }
}

/**
 * Something to be reminded of at [at] (local time wherever the device is). [dose]: the next dose of the medication [title].
 * [daily]: goes by the calendar and comes back anyway, so it is never shown as overdue.
 * [day]: only for the daily check-in, the day it asks about. [silent]: needs no notification, but counts as told once its time has come.
 */
data class Due(val id: String, val title: String, val at: LocalDateTime, val dose: Boolean = false, val daily: Boolean = false,
               val day: LocalDate? = null, val silent: Boolean = false) {
    /** Told once per appointment; without the time zone, so that travelling west does not repeat it. The check-in is told once per day, also if its time is changed. */
    val token get() = if (day != null) id else "$id|$at"
    /** A time skipped by daylight saving moves forward, one that occurs twice means the first. */
    fun millis(zone: ZoneId): Long = at.atZone(zone).toInstant().toEpochMilli()
}

object ReminderCore {
    /** What the notification names. With the app lock on nothing: notifications are also open to whoever holds the unlocked phone. */
    fun shownTitle(d: Due, locked: Boolean): String? = d.title.takeUnless { locked }

    fun dues(l: List<Reminder>): List<Due> = l.filter { !it.deleted && !it.finished }.map { Due(it.id, it.title, it.date.atTime(it.time)) }

    data class Step(val notify: List<Due>, val told: Set<String>, /** When to wake up next; 0 = not at all. */ val alarm: Long, /** IDs whose time has come. */ val past: Set<String>)
    /**
     * What to announce now and when to look again. [quiet]: after an entry was changed or a backup was restored; then only what the pending [alarm]
     * was meant for is announced, everything else that is past just counts as told and is shown as overdue in the app.
     * [complete] false: a list could not be read, so nothing is forgotten.
     */
    fun step(dues: List<Due>, now: Long, zone: ZoneId, told: Set<String>, alarm: Long, quiet: Boolean, complete: Boolean = true): Step {
        val (past, future) = dues.partition { it.millis(zone) <= now }
        // A check-in that comes much too late is left out: the day is over
        val fresh = past.filter { it.token !in told && !it.silent && (it.day == null || now - it.millis(zone) <= CheckIn.LATE_MS) }
        // Of several missed times of the same thing only the latest
        val notify = (if (quiet) fresh.filter { alarm in 1..now && it.millis(zone) >= alarm } else fresh).groupBy { it.id }.map { (_, l) -> l.maxBy { it.at } }
        val all = told + past.map { it.token }
        return Step(notify, if (complete) all intersect dues.mapTo(HashSet()) { it.token } else all, future.minOfOrNull { it.millis(zone) } ?: 0, past.filter { !it.silent }.mapTo(HashSet()) { it.id })
    }
}
