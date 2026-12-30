package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId
import kotlin.reflect.KClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

sealed interface BodyState {
    data object Loading : BodyState
    data class Unavailable(val reason: UiText) : BodyState
    /** None of the read permissions granted. */
    data object NeedPermission : BodyState
    data class Ready(
        val data: BodyData, val missing: Set<String>,
        /** Types that could not be read. */
        val problem: UiText? = null, val refreshing: Boolean = false,
    ) : BodyState
}

/** [failed] = types whose reading failed; their result is incomplete and must not be cached. */
class FetchResult(val data: BodyData, val failed: Set<String>)

sealed interface BodyGate {
    data class Unavailable(val reason: UiText) : BodyGate
    data object NeedPermission : BodyGate
    data class Ok(val granted: Set<String>) : BodyGate
}

/**
 * Reads health data (heart, steps, sleep …) from Health Connect, read-only. The source here is
 * Gadgetbridge; which types it writes determines which tiles appear. Daily aggregation is
 * done by Health Connect itself where possible (deduplicates sources), otherwise by [BodyStats].
 */
class BodyRepo(private val context: Context) {

    companion object {
        private val TYPES: List<KClass<out Record>> = listOf(
            HeartRateRecord::class, RestingHeartRateRecord::class, HeartRateVariabilityRmssdRecord::class,
            OxygenSaturationRecord::class, StepsRecord::class, DistanceRecord::class,
            TotalCaloriesBurnedRecord::class, SleepSessionRecord::class, WeightRecord::class,
        )
        /** Read permissions for the body data (without the lab values). */
        val READ: Set<String> = TYPES.map { HealthPermission.getReadPermission(it) }.toSet()
        /** Data older than 30 days before the first grant. */
        val HISTORY: String = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
        val REQUEST: Set<String> = READ + HISTORY
        const val DAYS = 1100

        const val K_WEIGHT = "show_weight"
        val WEIGHT: String = HealthPermission.getReadPermission(WeightRecord::class)
        private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE)
        /** Weight can be switched off: then it is neither asked for nor read. */
        fun weightOn(ctx: Context) = prefs(ctx).getBoolean(K_WEIGHT, true)
        fun setWeight(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(K_WEIGHT, on).apply()
        fun wanted(ctx: Context): Set<String> = if (weightOn(ctx)) REQUEST else REQUEST - WEIGHT
    }

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    /** Availability and permissions. */
    suspend fun gate(): BodyGate {
        when (HealthConnectClient.getSdkStatus(context)) {
            HealthConnectClient.SDK_UNAVAILABLE -> return BodyGate.Unavailable(UiText(R.string.body_repo_hc_not_installed))
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
                return BodyGate.Unavailable(UiText(R.string.body_repo_hc_update_required))
        }
        val all = client.permissionController.getGrantedPermissions()
        val granted = if (weightOn(context)) all else all - WEIGHT
        return if (granted.none { it in READ }) BodyGate.NeedPermission else BodyGate.Ok(granted)
    }

    /** Load everything (with cache); for callers without their own staged logic, e.g. the trends tab. */
    suspend fun load(): BodyState {
        val g = when (val x = gate()) {
            is BodyGate.Unavailable -> return BodyState.Unavailable(x.reason)
            BodyGate.NeedPermission -> return BodyState.NeedPermission
            is BodyGate.Ok -> x
        }
        BodyCache.memory(g.granted)?.let { return BodyState.Ready(it.data, wanted(context) - g.granted) }
        var last: BodyState.Ready? = null
        BodyCache.refresh(context, this, g.granted) { last = it }
        return last ?: BodyState.Ready(BodyData(), wanted(context) - g.granted)
    }

