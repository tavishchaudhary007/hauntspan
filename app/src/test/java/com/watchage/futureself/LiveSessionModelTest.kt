package com.watchage.futureself

import com.watchage.data.db.HealthSnapshot
import com.watchage.network.tools.ToolContext
import com.watchage.network.tools.ToolRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Spec gemini-4-live-upgrade GL-5: the model constants and the one retry on the older model. */
class LiveSessionModelTest {
    private class Sock : LiveSocket {
        val sent = ArrayList<String>()
        var closed = false
        override fun send(text: String): Boolean { sent += text; return true }
        override fun close() { closed = true }
    }

    private class Harness(val haveFallback: Boolean = true, val fallbackWorks: Boolean = true) {
        val sockets = ArrayList<Sock>()
        val listeners = ArrayList<LiveSocketListener>()
        val events = ArrayList<String>()
        var fallbackTokenAsks = 0
        var ended: EndReason? = null
        val live = object : LiveEvents {
            override fun onModel(model: String, fallbackReason: String?) { events += "$model|${fallbackReason ?: ""}" }
            override fun onEnded(reason: EndReason) { ended = reason }
        }
        private fun connector(): LiveConnector = LiveConnector { l -> Sock().also { sockets += it; listeners += l; l.onOpen(it) } }
        private val ctx = ToolContext(fixture(), 33.0, LocalDate.of(2026, 11, 30))
        private val look = FutureAges.looks(ToolRegistry(ctx), 33.0, ctx.result)!![Timeline.AS_IS]!!
        val timers = ArrayList<() -> Unit>()
        val session: LiveSession = LiveSession(connector(), ToolRegistry(ctx), look, live,
            fallbackConnector = if (haveFallback) ({ fallbackTokenAsks++; if (fallbackWorks) connector() else null }) else null,
            schedule = { _, f -> timers += f }
        ) { block -> runBlocking { block() } }

        fun model(i: Int) = com.google.gson.JsonParser.parseString(sockets[i].sent.first()).asJsonObject.getAsJsonObject("setup").get("model").asString
        fun close(i: Int, code: Int) { listeners[i].onCloseCode(code); listeners[i].onClosed(failed = true) }

        companion object {
            fun fixture(): List<HealthSnapshot> {
                val today = LocalDate.of(2026, 11, 30)
                return (0 until 40).map { i ->
                    HealthSnapshot(
                        date = today.minusDays((39 - i).toLong()).toString(),
                        sleepDurationHours = 6.0, sleepRegularityIndex = 62.0, stepsPerDay = 5000.0,
                        hrZonesLowMinPerWeek = 60.0, hrZonesHighMinPerWeek = 4.0, strengthMinPerWeek = 0.0,
                        vo2MaxMlKgMin = 38.0, restingHrBpm = 66.0, leanMassFraction = 0.76,
                        computedWeeklyAge = null, chronologicalAge = 33.0, jurcaInputRestingHr = null
                    )
                }
            }
        }
    }

    @Test fun the_model_constants_are_gemini_4_live_and_the_old_one() {
        assertEquals("models/gemini-4-live", LiveConstants.MODEL)
        assertEquals("models/gemini-3.8-live", LiveConstants.FALLBACK_MODEL)
        assertEquals("Gacrux", LiveConstants.VOICE)
    }

    @Test fun no_setup_from_4_in_20_s_moves_to_3_8_once_and_ignores_the_old_socket() {
        val h = Harness()
        h.session.start()
        assertEquals(30_000L, LiveConstants.SETUP_TIMEOUT_MS)
        assertEquals(1, h.timers.size)
        h.timers[0]()                                      // 20 s, no setupComplete
        assertEquals(1, h.fallbackTokenAsks)
        assertEquals(LiveConstants.FALLBACK_MODEL, h.model(1))
        assertEquals(listOf("models/gemini-4-live|", "models/gemini-3.8-live|setup_timeout"), h.events)
        h.close(0, 1000)                                   // the old socket closing late changes nothing
        h.session.handle("""{"setupComplete":{}}""")
        assertEquals(LiveState.LIVE, h.session.state)
        assertEquals(null, h.ended)
        assertEquals(1, h.timers.size)                     // no timer on the fallback model
    }

