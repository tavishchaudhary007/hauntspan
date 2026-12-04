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

        val narration = client.fetchNarration(mockComputed, url = "")
        assertNotNull(narration)
        assertTrue(narration.contains("Ghost Doctor", ignoreCase = true))
        assertTrue(narration.contains("35.0"))
        assertTrue(narration.contains("33.0–37.0"))
        assertTrue(narration.contains("1.00×"))

        val failing = GhostDoctorClient(
            OkHttpClient.Builder().addInterceptor(okhttp3.Interceptor { throw java.io.IOException("offline") }).build()
        )
        val unreachableNarration = failing.fetchNarration(mockComputed, url = "https://ghost.example/")
        assertNotNull(unreachableNarration)
        assertTrue(unreachableNarration.startsWith(GhostDoctorClient.LOST_SIGNAL))
        assertTrue(unreachableNarration.contains("Ghost Doctor", ignoreCase = true))
        assertTrue(unreachableNarration.contains("35.0"))
    }

    @Test
    fun `when insufficient data, returns helpful calibration message`() {
        val client = GhostDoctorClient(OkHttpClient())
        val insufficient = AgeResult.Insufficient(
            daysAvailable = 14,
            message = "Calibrating manor"
        )

        val narration = client.fetchNarrationForInsufficient(insufficient)
        assertNotNull(narration)
        assertTrue(narration.contains("14 of 21"))
        assertTrue(narration.contains("Ghost Doctor", ignoreCase = true))
    }

    @Test
    fun `502 tries become one short log note and bad bodies give nothing`() {
        val client = GhostDoctorClient(OkHttpClient())
        val body = """{"error":"ghost unavailable","tries":[{"model":"primary","ms":120,"error":"429"},""" +
            """{"model":"fallback","ms":25000,"error":"timeout"}]}"""
        org.junit.Assert.assertEquals(" [primary 0.1s 429 | fallback 25.0s timeout]", client.triesNote(body))
        org.junit.Assert.assertEquals("", client.triesNote("""{"error":"ghost unavailable"}"""))
        org.junit.Assert.assertEquals("", client.triesNote("not json"))
        org.junit.Assert.assertEquals("", client.triesNote(null))
    }
}
