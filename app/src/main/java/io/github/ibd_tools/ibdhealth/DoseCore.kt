package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs

/** One medication as shown under „Medications“: an own entry ([id]) or a period that exists only in Health Connect. */
data class Med(val id: String?, val name: String, val start: LocalDate, val end: LocalDate?, val replaces: String = "", val form: Route? = null) {
    val key get() = TherapyEntry.key(name, start)
    /** What a [DosePlan] remembers. An own entry keeps its ID, and the Health Connect period it corrects, whatever is changed later. */
    val refs: List<String> get() = if (id == null) listOf(key) else listOf(replaces, id).filter { it.isNotEmpty() }

    fun current(today: LocalDate) = end?.isBefore(today) != true

    /** Health Connect may hold several records with the same name and start (e.g. another dosage): one medication here. */
    fun same(o: Med) = if (id != null) id == o.id else o.id == null && key == o.key

    companion object {
        fun all(hc: List<Therapy>, own: List<TherapyEntry>): List<Med> {
            val mine = own.filter { !it.deleted }; val keys = mine.flatMapTo(HashSet()) { listOf(it.replaces, TherapyEntry.key(it.name, it.start)) }
            return hc.filter { TherapyEntry.key(it.name, it.start) !in keys }.map { Med(null, it.name, it.start, it.end) } + mine.map { Med(it.id, it.name, it.start, it.end, it.replaces, it.form) }
        }
    }
}

/** How a medication is given. Chosen by the user, never derived from the name. */
enum class Route(val token: String, @StringRes val label: Int) {
    ORAL("po", R.string.route_oral), SC("sc", R.string.route_sc), IV("iv", R.string.route_iv),
    SUPPOSITORY("supp", R.string.route_suppository), FOAM("foam", R.string.route_foam), ENEMA("enema", R.string.route_enema);
    /** Usually taken daily, possibly several times. */
    val byHand get() = this != SC && this != IV
    companion object { /** null for an unknown one (newer version). */ fun of(t: String) = entries.firstOrNull { it.token == t } }
}

/**
 * First doses at fixed distances from [start]: [weeks], e.g. 0, 2, 6; ascending, beginning with 0. [then]: week of the first dose
 * after them, if its distance is not that of the rhythm; null = rhythm from the last one on.
 */
data class Induction(val start: LocalDate, val weeks: List<Int>, val route: Route? = null, val then: Int? = null) {
    fun date(week: Int): LocalDate = start.plusWeeks(week.toLong())

    enum class Problem(@StringRes val text: Int) {
        NUMBERS(R.string.scheme_bad_numbers), ZERO(R.string.scheme_bad_zero), DOUBLE(R.string.scheme_bad_double), ORDER(R.string.scheme_bad_order), LONG(R.string.scheme_bad_long)
    }
    companion object {
        const val MAX_POINTS = 20
        fun problem(n: List<Int>): Problem? = when {
            n.isEmpty() || n.any { it < 0 } -> Problem.NUMBERS
            n.size != n.toSet().size -> Problem.DOUBLE
            n != n.sorted() -> Problem.ORDER
            n.first() != 0 -> Problem.ZERO
            n.size > MAX_POINTS || n.last() > Repeat.MAX -> Problem.LONG
            else -> null
        }
        /** Reads a list like „0, 2, 6“; the second value says what is wrong with it. */
        fun parse(text: String): Pair<List<Int>, Problem?> {
            val n = text.trim().split(Regex("\\s*[,;]\\s*|\\s+")).map { it.toIntOrNull() ?: return emptyList<Int>() to if (it.isNotEmpty() && it.all(Char::isDigit)) Problem.LONG else Problem.NUMBERS }
            return n to problem(n)
        }
        /** null if absent or not usable: a scheme read only in part would give wrong dates. */
        fun read(o: JSONObject?): Induction? = runCatching {
            val a = o!!.getJSONArray("w"); val weeks = (0 until a.length()).map { a.getInt(it) }
            require(problem(weeks) == null)
            Induction(LocalDate.parse(o.getString("s")), weeks, Route.of(o.optString("r")), o.optInt("t").takeIf { it > weeks.last() && it <= Repeat.MAX })
        }.getOrNull()
        fun write(i: Induction): JSONObject = JSONObject().put("s", i.start.toString()).put("w", JSONArray(i.weeks)).put("r", i.route?.token ?: "").also { o -> i.then?.let { o.put("t", it) } }
    }
}

