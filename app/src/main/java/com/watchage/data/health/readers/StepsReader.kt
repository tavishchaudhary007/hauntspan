package com.watchage.data.health.readers

import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.data.AggregatedData
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.LocalTimeFilter
import com.samsung.android.sdk.health.data.request.LocalTimeGroup
import com.samsung.android.sdk.health.data.request.LocalTimeGroupUnit
import com.samsung.android.sdk.health.data.response.DataResponse
import java.time.LocalDate
import java.time.ZoneId

/**
 * Reads step count data using Samsung Health Data SDK v1.1.0 AggregateRequest.
 */
class StepsReader(private val store: HealthDataStore) {

    /**
     * Reads total steps for a single calendar day.
     */
    suspend fun readStepsForDay(day: LocalDate): Double? {
        return try {
            val filter = LocalTimeFilter.of(day.atStartOfDay(), day.plusDays(1).atStartOfDay())
            val request = DataType.StepsType.TOTAL.requestBuilder
                .setLocalTimeFilter(filter)
                .build()
            val response: DataResponse<AggregatedData<Long>> = store.aggregateData(request)
            response.dataList.firstOrNull()?.value?.toDouble()
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Reads daily steps for a date range [startDate, endDate] inclusive.
     */
    suspend fun readDailyStepsRange(startDate: LocalDate, endDate: LocalDate): Map<LocalDate, Double> {
        return try {
            val filter = LocalTimeFilter.of(startDate.atStartOfDay(), endDate.plusDays(1).atStartOfDay())
            val group = LocalTimeGroup.of(LocalTimeGroupUnit.DAILY, 1)
            val request = DataType.StepsType.TOTAL.requestBuilder
                .setLocalTimeFilterWithGroup(filter, group)
                .build()
            val response: DataResponse<AggregatedData<Long>> = store.aggregateData(request)
            val result = mutableMapOf<LocalDate, Double>()
            for (agg in response.dataList) {
                val sTime = agg.startTime ?: continue
                val date = sTime.atZone(ZoneId.systemDefault()).toLocalDate()
                val steps = agg.value?.toDouble() ?: continue
                result[date] = steps
            }
            result
        } catch (e: Exception) {
            emptyMap()
        }
    }
}
