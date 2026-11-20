package com.watchage.network

import com.watchage.engine.AgeResult
import okhttp3.OkHttpClient
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GhostDoctorClientTest {

    @Test
    fun `when endpoint is blank or unreachable, returns offline template without crashing`() {
        val client = GhostDoctorClient(OkHttpClient())
        val mockComputed = AgeResult.Computed(
            weeklyAge = 35.0,
            rangeLow = 33.0,
            rangeHigh = 37.0,
            paceOfAging = 1.0,
            perMetricYears = mapOf("steps" to -1.0, "rhr" to 0.5),
            notableEvents = listOf("Elevated resting HR"),
            isFullyCalibrated = true
        )

        val narration = client.fetchNarration(mockComputed)
        assertNotNull(narration)
        assertTrue(narration!!.contains("ghost-doctor"))
    }
}