/**
 * Links doses to a medication ([refs], see [Med.refs]) and holds the rhythm the user entered. [name] = last known name of the medication.
 * [days]: fixed days of the week, only with a weekly rhythm. [times]: when to remind; [perDay] counts only with a daily rhythm. [route] is the one after the [induction], which may have its own.
 */
data class DosePlan(
    override val id: String, val refs: List<String>, val name: String, val every: Repeat = Repeat(), val remind: Boolean = false, val times: List<LocalTime> = emptyList(),
    val perDay: Int = 1, val route: Route? = null, val induction: Induction? = null, val days: Set<DayOfWeek> = emptySet(),
    /** Enter the next dates in the calendar of the device, see [CalendarSync]. */
    val calendar: Boolean = false, val appointment: Appointment? = null,
    override val modified: Long = 0, override val deleted: Boolean = false,
) : Stamped {
    val daily get() = every == Repeat(1, RepeatUnit.DAYS)
    val scheduled get() = every.on || induction != null
    /** Has single dates worth an appointment or a calendar entry, unlike a daily or weekly routine. */
    val dated get() = induction != null || every.on && !daily && days.isEmpty()
    /** The [k]-th date of the rhythm after [last]. */
    fun nth(last: LocalDate, k: Long): LocalDate =
        if (days.isEmpty()) every.nth(last, k) else generateSequence(last.plusDays(1)) { it.plusDays(1) }.filter { it.dayOfWeek in days }.elementAt((k - 1).toInt())
    /** Doses on one day after which nothing more is expected. */
    val dayFull get() = if (daily) perDay else 1
    /** The chosen times, or for lack of them 9:00 and further ones evenly spread until 21:00. */
    val clock: List<LocalTime> get() = dayFull.let { n -> if (times.size >= n) times.take(n) else List(n) { Reminder.DEFAULT_TIME.plusMinutes(if (n == 1) 0 else it * 720L / (n - 1)) } }
    /** Usual abbreviation, e.g. q8w; empty without a rhythm. */
    val code: String get() = when {
        !every.on || days.isNotEmpty() -> ""
        daily -> listOf("qd", "bid", "tid", "qid").getOrNull(perDay - 1) ?: "$perDay×/d"
        else -> "q" + (if (every.n == 1) "" else every.n.toString()) + every.unit.token
    }
    /** [point] as in [Dose.point]. */
    fun routeAt(point: Int?): Route? = if (point != null) induction?.route ?: route else route
    override fun emptied() = DosePlan(id, emptyList(), "", modified = modified, deleted = true)
    companion object {
        const val FILE = "gabenplan.json"
        const val MAX_PER_DAY = 12
        val WEEKLY = Repeat(1, RepeatUnit.WEEKS)
        /** [n] days of the week as evenly spread as possible, beginning with [first]. */
        fun spread(first: DayOfWeek, n: Int): Set<DayOfWeek> = (0 until n.coerceIn(0, 7)).mapTo(LinkedHashSet()) { first.plus(it * 7L / n) }
        private fun weekdays(o: JSONObject) = o.optJSONArray("wd")?.let { a -> (0 until a.length()).map { a.optInt(it) }.filter { it in 1..7 }.mapTo(LinkedHashSet()) { DayOfWeek.of(it) } }.orEmpty()
        fun toJson(e: DosePlan): JSONObject = e.every.write(JSONObject()).put("id", e.id).put("refs", JSONArray(e.refs)).put("name", e.name).put("on", e.remind)
            .put("times", JSONArray(e.times.map { it.toString() })).put("pd", e.perDay).put("route", e.route?.token ?: "").put("m", e.modified).put("d", e.deleted)
            .also { o -> e.induction?.let { o.put("ind", Induction.write(it)) }; if (e.days.isNotEmpty()) o.put("wd", JSONArray(e.days.map { it.value }.sorted()))
                if (e.calendar) o.put("cal", true); e.appointment?.let { o.put("ap", JSONObject().put("p", it.planned.toString()).put("at", it.at.toString())) } }
        fun fromJson(o: JSONObject) = DosePlan(o.getString("id"), strings(o, "refs"), o.optString("name"), Repeat.read(o), o.optBoolean("on"),
            strings(o, "times").mapNotNull { runCatching { LocalTime.parse(it) }.getOrNull() }, o.optInt("pd", 1).coerceIn(1, MAX_PER_DAY), Route.of(o.optString("route")),
            Induction.read(o.optJSONObject("ind")), if (Repeat.read(o) == WEEKLY) weekdays(o) else emptySet(),
            o.optBoolean("cal"), o.optJSONObject("ap")?.let { a -> runCatching { Appointment(LocalDate.parse(a.getString("p")), LocalDateTime.parse(a.getString("at"))) }.getOrNull() }, o.optLong("m"), o.optBoolean("d"))
        private fun strings(o: JSONObject, k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
    }
}

/** The user's appointment [at] for the dose that is [planned] for another day or without a time. It no longer counts once the next dose is a different one. */
data class Appointment(val planned: LocalDate, val at: LocalDateTime)

/** A dose that was given. [plan] = ID of the [DosePlan]; [point] = week of the [Induction] it belongs to. [route] and [point] are taken from the plan and can be corrected.
 * [extra]: given in addition to the plan, which it does not move. */
data class Dose(
    override val id: String, val plan: String, val date: LocalDate, val route: Route? = null, val point: Int? = null, val extra: Boolean = false,
    override val modified: Long = 0, override val deleted: Boolean = false,
) : Stamped {
    override fun emptied() = Dose(id, "", LocalDate.EPOCH, modified = modified, deleted = true)
    companion object {
        const val FILE = "gaben.json"
        fun toJson(e: Dose): JSONObject = JSONObject().put("id", e.id).put("p", e.plan).put("date", e.date.toString())
            .put("route", e.route?.token ?: "").put("m", e.modified).put("d", e.deleted).also { o -> e.point?.let { o.put("pt", it) }; if (e.extra) o.put("x", true) }
        fun fromJson(o: JSONObject) = Dose(o.getString("id"), o.optString("p"), LocalDate.parse(o.getString("date")),
            Route.of(o.optString("route")), o.optInt("pt", -1).takeIf { it >= 0 }, o.optBoolean("x"), o.optLong("m"), o.optBoolean("d"))
    }
}

/** When a medication is taken, as known from its entry; [end] null = ongoing. */
data class Period(val start: LocalDate, val end: LocalDate?) {
    operator fun contains(d: LocalDate) = !d.isBefore(start) && end?.isBefore(d) != true
    companion object { /** The medication no longer exists. */ val GONE = Period(LocalDate.EPOCH, LocalDate.EPOCH) }
}

/**
 * Dates of doses. Pure; only applies the rhythm the user entered. Induction: planned dates count from its start and never move.
 * Afterwards the last recorded dose plus the interval counts.
 */
object DoseCore {
    /** The medication of a plan: by the ID of an own entry first, then by the Health Connect period. */
    fun medOf(p: DosePlan, meds: List<Med>): Med? = meds.firstOrNull { it.id != null && it.id in p.refs }
        ?: meds.firstOrNull { it.replaces.isNotEmpty() && it.replaces in p.refs } ?: meds.firstOrNull { it.key in p.refs }

    /** The same medication gets the same plan on every device; random if that ID is taken by a plan that was assigned elsewhere. */
    fun newPlan(m: Med, existing: List<DosePlan>): DosePlan {
        val id = UUID.nameUUIDFromBytes(m.refs.first().toByteArray()).toString()
        return DosePlan(if (existing.any { it.id == id }) UUID.randomUUID().toString() else id, m.refs, m.name)
    }

    /** Everything recorded for one medication, newest dose first. */
    class Log(val plans: List<DosePlan>, val doses: List<Dose>) {
        val plan get() = plans.maxByOrNull { it.modified }
        val last get() = doses.firstOrNull()?.date
        fun next(m: Med, today: LocalDate): Next? = plan?.let { next(it, doses, m.end, firstDate(it, m.start, today)) }
        fun open(m: Med, today: LocalDate): List<Next> = plan?.let { open(it, doses, m.start, m.end, today) }.orEmpty()
        val points get() = plan?.let { points(it, doses) }.orEmpty()
        /** [d] on [date], with point and route from the plan. */
        fun dated(d: Dose, date: LocalDate): Dose { val point = plan?.takeIf { !d.extra }?.let { p -> propose(p, doses.filter { it.id != d.id }, date) }; return d.copy(date = date, point = point, route = plan?.routeAt(point)) }
    }
    private fun log(plans: List<DosePlan>, ids: Set<String>, doses: List<Dose>) = Log(plans, doses.filter { !it.deleted && it.plan in ids }.sortedWith(compareByDescending<Dose> { it.date }.thenBy { it.id }))
    fun log(m: Med, meds: List<Med>, plans: List<DosePlan>, doses: List<Dose>): Log =
        plans.filter { !it.deleted && medOf(it, meds)?.same(m) == true }.let { p -> log(p, p.mapTo(HashSet()) { it.id }, doses) }
    fun log(planId: String, plans: List<DosePlan>, doses: List<Dose>) = log(plans.filter { it.id == planId && !it.deleted }, setOf(planId), doses)

    /** Plan IDs with doses whose medication cannot be found; they must not vanish from view. */
    fun orphans(meds: List<Med>, plans: List<DosePlan>, doses: List<Dose>): List<String> {
        val found = plans.filter { !it.deleted && medOf(it, meds) != null }.mapTo(HashSet()) { it.id }
        return doses.filter { !it.deleted && it.plan !in found }.map { it.plan }.distinct()
    }

    /** [week]: entry of [Induction.weeks], [planned] its date; [given] null = not recorded. */
    data class Point(val week: Int, val planned: LocalDate, val given: Dose?)
    /** Each point holds at most one dose; of several (two devices) the earliest. */
    fun points(p: DosePlan, doses: List<Dose>): List<Point> = p.induction?.let { i ->
        i.weeks.map { w -> Point(w, i.date(w), doses.filter { it.point == w }.minWithOrNull(compareBy({ it.date }, { it.id }))) }
    }.orEmpty()

    /** [point] null: after the induction. [time] and a [date] other than the [planned] one come from the [Appointment]. */
    data class Next(val date: LocalDate, val point: Int? = null, val time: LocalTime? = null, val planned: LocalDate = date)
    private fun DosePlan.placed(n: Next) = appointment?.takeIf { it.planned == n.planned }?.let { n.copy(date = it.at.toLocalDate(), time = it.at.toLocalTime()) } ?: n

    /** Without any recorded dose, a rhythm counts from the [start] of the medication: its first date from [today] on. */
    fun firstDate(p: DosePlan, start: LocalDate, today: LocalDate): LocalDate? = when {
        !p.every.on -> null
        !start.isBefore(today) -> start
        p.appointment != null && !p.appointment.planned.isBefore(start) && !p.appointment.at.toLocalDate().isBefore(today) -> p.appointment.planned
        p.days.isNotEmpty() -> p.nth(today.minusDays(1), 1)
        else -> p.every.nextAfter(start, today.minusDays(1))
    }

    /** A dose after the induction is recorded; a second entry for one of its points is none. */
    private fun DosePlan.begun(doses: List<Dose>) = induction?.let { i -> doses.any { !it.extra && it.point == null && it.date.isAfter(i.date(i.weeks.last())) } } == true

    /** Date of the first dose after the induction, as long as that one is still to come; null = goes by the rhythm. */
    private fun DosePlan.firstAfter(last: LocalDate?, doses: List<Dose>): LocalDate? =
        induction?.takeIf { every.on && last != null && !begun(doses) }?.let { i -> i.then?.let(i::date)?.takeIf { it.isAfter(last) } }

    /**
     * The next point of the induction: after the last recorded one, and not one passed over by a later dose without a point. Then the last dose plus interval.
     * None after the [end] of the medication. [first]: date to assume while no dose is recorded and there is no induction, see [firstDate].
     */
    fun next(p: DosePlan, all: List<Dose>, end: LocalDate?, first: LocalDate? = null): Next? {
        val doses = all.filter { !it.extra }
        val points = points(p, doses); val used = points.mapNotNullTo(HashSet()) { it.given?.id }
        val other = doses.filter { it.id !in used }.maxOfOrNull { it.date }
        val open = points.drop(points.indexOfLast { it.given != null } + 1).firstOrNull { other == null || it.planned.isAfter(other) }
        val last = doses.maxOfOrNull { it.date }
        val n = if (open != null) Next(open.planned, open.week) else if (p.every.on && last != null) Next(p.firstAfter(last, doses) ?: p.nth(last, 1)) else if (p.every.on && first != null) Next(first) else null
        return n?.let { p.placed(it) }?.takeIf { end == null || !it.date.isAfter(end) }
    }

    /** All dates from the next one on, provided each dose is given as planned. */
    private fun series(p: DosePlan, doses: List<Dose>, first: LocalDate?): Sequence<Next> = sequence {
        var last = next(p, doses, null, first) ?: return@sequence
        yield(last)
        val point = last.point
        if (point != null) for (w in p.induction!!.weeks) if (w > point) { last = p.placed(Next(p.induction.date(w), w)); yield(last) }
        if (point != null) p.firstAfter(last.date, doses)?.let { last = p.placed(Next(it)); yield(last) }
        // Several dates without a dose keep to the grid; an appointment moves only its own
        val anchor = if (point == null && doses.none { !it.extra }) last.planned else last.date
        if (p.every.on) { var k = 1L; while (true) yield(p.placed(Next(p.nth(anchor, k++)))) }
    }

    /** The next [count] dates, provided each dose is given as planned. */
    fun preview(p: DosePlan, doses: List<Dose>, end: LocalDate?, count: Int, first: LocalDate? = null): List<Next> =
        series(p, doses, first).take(count).filter { end == null || !it.date.isAfter(end) }.toList()

    /** Planned dates up to [today] for which nothing is recorded yet, oldest first; none for a rhythm by the calendar. */
    fun open(p: DosePlan, doses: List<Dose>, start: LocalDate, end: LocalDate?, today: LocalDate): List<Next> =
        if (!p.scheduled || byClock(p, doses, today)) emptyList()
        else series(p, doses, start.takeIf { p.every.on }).takeWhile { !it.date.isAfter(today) && (end == null || !it.date.isAfter(end)) }.toList()

    /** Dates for the calendar: what is left of the induction and three after it. */
    fun upcoming(p: DosePlan, doses: List<Dose>, period: Period?, today: LocalDate): List<Next> {
        if (p.deleted || !p.calendar || byClock(p, doses, today)) return emptyList()
        val all = series(p, doses, period?.let { firstDate(p, it.start, today) }).filter { !it.date.isBefore(today) }
        val out = ArrayList<Next>(); var after = 0
        for (n in all) { if (n.point == null && ++after > 3 || period?.end?.isBefore(n.date) == true) break; out += n }
        return out
    }

    /**
     * Point of a dose given on [date]. The nearest planned date decides, the first one after the induction included; null if that is no point
     * or its dose is recorded already. The user can correct it.
     */
    fun propose(p: DosePlan, doses: List<Dose>, date: LocalDate): Int? {
        val i = p.induction ?: return null
        val after = if (p.every.on) listOf(null to (i.then?.let(i::date) ?: p.nth(i.date(i.weeks.last()), 1))) else emptyList()
        val best = (i.weeks.map { it to i.date(it) } + after).minBy { (_, d) -> abs(ChronoUnit.DAYS.between(d, date)) }.first
        return best?.takeIf { b -> doses.none { it.point == b } }
    }

    /**
     * A rhythm by the calendar (daily or on days of the week) needs no log: once the induction is over, it goes by the clock alone.
     * The first dose after it in its own week ([Induction.then]) still has its date, which need not be one of the days of the week.
     */
    fun byClock(p: DosePlan, doses: List<Dose>, today: LocalDate): Boolean =
        (p.daily || p.days.isNotEmpty()) && (p.induction == null || p.induction.then?.let(p.induction::date)?.let { p.begun(doses) || (if (p.daily) !today.isBefore(it) else today.isAfter(it)) }
            ?: (today.isAfter(p.induction.date(p.induction.weeks.last())) || next(p, doses, null)?.point == null))

    /** The next of the fixed days of the week, today included as long as nothing is recorded for today; null for every other rhythm. */
    fun nextWeekday(p: DosePlan, doses: List<Dose>, today: LocalDate, start: LocalDate, end: LocalDate?): LocalDate? {
        if (p.days.isEmpty() || !byClock(p, doses, today)) return null
        val eve = if (doses.any { it.date == today && !it.extra }) today else today.minusDays(1)
        return p.nth(maxOf(eve, start.minusDays(1)), 1).takeIf { end == null || !it.isAfter(end) }
    }

    /**
     * Period of the medication per plan ID, kept for the time when Health Connect cannot be asked.
     * [hc] null: not readable now, then the [old] state of plans that depend on it stays.
     */
    fun periods(plans: List<DosePlan>, own: List<TherapyEntry>, hc: List<Therapy>?, old: Map<String, Period>): Map<String, Period> {
        val meds = Med.all(hc.orEmpty(), own); val out = HashMap<String, Period>()
        for (p in plans) {
            val m = medOf(p, meds)
            val period = if (m != null) Period(m.start, meds.filter { it.same(m) }.map { it.end }.let { e -> if (null in e) null else e.filterNotNull().max() })
                else if (hc == null && p.refs.all { '|' in it }) old[p.id] else Period.GONE
            if (period != null) out[p.id] = period
        }
        return out
    }

    /**
     * What to remind of. By the calendar: the times of today and of the next day it is due, less as many of today's as doses are recorded for today; earlier days are never made up for.
     * Everything else: the next date only.
     */
    fun dues(plans: List<DosePlan>, doses: List<Dose>, periods: Map<String, Period>, today: LocalDate): List<Due> = plans.filter { !it.deleted && it.remind }.flatMap { p ->
        val mine = doses.filter { !it.deleted && !it.extra && it.plan == p.id }; val period = periods[p.id]
        if (byClock(p, mine, today)) p.clock.distinct().sorted().let { c ->
            (if (p.daily || today.dayOfWeek in p.days) c.drop(mine.count { it.date == today }).map { today.atTime(it) } else emptyList()) + p.nth(maxOf(today, (period?.start ?: today).minusDays(1)), 1).let { d -> c.map { d.atTime(it) } }
        }
            .filter { period == null || it.toLocalDate() in period }.map { Due(p.id, p.name, it, dose = true, daily = true) }
        else listOfNotNull(next(p, mine, period?.end, period?.let { firstDate(p, it.start, today) })?.let { Due(p.id, p.name, it.date.atTime(it.time ?: p.clock.first()), true) })
    }
}

/** Time between the last recorded dose and a drug level. Pure; states the distance, no assessment. */
object DrugLevel {
    /** Injected or infused substances with their trade names; assignment checked against the EMA list of medicines (2026-12). */
    private val SUBSTANCES = mapOf(
        "adalimumab" to "humira hukyndra imraldi idacio yuflyma hulio amgevita libmyris hefiya hyrimoz amsparity",
        "infliximab" to "remicade remsima inflectra flixabi zessly", "certolizumab" to "cimzia", "golimumab" to "simponi gobivaz gotenfia", "vedolizumab" to "entyvio",
        "ustekinumab" to "stelara fymskina imuldosa steqeyma yesintek usrenty wezenla otulfi pyzchiva usymro uzpruvo usgena",
        "risankizumab" to "skyrizi", "mirikizumab" to "omvoh", "guselkumab" to "tremfya",
    ).map { (s, t) -> s to (t.split(' ') + s) }
    private val ANTIBODY = setOf("ak", "ab", "aks", "abs", "ada", "anti")

    /** null if none or more than one is named. */
    fun substance(name: String): String? = name.lowercase().let { n -> SUBSTANCES.filter { (_, w) -> w.any { it in n } }.singleOrNull()?.first }
    /** Substance whose level the parameter measures; null for antibodies against it and for everything else. */
    fun measured(parameter: String): String? {
        val words = parameter.lowercase().split(Regex("[^\\p{L}]+"))
        return if (words.any { it in ANTIBODY || "antik" in it || "antibod" in it }) null else substance(parameter)
    }

    /** Days on which the substance measured by [parameter] was given. */
    fun doseDays(parameter: String, meds: List<Med>, plans: List<DosePlan>, doses: List<Dose>): List<LocalDate> {
        val s = measured(parameter) ?: return emptyList()
        val ids = plans.filter { p -> !p.deleted && substance(DoseCore.medOf(p, meds)?.name ?: p.name) == s }.mapTo(HashSet()) { it.id }
        return doses.filter { !it.deleted && it.plan in ids }.map { it.date }.distinct().sorted()
    }

    /** [days] since the last dose before the day of sampling; [sameDay]: there was also one on that day, and nobody knows what came first. */
    data class Since(val days: Int?, val sameDay: Boolean)
    fun since(sample: LocalDate, doseDays: List<LocalDate>): Since? {
        val before = doseDays.filter { it.isBefore(sample) }.maxOrNull()?.let { ChronoUnit.DAYS.between(it, sample).toInt() }
        return Since(before, sample in doseDays).takeIf { it.days != null || it.sameDay }
    }
}
