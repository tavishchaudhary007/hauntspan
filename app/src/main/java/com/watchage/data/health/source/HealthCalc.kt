package com.watchage.data.health.source

import com.watchage.data.health.readers.BodyCompositionData
import com.watchage.data.health.readers.DailyExercise
import com.watchage.data.health.readers.ExerciseData
import com.watchage.data.health.readers.HeartRateData
import com.watchage.data.health.readers.SleepData
import com.watchage.data.health.readers.SleepHistory
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min

/**
 * Spec health-connect-source HC-2: the rules the Samsung readers apply, as pure functions over plain inputs, so Health Connect
 * records give the same numbers (same thresholds, windows, medians and zone rule). Unit-tested without Android.
 */
object HealthCalc {
    data class Stage(val start: Instant, val end: Instant, val awake: Boolean)
    data class Sleep(val start: Instant, val end: Instant, val stages: List<Stage> = emptyList())
    data class Hr(val time: Instant, val bpm: Double)
    enum class Kind { RUN, STRENGTH, OTHER }
    data class Workout(val start: Instant, val end: Instant, val kind: Kind, val title: String?, val meanHr: Double?, val maxHr: Double?)
    data class Reading(val time: Instant, val value: Double)
    data class Body(val time: Instant, val bodyFatPct: Double? = null, val leanKg: Double? = null, val weightKg: Double? = null)

    const val SRI_WINDOW_DAYS = 14

