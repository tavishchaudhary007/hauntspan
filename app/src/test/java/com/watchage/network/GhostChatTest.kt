package com.watchage.network

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.watchage.Evidence
import com.watchage.engine.AgeResult
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class GhostChatTest {

    private val computed = AgeResult.Computed(
        weeklyAge = 35.0,
        rangeLow = 33.0,
        rangeHigh = 37.0,
        paceOfAging = 1.0,
        perMetricYears = mapOf("steps" to -1.0, "resting_hr" to 0.5),
        notableEvents = listOf("HR spike 2-3 AM on 3 nights"),
        isFullyCalibrated = true
    )

    private val url = "https://ghost.example/"

    /** Client whose interceptor records the request body and answers without any network. */
    private class Capture(private val code: Int = 200, private val reply: String = "{\"message\":\"Boo\"}") {
        var body: String? = null
        var token: String? = null
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val buffer = Buffer()
            chain.request().body?.writeTo(buffer)
            body = buffer.readUtf8()
            token = chain.request().header(GhostDoctorClient.TOKEN_HEADER)
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("test")
                .body(reply.toResponseBody("application/json".toMediaType()))
                .build()
        }).build()
    }

    private fun JsonObject.keys() = keySet().toSet()

    @Test
    fun `request holds only action, question, history and summary JSON`() {
        val cap = Capture()
        val history = listOf(ChatTurn(ChatTurn.ROLE_USER, "hi"), ChatTurn(ChatTurn.ROLE_GHOST, "boo"))

        val reply = GhostDoctorClient(cap.client).askGhostDoctor("Why did my age go up?", history, computed, url, token = "t0ken")

        assertEquals("Boo", reply)
        assertEquals("t0ken", cap.token)
        val root = JsonParser.parseString(cap.body).asJsonObject
        assertEquals(setOf("action", "question", "history", "summary"), root.keys())
        assertEquals("chat", root["action"].asString)
        assertEquals(
            setOf("age", "range", "pace", "perMetricYears", "notableEvents"),
            root["summary"].asJsonObject.keys()
        )
        // Per-metric years are plain numbers, not raw series.
        root["summary"].asJsonObject["perMetricYears"].asJsonObject.entrySet().forEach {
            assertTrue(it.value.isJsonPrimitive && it.value.asJsonPrimitive.isNumber)
        }
        // Each history turn has only role + text.
        root["history"].asJsonArray.forEach {
            assertEquals(setOf("role", "text"), it.asJsonObject.keys())
        }
    }

    @Test
    fun `question is capped and history keeps only the last few messages`() {
        val long = "x".repeat(Evidence.GHOST_CHAT_MAX_QUESTION_CHARS + 50)
        val history = (1..20).map { ChatTurn(ChatTurn.ROLE_USER, "m$it") }

        val req = buildGhostChatRequest(long, history, computed)

        assertEquals(Evidence.GHOST_CHAT_MAX_QUESTION_CHARS, req.question.length)
        assertEquals(Evidence.GHOST_CHAT_HISTORY_MESSAGES, req.history.size)
        assertEquals("m20", req.history.last().text)
    }

    @Test
    fun `server error gives a short template reply with only computed numbers`() {
        val cap = Capture(code = 502, reply = "{\"error\":\"ghost unavailable\"}")
        val reply = GhostDoctorClient(cap.client).askGhostDoctor("hi", emptyList(), computed, url)
        assertTrue(reply.contains("35.0"))
        assertTrue(reply.contains("33.0–37.0"))
        assertTrue(reply.startsWith(GhostDoctorClient.LOST_SIGNAL))
    }

    @Test
    fun `network failure and blank url both give the template reply`() {
        val failing = OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw IOException("offline") })
            .build()
        val client = GhostDoctorClient(failing)

        assertEquals(client.chatLostSignal(computed), client.askGhostDoctor("hi", emptyList(), computed, url))
        assertEquals(client.chatFallback(computed), client.askGhostDoctor("hi", emptyList(), computed, ""))
        // Plain http is never used (the PC proxy is gone; cleartext is off).
        assertEquals(client.chatFallback(computed), client.askGhostDoctor("hi", emptyList(), computed, "http://ghost.example/"))
    }

    @Test
    fun `rate limiter blocks after the limit and frees up when the window passes`() {
        var now = 0L
        val limiter = ChatRateLimiter(maxPerWindow = 2, windowMs = 1000L, clock = { now })

        assertEquals(0L, limiter.tryAcquire())
        assertEquals(0L, limiter.tryAcquire())
        assertTrue(limiter.tryAcquire() > 0L)

        now = 1000L
        assertFalse(limiter.tryAcquire() > 0L)
    }
}