    @Test fun a_timer_after_setup_does_nothing() {
        val h = Harness()
        h.session.start()
        h.session.handle("""{"setupComplete":{}}""")
        h.timers[0]()
        assertEquals(0, h.fallbackTokenAsks)
        assertEquals(LiveState.LIVE, h.session.state)
    }

    @Test fun a_working_first_connect_uses_4_and_never_asks_for_a_fallback_token() {
        val h = Harness()
        h.session.start()
        assertEquals(LiveConstants.MODEL, h.model(0))
        h.session.handle("""{"setupComplete":{}}""")
        assertEquals(LiveState.LIVE, h.session.state)
        assertEquals(0, h.fallbackTokenAsks)
        assertEquals(listOf("models/gemini-4-live|"), h.events)
    }

    @Test fun a_setup_failure_retries_exactly_once_on_3_8() {
        val h = Harness()
        h.session.start()
        h.close(0, 1007)                                   // "No matching speaker voice found": the setup is refused
        assertEquals(1, h.fallbackTokenAsks)
        assertEquals(2, h.sockets.size)
        assertEquals(LiveConstants.FALLBACK_MODEL, h.model(1))
        assertEquals(LiveConstants.FALLBACK_MODEL, h.session.model)
        assertEquals(listOf("models/gemini-4-live|", "models/gemini-3.8-live|setup_error"), h.events)
        assertNull(h.ended)
        h.session.handle("""{"setupComplete":{}}""")
        assertEquals(LiveState.LIVE, h.session.state)
    }

    @Test fun an_early_socket_close_also_retries_once_and_a_second_failure_ends_as_before() {
        val h = Harness()
        h.session.start()
        h.close(0, 1006)
        assertEquals("models/gemini-3.8-live|socket_closed", h.events.last())
        h.close(1, 1006)                                   // the retry fails too: no third try
        assertEquals(1, h.fallbackTokenAsks)
        assertEquals(2, h.sockets.size)
        assertEquals(EndReason.FAILED, h.ended)            // today's behaviour while connecting
        assertEquals(LiveState.ENDED, h.session.state)
    }

    @Test fun no_fallback_token_keeps_the_existing_failure() {
        val h = Harness(fallbackWorks = false)
        h.session.start()
        h.close(0, 1007)
        assertEquals(1, h.fallbackTokenAsks)
        assertEquals(1, h.sockets.size)
        assertEquals(EndReason.FAILED, h.ended)
    }

    @Test fun a_call_without_a_fallback_connector_fails_as_before() {
        val h = Harness(haveFallback = false)
        h.session.start()
        h.close(0, 1007)
        assertEquals(0, h.fallbackTokenAsks)
        assertEquals(EndReason.FAILED, h.ended)
    }

    @Test fun a_drop_after_setup_is_not_a_model_problem() {
        val h = Harness()
        h.session.start()
        h.session.handle("""{"setupComplete":{}}""")
        h.close(0, 1006)
        assertEquals(0, h.fallbackTokenAsks)               // no switch to 3.8
        assertEquals(LiveConstants.MODEL, h.session.model)
        assertEquals(EndReason.DROPPED, h.ended)           // no handle, so the existing drop path
    }

    @Test fun the_fallback_model_is_only_tried_by_the_primary() {
        val m = ModelFallback()
        assertFalse(m.shouldRetry(setupDone = true, haveFallback = true))
        assertFalse(m.shouldRetry(setupDone = false, haveFallback = false))
        assertTrue(m.shouldRetry(setupDone = false, haveFallback = true))
        assertFalse(m.shouldRetry(setupDone = false, haveFallback = true))
        assertEquals("setup_error", ModelFallback.reason(1007))
        assertEquals("socket_closed", ModelFallback.reason(1006))
    }

    @Test fun the_log_events_carry_no_token_or_key() {
        val h = Harness()
        h.session.start(); h.close(0, 1007)
        assertTrue(h.events.all { Regex("[A-Za-z0-9_\\-.]{21,}").findAll(it).none() })
    }
}
