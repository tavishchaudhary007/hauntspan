package com.watchage.data.health.readers

import com.samsung.android.sdk.healthdata.HealthConstants
import com.samsung.android.sdk.healthdata.HealthDataResolver
import com.samsung.android.sdk.healthdata.HealthDataStore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.util.concurrent.TimeUnit

data class ExerciseData(
    /** HR zones 1–3 (moderate aerobic) minutes in the last 7 days. */
    val zonesLowMinPerWeek: Double?,
    /** HR zones 4–5 (vigorous aerobic) minutes in the last 7 days. */
    val zonesHighMinPerWeek: Double?,
    /** Muscle-strengthening minutes in the last 7 days. */
    val strengthMinPerWeek: Double?,
    /** VO2max (mL/kg/min) as reported by Samsung Health, if available. */
    val vo2MaxMlKgMin: Double?
)

class ExerciseReader(private val store: HealthDataStore) {

    // Samsung Health exercise type IDs for strength activities
    // [Design choice] Based on Samsung Health SDK ExerciseConstants
    private val strengthTypes = setOf(
        HealthConstants.Exercise.ExerciseType.WEIGHT_MACHINE,
        HealthConstants.Exercise.ExerciseType.CHIN_UP,
        HealthConstants.Exercise.ExerciseType.PUSH_UP,
        HealthConstants.Exercise.ExerciseType.SIT_UP,
        HealthConstants.Exercise.ExerciseType.FREE_WEIGHTS,
        HealthConstants.Exercise.ExerciseType.EXERCISE_BIKE,
        HealthConstants.Exercise.ExerciseType.ROWING_MACHINE
    )

    suspend fun read(chronologicalAge: Double = 40.0): ExerciseData = suspendCancellableCoroutine { cont ->
        val resolver = HealthDataResolver(store, null)
        val endMs = System.currentTimeMillis()
        val startMs = endMs - TimeUnit.DAYS.toMillis(7)

        val request = HealthDataResolver.ReadRequest.Builder()
            .setDataType(HealthConstants.Exercise.HEALTH_DATA_TYPE)
            .setLocalTimeRange(
                HealthConstants.Exercise.START_TIME,
                HealthConstants.Exercise.TIME_OFFSET,
                startMs,
                endMs
            )
            .build()

        try {
            resolver.read(request).setResultListener { result ->
                result.use { r ->
                    var zonesLow = 0.0
                    var zonesHigh = 0.0
                    var strength = 0.0
                    var vo2max: Double? = null

                    // Estimated HRmax using 220-age rule [Tanaka et al. 2001 JACC]
                    val hrMax = 220.0 - chronologicalAge
                    // 70% HRR threshold (moderate/vigorous boundary) assuming RHR=60
                    val hrModerateLow = hrMax * 0.40
                    val hrModerateHigh = hrMax * 0.70

                    val it = r.iterator()
                    while (it.hasNext()) {
                        val row = it.next()
                        val type = runCatching { row.getInt(HealthConstants.Exercise.EXERCISE_TYPE) }.getOrNull() ?: continue
                        val durationMs = runCatching { row.getLong(HealthConstants.Exercise.DURATION) }.getOrNull() ?: continue
                        val avgHr = runCatching { row.getDouble(HealthConstants.Exercise.MEAN_HEART_RATE) }.getOrNull()
                        val durationMin = durationMs / 60_000.0

                        // VO2max: use the highest reported value
                        val v = runCatching { row.getDouble(HealthConstants.Exercise.VO2_MAX) }.getOrNull()
                        if (v != null && v > 0) vo2max = maxOf(vo2max ?: 0.0, v)

                        if (strengthTypes.contains(type)) {
                            strength += durationMin
                        } else if (avgHr != null) {
                            when {
                                avgHr >= hrModerateHigh -> zonesHigh += durationMin
                                avgHr >= hrModerateLow -> zonesLow += durationMin
                                // below moderate: not counted
                            }
                        }
                    }

                    cont.resume(
                        ExerciseData(
                            zonesLowMinPerWeek = zonesLow.takeIf { it > 0 },
                            zonesHighMinPerWeek = zonesHigh.takeIf { it > 0 },
                            strengthMinPerWeek = strength.takeIf { it > 0 },
                            vo2MaxMlKgMin = vo2max
                        )
                    )
                }
            }
        } catch (e: Exception) {
            cont.resume(ExerciseData(null, null, null, null))
        }
    }
}