    fun median(v: List<Double>): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted(); val m = s.size / 2
        return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2.0 else s[m]
    }

    private fun asleepHours(s: Sleep): Double {
        val ms = if (s.stages.isNotEmpty()) s.stages.filter { !it.awake }.sumOf { Duration.between(it.start, it.end).toMillis() }
            else Duration.between(s.start, s.end).toMillis()
        return ms / 3_600_000.0
    }

    /** SleepReader.read: median asleep hours of nights of 3 h or more, the 14-day SRI, the sessions. */
    fun sleep(sessions: List<Sleep>, startInstant: Instant, windowDays: Int): SleepData {
        if (sessions.isEmpty()) return SleepData()
        val nights = sessions.map { asleepHours(it) }.filter { it >= 3.0 }
        return SleepData(median(nights), sri(sessions, startInstant, windowDays), nights.size, sessions.map { it.start to it.end })
    }

    /** SleepReader.readDailySleepRange: asleep hours per start date, sessions of 1 h or more. */
    fun dailySleep(sessions: List<Sleep>, zone: ZoneId): Map<LocalDate, Double> {
        val out = HashMap<LocalDate, Double>()
        for (s in sessions) {
            val h = asleepHours(s)
            if (h >= 1.0) { val d = s.start.atZone(zone).toLocalDate(); out[d] = (out[d] ?: 0.0) + h }
        }
        return out
    }

    /** SleepReader.readHistory: sessions since [firstDay] and the rolling 14-day SRI at the end of each day. */
    fun sleepHistory(sessions: List<Sleep>, today: LocalDate, windowDays: Int, zone: ZoneId): SleepHistory {
        val firstDay = today.minusDays(windowDays.toLong())
        val sri = HashMap<LocalDate, Double>()
        var day = firstDay
        while (!day.isAfter(today)) {
            val ws = day.minusDays(SRI_WINDOW_DAYS - 1L).atStartOfDay(zone).toInstant()
            val we = day.plusDays(1).atStartOfDay(zone).toInstant()
            val inWindow = sessions.filter { it.end > ws && it.start < we }
            if (inWindow.isNotEmpty()) sri(inWindow, ws, SRI_WINDOW_DAYS)?.let { sri[day] = it }
            day = day.plusDays(1)
        }
        val from = firstDay.atStartOfDay(zone).toInstant()
        return SleepHistory(sessions.filter { it.start >= from }.map { it.start to it.end }, sri)
    }

    /** Sleep Regularity Index: minute-by-minute asleep state compared with 24 h later, 200p - 100, clamped to 0..100. */
    fun sri(sessions: List<Sleep>, startInstant: Instant, windowDays: Int): Double? {
        val total = windowDays * 24 * 60
        val asleep = BooleanArray(total)
        fun mark(a: Instant, b: Instant) {
            val s = max(0, min(total, ChronoUnit.MINUTES.between(startInstant, a).toInt()))
            val e = max(0, min(total, ChronoUnit.MINUTES.between(startInstant, b).toInt()))
            for (m in s until e) asleep[m] = true
        }
        for (s in sessions) if (s.stages.isNotEmpty()) s.stages.filter { !it.awake }.forEach { mark(it.start, it.end) } else mark(s.start, s.end)
        val day = 24 * 60
        val pairs = total - day
        if (pairs <= 0) return null
        var same = 0
        for (t in 0 until pairs) if (asleep[t] == asleep[t + day]) same++
        return (200.0 * same / pairs - 100.0).coerceIn(0.0, 100.0)
    }

    /**
     * HeartRateReader.read as the app calls it (no sleep sessions passed): resting HR is the median of the phone's resting heart rate
     * readings when the source has them (HC-2), else the 10th percentile of samples between 01:00 and 05:59 (today's rule).
     */
    fun heartRate(samples: List<Hr>, resting: List<Reading>, now: Instant, zone: ZoneId): HeartRateData {
        if (samples.isEmpty() && resting.isEmpty()) return HeartRateData()
        val todayStart = now.truncatedTo(ChronoUnit.DAYS)
        val coverage = samples.filter { it.time >= todayStart }.size >= 10 * 60       // about one sample a minute for 10 h
        val restingVals = resting.map { it.value }.filter { it in 28.0..120.0 }
        val rhr = median(restingVals) ?: run {
            val night = samples.filter { it.time.atZone(zone).hour in 1..5 && it.bpm in 28.0..120.0 }.map { it.bpm }.sorted()
            if (night.isEmpty()) null else night[(night.size * 0.10).toInt()]
        }
        return HeartRateData(rhr, if (rhr == null) 0 else max(restingVals.size, 1), coverage)
    }

    fun isStrength(w: Workout): Boolean {
        val t = w.title?.lowercase() ?: ""
        return w.kind == Kind.STRENGTH || t.contains("strength") || t.contains("weight") || t.contains("gym") ||
            t.contains("hiit") || t.contains("squat") || t.contains("bench")
    }

    private fun minutes(w: Workout) = Duration.between(w.start, w.end).toMinutes().toDouble()

    /** ExerciseReader.read: VO2max (median of 2+ readings in 90 days), HRmax, and zone and strength minutes per week over 28 days. */
    fun exercise(workouts: List<Workout>, vo2: List<Reading>, now: Instant, age: Double, restingHr: Double?): ExerciseData {
        val tanaka = 208.0 - 0.7 * age
        val vo2Vals = vo2.filter { it.time >= now.minus(90, ChronoUnit.DAYS) }.map { it.value }.filter { it > 10.0 && it < 90.0 }
        val medianVo2 = if (vo2Vals.size >= 2) median(vo2Vals) else null
        val stale = vo2.none { it.time >= now.minus(60, ChronoUnit.DAYS) }
        if (workouts.isEmpty()) return ExerciseData(vo2MaxMlKgMin = medianVo2, isVo2MaxStale = stale, hrMaxBpm = tanaka)
        val hrMax = max(tanaka, workouts.mapNotNull { it.maxHr }.filter { it < 230.0 }.maxOrNull() ?: 0.0)
        val rhr = restingHr ?: 60.0
        val reserve = max(20.0, hrMax - rhr)
        var strength = 0.0; var low = 0.0; var high = 0.0
        for (w in workouts.filter { it.start >= now.minus(28, ChronoUnit.DAYS) }) {
            val m = minutes(w)
            if (isStrength(w)) strength += m
            val mean = w.meanHr
            if (mean != null && mean > rhr) {
                val pct = (mean - rhr) / reserve
                if (pct >= 0.80) high += m else if (pct >= 0.40) low += m
            }
        }
        return ExerciseData(medianVo2, stale, low / 4.0, high / 4.0, strength / 4.0, hrMax, workouts.count { it.kind == Kind.RUN })
    }

    /** ExerciseReader.readDaily: per-day zone and strength minutes and that day's VO2max (here from the VO2max readings). */
    fun dailyExercise(workouts: List<Workout>, vo2: List<Reading>, age: Double, restingHr: Double?, zone: ZoneId): Map<LocalDate, DailyExercise> {
        if (workouts.isEmpty()) return emptyMap()
        val hrMax = max(208.0 - 0.7 * age, workouts.mapNotNull { it.maxHr }.filter { it < 230.0 }.maxOrNull() ?: 0.0)
        val rhr = restingHr ?: 60.0
        val reserve = max(20.0, hrMax - rhr)
        val vo2ByDay = vo2.filter { it.value > 10.0 && it.value < 90.0 }.groupBy { it.time.atZone(zone).toLocalDate() }
        return workouts.groupBy { it.start.atZone(zone).toLocalDate() }.mapValues { (d, day) ->
            var low = 0.0; var high = 0.0; var strength = 0.0
            for (w in day) {
                val m = minutes(w)
                if (isStrength(w)) strength += m
                val mean = w.meanHr
                if (mean != null && mean > rhr) {
                    val pct = (mean - rhr) / reserve
                    if (pct >= 0.80) high += m else if (pct >= 0.40) low += m
                }
            }
            DailyExercise(low, high, strength, vo2ByDay[d]?.map { it.value }?.average())
        }
    }

    /** One body reading's lean fraction: 100 - body fat %, else lean kg / weight kg (BodyCompositionReader's two ways). */
    fun leanFraction(b: Body): Double? = when {
        b.bodyFatPct != null && b.bodyFatPct > 0.0 -> (100.0 - b.bodyFatPct).coerceIn(10.0, 95.0) / 100.0
        b.leanKg != null && b.weightKg != null && b.weightKg > 0.0 -> (b.leanKg / b.weightKg).coerceIn(0.10, 0.95)
        else -> null
    }

    fun body(readings: List<Body>): BodyCompositionData {
        val lean = readings.mapNotNull { leanFraction(it) }
        if (lean.isEmpty()) return BodyCompositionData()
        return BodyCompositionData(
            leanMassFraction = median(lean),
            bodyFatPercent = median(lean.map { (1.0 - it) * 100.0 }),
            weightKg = median(readings.mapNotNull { it.weightKg }),
            readingsCount = readings.size
        )
    }

    /** BodyCompositionReader.readDaily: the median of the day's morning readings (05:00 to 11:59), else of all that day's readings. */
    fun dailyBody(readings: List<Body>, zone: ZoneId): Map<LocalDate, Double> =
        readings.mapNotNull { b -> leanFraction(b)?.let { b.time.atZone(zone) to it } }
            .groupBy { it.first.toLocalDate() }
            .mapValues { (_, day) -> median(day.filter { it.first.hour in 5..11 }.ifEmpty { day }.map { it.second })!! }

    /**
     * Health Connect keeps body fat, lean mass and weight as separate records: each body fat or lean mass reading is paired with the
     * same day's nearest weight, so the two ways above work as with Samsung's combined body composition reading.
     */
    fun pairBody(bodyFat: List<Reading>, lean: List<Reading>, weight: List<Reading>, zone: ZoneId): List<Body> {
        fun nearestWeight(t: Instant): Double? = weight.filter { it.time.atZone(zone).toLocalDate() == t.atZone(zone).toLocalDate() }
            .minByOrNull { kotlin.math.abs(Duration.between(it.time, t).toMillis()) }?.value
        return bodyFat.map { Body(it.time, bodyFatPct = it.value, weightKg = nearestWeight(it.time)) } +
            lean.map { Body(it.time, leanKg = it.value, weightKg = nearestWeight(it.time)) }
    }

    /** A workout's mean and max heart rate from the samples inside it (Health Connect keeps them as separate records). */
    fun withHeartRate(start: Instant, end: Instant, kind: Kind, title: String?, samples: List<Hr>): Workout {
        val inside = samples.filter { it.time >= start && it.time <= end }.map { it.bpm }
        return Workout(start, end, kind, title, if (inside.isEmpty()) null else inside.average(), inside.maxOrNull())
    }
}