    /**
     * Daily values from [from] to [endDay]; the types are read in parallel. A failed type (rate limit,
     * SecurityException …) does not stop the others, but is listed in [FetchResult.failed], so that nothing is cached.
     */
    suspend fun fetch(from: LocalDate, endDay: LocalDate, granted: Set<String>): FetchResult = coroutineScope {
        val zone = ZoneId.systemDefault()
        val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        fun has(c: KClass<out Record>) = HealthPermission.getReadPermission(c) in granted
        fun <T> job(c: KClass<out Record>, f: suspend () -> List<T>) = async {
            if (!has(c)) emptyList() else try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                failed += c.simpleName?.removeSuffix("Record") ?: "?"
                emptyList()
            }
        }
        val range = TimeRangeFilter.between(
            from.atStartOfDay(zone).toInstant(), endDay.plusDays(1).atStartOfDay(zone).toInstant())

        val hr = job(HeartRateRecord::class) {
            val daily = periodAgg(from, endDay, setOf(HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_MAX)).map { r ->
                Triple(r.startTime.toLocalDate(), r.result[HeartRateRecord.BPM_AVG]?.toDouble(),
                    r.result[HeartRateRecord.BPM_MIN]?.toDouble() to r.result[HeartRateRecord.BPM_MAX]?.toDouble())
            }
            val sd = try {
                readDailyStats<HeartRateRecord>(range, zone) { record ->
                    record.samples.map { it.time to it.beatsPerMinute.toDouble() }
                }.second
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed += "HeartRateSamples"
                emptyList()
            }
            listOf(daily to sd)
        }
        val steps = job(StepsRecord::class) {
            periodAgg(from, endDay, setOf(StepsRecord.COUNT_TOTAL)).mapNotNull { r ->
                r.result[StepsRecord.COUNT_TOTAL]?.takeIf { it > 0 }?.let { DayVal(r.startTime.toLocalDate(), it.toDouble()) }
            }
        }
        val dist = job(DistanceRecord::class) {
            periodAgg(from, endDay, setOf(DistanceRecord.DISTANCE_TOTAL)).mapNotNull { r ->
                r.result[DistanceRecord.DISTANCE_TOTAL]?.inMeters?.takeIf { it > 0 }?.let { DayVal(r.startTime.toLocalDate(), it / 1000.0) }
            }
        }
        val kcal = job(TotalCaloriesBurnedRecord::class) {
            periodAgg(from, endDay, setOf(TotalCaloriesBurnedRecord.ENERGY_TOTAL)).mapNotNull { r ->
                r.result[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories?.takeIf { it > 0 }
                    ?.let { DayVal(r.startTime.toLocalDate(), it) }
            }
        }
        // Resting heart rate is recalculated by the watch several times a day → the last value of the day is authoritative
        val rhr = job(RestingHeartRateRecord::class) {
            readDailyLatest<RestingHeartRateRecord>(range, zone) { listOf(it.time to it.beatsPerMinute.toDouble()) }
        }
        // Daily mean, night mean and the respective sample SD in one pass over the HRV values
        val hrv = job(HeartRateVariabilityRmssdRecord::class) {
            val wins = readAll<SleepSessionRecord>(range).map { it.startTime to it.endTime }
            val nights = NightHrvAcc(wins, zone)
            val daily = readDailyStats<HeartRateVariabilityRmssdRecord>(range, zone) {
                nights.add(it.time, it.heartRateVariabilityMillis); listOf(it.time to it.heartRateVariabilityMillis)
            }
            listOf(listOf(daily, nights.result() to nights.resultSd()))
        }
        val spo2 = job(OxygenSaturationRecord::class) {
            listOf(readDailyStats<OxygenSaturationRecord>(range, zone) { listOf(it.time to it.percentage.value) })
        }
        val sleep = job(SleepSessionRecord::class) {
            val sess = readAll<SleepSessionRecord>(range).map { r ->
                SleepSess(r.endTime, (r.endTime.toEpochMilli() - r.startTime.toEpochMilli()) / 60000.0,
                    r.stages.map { StageSeg(stageOf(it.stage), (it.endTime.toEpochMilli() - it.startTime.toEpochMilli()) / 60000.0) })
            }
            sleepNights(sess, zone)
        }
        val weight = job(WeightRecord::class) { readWeight(range, zone) }
        val h = hr.await().firstOrNull()
            ?: (emptyList<Triple<LocalDate, Double?, Pair<Double?, Double?>>>() to emptyList())
        val hrvR = hrv.await().firstOrNull() ?: listOf(emptyList<DayVal>() to emptyList<DayVal>(), emptyList<DayVal>() to emptyList<DayVal>())
        val spo2R = spo2.await().firstOrNull() ?: (emptyList<DayVal>() to emptyList<DayVal>())
        val data = BodyData(
            hrMean = h.first.mapNotNull { (d, a, _) -> a?.let { DayVal(d, it) } },
            hrMin = h.first.mapNotNull { (d, _, mm) -> mm.first?.let { DayVal(d, it) } },
            hrMax = h.first.mapNotNull { (d, _, mm) -> mm.second?.let { DayVal(d, it) } },
            rhr = rhr.await(), hrv = hrvR[0].first, spo2 = spo2R.first,
            steps = steps.await(), distanceKm = dist.await(), energyKcal = kcal.await(), sleep = sleep.await(), hrvNight = hrvR[1].first,
            rhrSd = emptyList(), hrvSd = hrvR[0].second, spo2Sd = spo2R.second, hrvNightSd = hrvR[1].second, hrSd = h.second, weight = weight.await(),
        )
        FetchResult(data, failed.toSet())
    }

