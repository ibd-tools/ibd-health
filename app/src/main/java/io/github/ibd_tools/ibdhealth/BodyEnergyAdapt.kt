package io.github.ibd_tools.ibdhealth

import tech.mmarca.healthcalculations.insights.BodyEnergyTimeline
import tech.mmarca.healthcalculations.insights.BodyEnergyTimelineInputs
import tech.mmarca.healthcalculations.insights.BodyEnergySeedSource
import tech.mmarca.healthcalculations.insights.HrvBaseline
import tech.mmarca.healthcalculations.insights.calculateBodyEnergyTimeline
import tech.mmarca.healthcalculations.insights.nightRmssdByDate
import tech.mmarca.healthcalculations.model.ActivityProgressPoint
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.HrvSample
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.healthcalculations.preferences.BodyProfile
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

/** Raw data from Health Connect in the models of the adopted calculation (see third_party/health-calculations). */
class EnergyRaw(
    val hr: List<HeartRateSample>,
    val sleeps: List<SleepData>,
    val hrv: List<HrvSample>,
    val activity: List<ActivityProgressPoint>,
    /** False if a permitted type could not be read. */
    val complete: Boolean = true,
)

/** Time window after waking in which a morning measurement counts as night HRV, see [withMorningHrv]. */
private val MorningWindow: Duration = Duration.ofHours(4)

/** Own morning measurements (Polar H10, type "morgen") as HRV samples; spot measurements do not count. */
fun morningSamples(records: List<HrvRecord>): List<HrvSample> =
    records.filter { it.type == HrvType.MORGEN && it.s.rmssd > 0 }
        .map { HrvSample(Instant.ofEpochMilli(it.epochMs), it.s.rmssd, "polar/morgen", "polar-${it.epochMs}", isOwnEntry = true) }

/**
 * A night without HRV samples during sleep gets the first own morning measurement ([morning]) from the first 4 hours
 * after waking as a single sample shortly before the end of the night. Arbitrary daytime Health Connect HRV values
 * are deliberately not used (different measurement window, different state). The calculation treats a single sample
 * like a source that writes one value for the whole night; a morning value usually differs somewhat from the
 * night mean (approximation).
 */
fun withMorningHrv(sleeps: List<SleepData>, hrv: List<HrvSample>, morning: List<HrvSample>): List<HrvSample> {
    val extra = ArrayList<HrvSample>()
    for (s in sleeps) {
        if (s.durationMs < Duration.ofHours(3).toMillis()) continue
        val inNight = hrv.any { it.rmssdMs > 0 && !it.time.isBefore(s.startTime) && !it.time.isAfter(s.endTime) }
        if (inNight) continue
        val m = morning.filter { it.rmssdMs > 0 && it.time.isAfter(s.endTime) && !it.time.isAfter(s.endTime.plus(MorningWindow)) }
            .minByOrNull { it.time } ?: continue
        extra += HrvSample(s.endTime.minusSeconds(60), m.rmssdMs, m.source, m.id + "#n")
    }
    return (hrv + extra).sortedBy { it.time }
}

private fun medianL(l: List<Double>): Long? {
    if (l.isEmpty()) return null
    val s = l.sorted()
    return (if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2).roundToLong()
}

/** Calculates single days from [raw]; what all days share is worked out once. */
internal class EnergyModel(
    raw: EnergyRaw, private val zone: ZoneId, private val now: Instant, private val profile: BodyProfile,
    private val rhrDaily: List<DayVal>, morning: List<HrvSample>,
) {
    private val hrv = withMorningHrv(raw.sleeps, raw.hrv, morning)
    private val nights = nightRmssdByDate(raw.sleeps, hrv, zone)
    private val sleeps = raw.sleeps
    private val activity = raw.activity
    private val hrByDay = raw.hr.groupBy { it.time.atZone(zone).toLocalDate() }

    private fun start(d: LocalDate): Instant = d.atStartOfDay(zone).toInstant()

    /** Hours of the day with at least one heart rate value or some sleep. */
    fun hoursWithData(d: LocalDate): Int {
        val from = start(d); val to = start(d.plusDays(1))
        val hours = hrByDay[d].orEmpty().mapTo(HashSet()) { Duration.between(from, it.time).toHours() }
        for (s in sleeps) {
            val a = maxOf(s.startTime, from); val b = minOf(s.endTime, to)
            if (a < b) for (h in Duration.between(from, a).toHours()..Duration.between(from, b.minusMillis(1)).toHours()) hours += h
        }
        return hours.size
    }

    /** One day that starts with [prev], the end value of the day before (null = 50). */
    fun day(d: LocalDate, prev: Int?, seed: BodyEnergySeedSource): BodyEnergyTimeline {
        val dayStart = start(d)
        val dayEnd = start(d.plusDays(1))
        val baseline = HrvBaseline.of(nights.filterKeys { it < d && it >= d.minusDays(28) }.values)
        val resting = rhrDaily.filter { it.date == d }.map { it.v }.takeIf { it.isNotEmpty() }?.average()?.roundToLong()
            ?: profile.restingHeartRateBpm?.toLong()
        val base = medianL(rhrDaily.filter { it.date < d && it.date >= d.minusDays(30) }.map { it.v })
        val near = sleeps.filter { it.endTime > dayStart.minus(Duration.ofHours(12)) && it.startTime < dayEnd }
        val nearFrom = near.minOfOrNull { it.startTime }; val nearTo = near.maxOfOrNull { it.endTime }
        return calculateBodyEnergyTimeline(
            BodyEnergyTimelineInputs(
                date = d,
                heartRateSamples = hrByDay[d].orEmpty(),
                // Only read during sleep
                hrvSamples = if (nearFrom == null || nearTo == null) emptyList() else hrv.filter { it.time >= nearFrom && it.time <= nearTo },
                sleepSessions = near,
                activityProgress = activity.filter { it.time > dayStart && it.time <= dayEnd },
                restingHeartRateBpm = resting,
                baselineRestingHeartRateBpm = base,
                hrvBaseline = baseline,
                previousEndScore = prev,
                seedSource = seed,
                bodyProfile = profile,
                now = now,
                zone = zone,
            ),
        )
    }
}

/**
 * Body Energy of the days [date]−[warmupDays] to [date]; each day starts with the previous day's end value (the
 * first with 50). Returns the timeline of day [date].
 */
fun bodyEnergyForDay(
    raw: EnergyRaw,
    date: LocalDate,
    zone: ZoneId,
    now: Instant,
    profile: BodyProfile,
    rhrDaily: List<DayVal>,
    morning: List<HrvSample> = emptyList(),
    warmupDays: Int = ENERGY_WARMUP,
): BodyEnergyTimeline {
    val model = EnergyModel(raw, zone, now, profile, rhrDaily, morning)
    var last = model.day(date.minusDays(warmupDays.toLong()), null, BodyEnergySeedSource.NEUTRAL)
    for (k in warmupDays - 1 downTo 0) last = model.day(date.minusDays(k.toLong()), last.currentScore, BodyEnergySeedSource.CARRIED_OVER)
    return last
}
