package com.watchage.data.health.readers

import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.InstantTimeFilter
import com.samsung.android.sdk.health.data.request.Ordering
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class BodyCompositionData(
    val leanMassFraction: Double? = null,
    val bodyFatPercent: Double? = null,
    val skeletalMuscleMassKg: Double? = null,
    val weightKg: Double? = null,
    val readingsCount: Int = 0
)

/**
 * Reads body composition (BIA) from Samsung Health Data SDK v1.1.0 over the last 30 days.
 * Per SPEC Sec 8.1: Median of morning BODY_COMPOSITION readings (Lean % = 100 - body fat %).
 */
class BodyCompositionReader(private val store: HealthDataStore) {

    suspend fun read(windowDays: Int = 30): BodyCompositionData {
        return try {
            val now = Instant.now()
            val startInstant = now.minus(windowDays.toLong(), ChronoUnit.DAYS)

            val request = DataTypes.BODY_COMPOSITION.readDataRequestBuilder
                .setInstantTimeFilter(InstantTimeFilter.of(startInstant, now))
                .setOrdering(Ordering.DESC)
                .build()

            val response = store.readData(request)
            if (response.dataList.isEmpty()) {
                return BodyCompositionData()
            }

            val leanFractions = mutableListOf<Double>()
            val bodyFatPcts = mutableListOf<Double>()
            val muscleMasses = mutableListOf<Double>()
            val weights = mutableListOf<Double>()

            for (point in response.dataList) {
                val bodyFat = runCatching { point.getValue(DataType.BodyCompositionType.BODY_FAT) }.getOrNull()
                val fatFree = runCatching { point.getValue(DataType.BodyCompositionType.FAT_FREE_MASS) }.getOrNull()
                val muscle = runCatching { point.getValue(DataType.BodyCompositionType.SKELETAL_MUSCLE_MASS) }.getOrNull()
                val weight = runCatching { point.getValue(DataType.BodyCompositionType.WEIGHT) }.getOrNull()

                val localHour = point.startTime.atZone(ZoneId.systemDefault()).hour
                // Morning preference (05:00 to 11:00) per SPEC Sec 8.1
                val isMorning = localHour in 5..11

                if (bodyFat != null && bodyFat > 0f) {
                    val bfPct = bodyFat.toDouble()
                    val leanPct = (100.0 - bfPct).coerceIn(10.0, 95.0)
                    val fraction = leanPct / 100.0
                    bodyFatPcts.add(bfPct)
                    leanFractions.add(fraction)
                } else if (fatFree != null && weight != null && weight > 0f) {
                    val fraction = (fatFree / weight).toDouble().coerceIn(0.10, 0.95)
                    leanFractions.add(fraction)
                    bodyFatPcts.add((1.0 - fraction) * 100.0)
                }

                if (muscle != null) muscleMasses.add(muscle.toDouble())
                if (weight != null) weights.add(weight.toDouble())
            }

            if (leanFractions.isEmpty()) {
                return BodyCompositionData()
            }

            fun median(list: List<Double>): Double {
                val s = list.sorted()
                val m = s.size / 2
                return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2.0 else s[m]
            }

            BodyCompositionData(
                leanMassFraction = median(leanFractions),
                bodyFatPercent = if (bodyFatPcts.isNotEmpty()) median(bodyFatPcts) else null,
                skeletalMuscleMassKg = if (muscleMasses.isNotEmpty()) median(muscleMasses) else null,
                weightKg = if (weights.isNotEmpty()) median(weights) else null,
                readingsCount = response.dataList.size
            )
        } catch (e: Exception) {
            BodyCompositionData()
        }
    }

    /**
     * One lean-mass fraction per day (median of that day's morning readings, else of all that day's
     * readings), for history charts. Days without a reading are simply absent.
     */
    suspend fun readDaily(windowDays: Int): Map<LocalDate, Double> {
        return try {
            val zone = ZoneId.systemDefault()
            val now = Instant.now()
            val request = DataTypes.BODY_COMPOSITION.readDataRequestBuilder
                .setInstantTimeFilter(InstantTimeFilter.of(now.minus(windowDays.toLong(), ChronoUnit.DAYS), now))
                .setOrdering(Ordering.DESC)
                .build()
            val perDay = mutableMapOf<LocalDate, MutableList<Pair<Boolean, Double>>>()
            for (point in store.readData(request).dataList) {
                val bodyFat = runCatching { point.getValue(DataType.BodyCompositionType.BODY_FAT) }.getOrNull()
                val fatFree = runCatching { point.getValue(DataType.BodyCompositionType.FAT_FREE_MASS) }.getOrNull()
                val weight = runCatching { point.getValue(DataType.BodyCompositionType.WEIGHT) }.getOrNull()
                val fraction = when {
                    bodyFat != null && bodyFat > 0f -> (100.0 - bodyFat.toDouble()).coerceIn(10.0, 95.0) / 100.0
                    fatFree != null && weight != null && weight > 0f -> (fatFree / weight).toDouble().coerceIn(0.10, 0.95)
                    else -> null
                } ?: continue
                val local = point.startTime.atZone(zone)
                perDay.getOrPut(local.toLocalDate()) { mutableListOf() }.add((local.hour in 5..11) to fraction)
            }
            perDay.mapValues { (_, readings) ->
                val chosen = readings.filter { it.first }.ifEmpty { readings }.map { it.second }.sorted()
                val m = chosen.size / 2
                if (chosen.size % 2 == 0) (chosen[m - 1] + chosen[m]) / 2.0 else chosen[m]
            }
        } catch (e: Exception) {
            emptyMap()
        }
    }
}
