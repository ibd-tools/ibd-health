package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.content.Intent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Settings of the daily check-in, stored in "ui" so that they travel with a backup. */
object CheckInPrefs {
    const val K_ON = "checkin_on"; const val K_TIME = "checkin_time"; const val K_SYMPTOMS = "checkin_symptoms"
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE)
    fun on(ctx: Context) = prefs(ctx).getBoolean(K_ON, false)
    fun time(ctx: Context) = CheckIn.time(prefs(ctx).getString(K_TIME, null))
    /** Symptoms asked for directly; null = chosen by the app, see [CheckIn.direct]. */
    fun symptoms(ctx: Context): List<String>? = prefs(ctx).getString(K_SYMPTOMS, null)?.let(CheckIn::names)
    fun setOn(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean(K_ON, on).apply(); Reminders.changed(ctx) }
    fun setTime(ctx: Context, t: LocalTime) { prefs(ctx).edit().putString(K_TIME, t.toString()).apply(); Reminders.changed(ctx) }
    fun setSymptoms(ctx: Context, l: List<String>?) = prefs(ctx).edit().apply { if (l == null) remove(K_SYMPTOMS) else putString(K_SYMPTOMS, l.joinToString("\n")) }.apply()
}

/** What the check-in shows and saves for one day. A missing level or null means: not recorded. */
data class Answers(val levels: Map<String, Int> = emptyMap(), val fatigue: Int? = null, val free: Boolean = false) : java.io.Serializable {
    val complaints get() = levels.isNotEmpty() || (fatigue ?: 0) > 0
    val blank get() = this == Answers()
}

/** Where the check-in saves; every call returns how to take it back. */
interface CheckInStore {
    fun addSymptom(category: String, intensity: Int): () -> Unit
    fun updateSymptom(old: SymptomEntry, intensity: Int): () -> Unit
    fun deleteSymptom(e: SymptomEntry): () -> Unit
    fun setFatigue(level: Int?): () -> Unit
    fun setFree(on: Boolean): () -> Unit
}

/** The daily check-in: when it is asked, for which day, and what changes when it is saved. Pure except for [day] of an intent. */
object CheckIn {
    val DEFAULT_TIME: LocalTime = LocalTime.of(20, 30)
    /** Before noon the question is about the day before. */
    private val NOON: LocalTime = LocalTime.NOON
    /** How much later than set the question may still come, e.g. after the phone was off. Later on the day is left alone. */
    const val LATE_MS = 6 * 3_600_000L
    const val RECENT_DAYS = 30L
    private const val RECENT = 3
    const val EXTRA_DAY = "io.github.ibd_tools.ibdhealth.CHECK_IN_DAY"
    /** A notification can be older than midnight, and one in the morning asks about the day before. */
    private const val MAX_AGE_DAYS = 2L

    fun time(stored: String?): LocalTime = stored?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: DEFAULT_TIME
    fun names(stored: String): List<String> = stored.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun asksDayBefore(t: LocalTime) = t < NOON
    fun dayAt(at: LocalDateTime): LocalDate = if (asksDayBefore(at.toLocalTime())) at.toLocalDate().minusDays(1) else at.toLocalDate()

    /**
     * The questions around [now]. Those that need no answer ([settled]: answered or symptom-free) or were followed by a newer one stay in the list
     * but are silent: this way a day already told is not forgotten and never asked about twice.
     */
    fun dues(time: LocalTime, now: LocalDateTime, settled: Set<LocalDate>): List<Due> {
        val at = (-1L..1L).map { now.toLocalDate().plusDays(it).atTime(time) }
        val current = at.lastOrNull { !it.isAfter(now) }
        return at.map { t -> dayAt(t).let { d -> Due("check_in:$d", "", t, daily = true, day = d, silent = d in settled || current != null && t < current) } }
    }

    /** The day named in a notification. The activity is open to other apps, so anything but a day that could have been asked about is ignored. */
    fun accepted(epochDay: Long, today: LocalDate): LocalDate? =
        if (epochDay in today.minusDays(MAX_AGE_DAYS).toEpochDay()..today.toEpochDay()) LocalDate.ofEpochDay(epochDay) else null
    fun day(i: Intent?, today: LocalDate = LocalDate.now()): LocalDate? =
        runCatching { i?.getLongExtra(EXTRA_DAY, Long.MIN_VALUE) }.getOrNull()?.let { accepted(it, today) }

    // ---- Which symptoms

    private fun same(a: String, b: String) = Finding.of(a)?.let { it == Finding.of(b) } ?: a.equals(b, ignoreCase = true)

    /**
     * Symptoms shown without „More“, in the order of [all]: the [chosen] ones, or else abdominal pain, fatigue, blood, mucus and the ones used last.
     * [all] holds stored names; [Fatigue.CATEGORY] stands for the scale from 0 to 4.
     */
    fun direct(all: List<String>, chosen: List<String>?, symptoms: List<SymptomEntry>, today: LocalDate): List<String> {
        if (chosen != null) return all.filter { it in chosen }
        val always = listOf(WeekSummary.PAIN, Fatigue.CATEGORY, "Blut", "Schleim")
        val recent = symptoms.filter { e -> !e.deleted && always.none { same(it, e.category) } && StoolStats.localDate(e.time, e.zoneId).let { !it.isBefore(today.minusDays(RECENT_DAYS)) && !it.isAfter(today) } }
            .sortedByDescending { it.time }.mapNotNull { e -> all.firstOrNull { same(it, e.category) } }.distinct().take(RECENT)
        return all.filter { it in always || it in recent }
    }