    /** Weight per day for the PDF summary; null = could not be read, empty = none or not allowed. */
    suspend fun weight(from: LocalDate, to: LocalDate): List<DayVal>? = try {
        val g = gate(); val zone = ZoneId.systemDefault()
        if (g !is BodyGate.Ok || WEIGHT !in g.granted) emptyList()
        else readWeight(TimeRangeFilter.between(from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant()), zone)
    } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    private suspend fun readWeight(range: TimeRangeFilter, zone: ZoneId) =
        readDailyLatest<WeightRecord>(range, zone) { listOf(it.time to it.weight.inKilograms) }

    /**
     * Raw data for Body Energy (inputs of the adopted calculation): heart rate samples from [from] to [to],
     * sleep sessions and HRV samples from [baselineFrom] on (for the 28-night baseline) and hourly cumulated
     * steps per day. Missing permission = empty list.
     */
    suspend fun energyRaw(from: LocalDate, to: LocalDate, baselineFrom: LocalDate, granted: Set<String>): EnergyRaw {
        val zone = ZoneId.systemDefault()
        var complete = true
        fun inst(d: LocalDate) = d.atStartOfDay(zone).toInstant()
        val range = TimeRangeFilter.between(inst(from), inst(to.plusDays(1)))
        val wide = TimeRangeFilter.between(inst(baselineFrom.minusDays(1)), inst(to.plusDays(1)))
        fun has(c: KClass<out Record>) = HealthPermission.getReadPermission(c) in granted
        val hr = ArrayList<tech.mmarca.healthcalculations.model.HeartRateSample>()
        if (has(HeartRateRecord::class)) runCatching {
            var token: String? = null
            do {
                val resp = client.readRecords(ReadRecordsRequest(HeartRateRecord::class, range, pageSize = 5000, pageToken = token))
                for (rec in resp.records) for (s in rec.samples)
                    hr += tech.mmarca.healthcalculations.model.HeartRateSample(s.time, s.beatsPerMinute, rec.metadata.dataOrigin.packageName)
                token = resp.pageToken?.takeIf { it.isNotEmpty() }
            } while (token != null && resp.records.isNotEmpty())
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; complete = false }
        val sleeps = ArrayList<tech.mmarca.healthcalculations.model.SleepData>()
        if (has(SleepSessionRecord::class)) runCatching {
            for (r in readAll<SleepSessionRecord>(wide)) sleeps += tech.mmarca.healthcalculations.model.SleepData(
                id = r.metadata.id, startTime = r.startTime, endTime = r.endTime,
                durationMs = r.endTime.toEpochMilli() - r.startTime.toEpochMilli(),
                source = r.metadata.dataOrigin.packageName,
                stages = r.stages.map { tech.mmarca.healthcalculations.model.SleepStage(it.startTime, it.endTime, it.stage) },
            )
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; complete = false }
        val hrv = ArrayList<tech.mmarca.healthcalculations.model.HrvSample>()
        if (has(HeartRateVariabilityRmssdRecord::class)) runCatching {
            for (r in readAll<HeartRateVariabilityRmssdRecord>(wide)) hrv += tech.mmarca.healthcalculations.model.HrvSample(
                r.time, r.heartRateVariabilityMillis, r.metadata.dataOrigin.packageName, r.metadata.id)
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; complete = false }
        val activity = ArrayList<tech.mmarca.healthcalculations.model.ActivityProgressPoint>()
        if (has(StepsRecord::class)) runCatching {
            val slices = client.aggregateGroupByDuration(
                androidx.health.connect.client.request.AggregateGroupByDurationRequest(
                    setOf(StepsRecord.COUNT_TOTAL), range, java.time.Duration.ofHours(1)))
            var day: LocalDate? = null
            var cum = 0L
            for (s in slices) {
                val d = s.startTime.atZone(zone).toLocalDate()
                if (d != day) { day = d; cum = 0L }
                cum += s.result[StepsRecord.COUNT_TOTAL] ?: 0L
                activity += tech.mmarca.healthcalculations.model.ActivityProgressPoint(s.endTime, cum, null, null)
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; complete = false }
        return EnergyRaw(hr.sortedBy { it.time }, sleeps.sortedBy { it.startTime }, hrv.sortedBy { it.time }, activity, complete)
    }

    private fun stageOf(t: Int): SleepStage = when (t) {
        SleepSessionRecord.STAGE_TYPE_DEEP -> SleepStage.DEEP
        SleepSessionRecord.STAGE_TYPE_LIGHT -> SleepStage.LIGHT
        SleepSessionRecord.STAGE_TYPE_REM -> SleepStage.REM
        SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
        SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> SleepStage.AWAKE
        else -> SleepStage.SLEEPING
    }

    private suspend fun periodAgg(
        start: LocalDate, end: LocalDate, metrics: Set<androidx.health.connect.client.aggregate.AggregateMetric<*>>,
    ) = client.aggregateGroupByPeriod(
        AggregateGroupByPeriodRequest(
            metrics = metrics,
            timeRangeFilter = TimeRangeFilter.between(start.atStartOfDay(), LocalDateTime.of(end, java.time.LocalTime.MAX)),
            timeRangeSlicer = Period.ofDays(1),
        ),
    )

    /** Diagnostics for missing night HRV: HRV values per hour of day, sources and sleep sessions of the last 14 days. */
    suspend fun hrvDiagnose(): String {
        val zone = ZoneId.systemDefault()
        val to = LocalDate.now(zone)
        val range = TimeRangeFilter.between(to.minusDays(14).atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant())
        val hrv = readAll<HeartRateVariabilityRmssdRecord>(range)
        val sleeps = readAll<SleepSessionRecord>(range).sortedBy { it.startTime }
        val hours = IntArray(24)
        for (r in hrv) hours[r.time.atZone(zone).hour]++
        val f = java.time.format.DateTimeFormatter.ofPattern(context.getString(R.string.body_repo_diag_date_pattern), context.resources.configuration.locales[0])
        val sb = StringBuilder()
        sb.append(context.getString(R.string.body_repo_diag_values, hrv.size)).append('\n')
        sb.append(context.getString(R.string.body_repo_diag_sources, hrv.map { it.metadata.dataOrigin.packageName }.distinct().ifEmpty { listOf("-") }.joinToString())).append('\n')
        sb.append(context.getString(R.string.body_repo_diag_per_hour)).append('\n')
        sb.append((0 until 24).joinToString(" ") { "$it:${hours[it]}" }).append("\n\n")
        sb.append(context.getString(R.string.body_repo_diag_sleep, sleeps.size, sleeps.map { it.metadata.dataOrigin.packageName }.distinct().ifEmpty { listOf("-") }.joinToString())).append('\n')
        for (s in sleeps.takeLast(10)) {
            val n = hrv.count { !it.time.isBefore(s.startTime) && !it.time.isAfter(s.endTime) }
            sb.append(context.getString(R.string.body_repo_diag_night, s.startTime.atZone(zone).format(f), s.endTime.atZone(zone).format(f), n)).append('\n')
        }
        val last = hrv.maxByOrNull { it.time }
        if (last != null) sb.append('\n').append(context.getString(R.string.body_repo_diag_last, last.time.atZone(zone).format(f)))
        return sb.toString()
    }

    private suspend inline fun <reified T : Record> readAll(range: TimeRangeFilter): List<T> {
        val out = ArrayList<T>()
        var token: String? = null
        do {
            val resp = client.readRecords(ReadRecordsRequest(T::class, range, pageSize = 5000, pageToken = token))
            out += resp.records
            token = resp.pageToken?.takeIf { it.isNotEmpty() }
        } while (token != null && resp.records.isNotEmpty())
        return out
    }

    /** Reads page by page the latest measurement per calendar day (without collecting raw values in memory). */
    private suspend inline fun <reified T : Record> readDailyLatest(
        range: TimeRangeFilter, zone: ZoneId, pick: (T) -> Iterable<Pair<Instant, Double>>,
    ): List<DayVal> {
        val best = HashMap<LocalDate, Pair<Instant, Double>>()
        var token: String? = null
        do {
            val resp = client.readRecords(ReadRecordsRequest(T::class, range, pageSize = 5000, pageToken = token))
            for (rec in resp.records) {
                for ((t, v) in pick(rec)) {
                    val d = t.atZone(zone).toLocalDate()
                    val cur = best[d]
                    if (cur == null || !t.isBefore(cur.first)) best[d] = t to v
                }
            }
            token = resp.pageToken?.takeIf { it.isNotEmpty() }
        } while (token != null && resp.records.isNotEmpty())
        return best.toSortedMap().map { (d, p) -> DayVal(d, p.second) }
    }

    /** Reads page by page daily mean and sample SD (Welford; only days with ≥ 2 measurements get an SD). */
    private suspend inline fun <reified T : Record> readDailyStats(
        range: TimeRangeFilter, zone: ZoneId, pick: (T) -> Iterable<Pair<Instant, Double>>,
    ): Pair<List<DayVal>, List<DayVal>> {
        // per day: [n, mean, m2]
        val acc = HashMap<LocalDate, DoubleArray>()
        var token: String? = null
        do {
            val resp = client.readRecords(ReadRecordsRequest(T::class, range, pageSize = 5000, pageToken = token))
            for (rec in resp.records) {
                for ((t, v) in pick(rec)) {
                    val a = acc.getOrPut(t.atZone(zone).toLocalDate()) { DoubleArray(3) }
                    a[0] += 1.0
                    val d = v - a[1]
                    a[1] += d / a[0]
                    a[2] += d * (v - a[1])
                }
            }
            token = resp.pageToken?.takeIf { it.isNotEmpty() }
        } while (token != null && resp.records.isNotEmpty())
        val sorted = acc.toSortedMap()
        val means = sorted.map { (d, a) -> DayVal(d, a[1]) }
        val sds = sorted.mapNotNull { (d, a) ->
            if (a[0] >= 2.0) DayVal(d, kotlin.math.sqrt((a[2] / (a[0] - 1.0)).coerceAtLeast(0.0))) else null
        }
        return means to sds
    }
}