    // ---- What is recorded, and what a change means

    /** Entries of the day, without old fatigue entries: their scale is a different one. */
    fun entriesOf(day: LocalDate, symptoms: List<SymptomEntry>): List<SymptomEntry> =
        symptoms.filter { !it.deleted && !it.category.equals(Fatigue.CATEGORY, true) && StoolStats.localDate(it.time, it.zoneId) == day }

    fun entriesOf(category: String, entries: List<SymptomEntry>): List<SymptomEntry> = entries.filter { same(it.category, category) }

    /** The strongest entry of each symptom counts, as everywhere in the app. [all] gives the names. A mark counts only if no entry outweighs it. */
    fun recorded(day: LocalDate, all: List<String>, symptoms: List<SymptomEntry>, fatigue: List<FatigueEntry>, marks: List<DayMark>, stools: List<StoolEntry> = emptyList()): Answers {
        val levels = LinkedHashMap<String, Int>()
        for (e in entriesOf(day, symptoms)) { val n = all.firstOrNull { same(it, e.category) } ?: e.category; levels[n] = maxOf(levels[n] ?: 0, e.intensity) }
        return Answers(levels, Fatigue.perDay(fatigue)[day], day in DayMarks.of(marks, stools, symptoms, fatigue).symptomFree)
    }

    /** Whether something recorded elsewhere that the check-in cannot change rules out „symptom-free“: blood or mucus on a bowel movement, an old fatigue entry. */
    fun blocked(day: LocalDate, stools: List<StoolEntry>, symptoms: List<SymptomEntry>): Boolean =
        day in FindingDays.of(stools, emptyList()).any || symptoms.any { !it.deleted && it.category.equals(Fatigue.CATEGORY, true) && StoolStats.localDate(it.time, it.zoneId) == day }

    /**
     * Saves only what differs between [before] (as shown when opening) and [after]; [entries] are the ones of the day. Returns the steps back, latest first.
     * With several entries of a symptom the level is that of the strongest one: a higher level raises it, a lower one lowers all above it.
     */
    fun save(before: Answers, after: Answers, entries: List<SymptomEntry>, to: CheckInStore): List<() -> Unit> {
        val undo = ArrayList<() -> Unit>()
        for (c in (before.levels.keys + after.levels.keys)) {
            val old = before.levels[c]; val new = after.levels[c]; if (old == new) continue
            val mine = entriesOf(c, entries)
            when {
                new == null -> for (e in mine) undo += to.deleteSymptom(e)
                mine.isEmpty() -> undo += to.addSymptom(c, new)
                mine.maxOf { it.intensity } < new -> undo += to.updateSymptom(mine.maxBy { it.intensity }, new)
                else -> for (e in mine) if (e.intensity > new) undo += to.updateSymptom(e, new)
            }
        }
        if (before.fatigue != after.fatigue) undo += to.setFatigue(after.fatigue)
        if (before.free != after.free) undo += to.setFree(after.free)
        return undo.reversed()
    }

    /** Time for a new entry: now if it is still that day, otherwise noon, as the hour is not asked for. */
    fun entryTime(day: LocalDate, now: LocalDateTime, zone: ZoneId): Long =
        (if (now.toLocalDate() == day) now else day.atTime(NOON)).atZone(zone).toInstant().toEpochMilli()
}

/** Saves to the diary of the app. [errors] collects what could not be written. */
class DiaryCheckIn(private val ctx: Context, private val day: LocalDate) : CheckInStore {
    val errors = ArrayList<UiText>()
    private val store = StoolStore(ctx)
    private val zone = ZoneId.systemDefault()
    private fun checked() { store.writeError?.let { errors += it } }
    private fun checked(e: UiText?) { e?.let { errors += it } }

    override fun addSymptom(category: String, intensity: Int): () -> Unit {
        val e = store.addSymptom(category, intensity, time = CheckIn.entryTime(day, LocalDateTime.now(zone), zone), zoneId = zone.id); checked()
        return { store.deleteSymptom(e.id); checked() }
    }
    override fun updateSymptom(old: SymptomEntry, intensity: Int): () -> Unit { store.updateSymptom(old.copy(intensity = intensity)); checked(); return { store.updateSymptom(old); checked() } }
    override fun deleteSymptom(e: SymptomEntry): () -> Unit { store.deleteSymptom(e.id); checked(); return { store.undoDeleteSymptom(e.id); checked() } }
    override fun setFatigue(level: Int?): () -> Unit {
        val old = Fatigue.LIST.entries(ctx).firstOrNull { it.day == day }
        fun put(e: FatigueEntry?) = checked(if (e == null) Fatigue.LIST.delete(ctx, Fatigue.id(day)) else Fatigue.LIST.put(ctx, e))
        put(level?.let { Fatigue.of(day, it) }); return { put(old) }
    }
    override fun setFree(on: Boolean): () -> Unit { checked(DayMark.set(ctx, day, DayMark.SYMPTOM_FREE, on)); return { checked(DayMark.set(ctx, day, DayMark.SYMPTOM_FREE, !on)) } }
}
