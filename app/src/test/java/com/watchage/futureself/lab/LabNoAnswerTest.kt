package com.watchage.futureself.lab

import io.mockk.mockk
import io.mockk.verify
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec lab-call-no-answer (app side): NA-1 one speak in flight, NA-2 deadline, NA-3 empty turn, NA-4 notice. */
class LabNoAnswerTest {
    // ---- NA-3: an empty Gemini turn never drops a pending answer ----

    @Test fun an_empty_turn_is_ignored_while_an_answer_is_pending() {
        assertEquals(EmptyTurn.IGNORE_PENDING, LabRecovery.emptyTurn(speakInFlight = true, answerClip = false, answering = true))
        assertEquals(EmptyTurn.IGNORE_PENDING, LabRecovery.emptyTurn(speakInFlight = false, answerClip = true, answering = true))
        assertEquals(EmptyTurn.IGNORE_PENDING, LabRecovery.emptyTurn(speakInFlight = true, answerClip = true, answering = false))
    }

    @Test fun an_empty_turn_with_nothing_pending_keeps_the_old_behaviour() {
        assertEquals(EmptyTurn.ERROR_STATE, LabRecovery.emptyTurn(speakInFlight = false, answerClip = false, answering = true))   // a filler only
        assertEquals(EmptyTurn.NOTHING, LabRecovery.emptyTurn(speakInFlight = false, answerClip = false, answering = false))
    }

    @Test fun the_planner_knows_when_an_answer_clip_is_playing_or_waiting() {
        val p = PlaybackPlanner(Clip.Idle("idle.mp4"), LabConstants.FILLERS.map { Clip.Filler("$it.mp4") })
        assertFalse(p.hasAnswerClip)
        p.userStopped()                                   // a filler is playing: not an answer
        assertFalse(p.hasAnswerClip)
        p.answer(1, "second.mp4")                         // out of order: waiting for sentence 0
        assertTrue(p.hasAnswerClip)
        p.cancel()
        assertFalse(p.hasAnswerClip)
    }

    // ---- NA-1: one speak in flight; a new turn cancels the old ----

    @Test fun a_new_turn_takes_and_cancels_the_request_in_flight() {
        val f = SpeakInFlight()
        val c1 = mockk<okhttp3.Call>(relaxed = true)
        f.begin(1)
        assertTrue(f.attach(1, c1, "t1-aaaa"))
        assertTrue(f.active())
        val (call, rid) = f.take()!!                       // what bumpTurn cancels when turn 2 starts
        assertTrue(call === c1); assertEquals("t1-aaaa", rid)
        assertFalse(f.active())
        assertNull(f.take())                               // nothing left to cancel twice
    }

    @Test fun a_turn_replaced_before_its_connection_exists_is_not_attached() {
        val f = SpeakInFlight()
        f.begin(1)
        f.take()                                           // turn 2 started first
        f.begin(2)
        assertFalse(f.attach(1, mockk(relaxed = true), "t1-aaaa"))      // the caller cancels its own call
        assertTrue(f.active())                             // turn 2 is still pending
    }

    @Test fun an_old_turn_finishing_leaves_a_newer_request_alone() {
        val f = SpeakInFlight()
        val c2 = mockk<okhttp3.Call>(relaxed = true)
        f.begin(2); f.attach(2, c2, "t2-bbbb")
        f.finish(1)
        assertTrue(f.active())
        assertEquals("t2-bbbb", f.take()!!.second)
        f.begin(3); f.finish(3)
        assertFalse(f.active())
    }

    // ---- NA-1, NA-4: a timeout cancels before the retry and keeps the request id; the notice only for a real retry ----

    @Test fun a_retry_cancels_the_old_request_first_then_shows_the_notice() {
        val steps = ArrayList<String>()
        val started = LabRetry.begin(5, { 5 }, { steps += "cancel old" }, { steps += "notice" }, { steps += "clear" })
        assertTrue(started)
        assertEquals(listOf("cancel old", "notice"), steps)
    }

    @Test fun a_dropped_retry_shows_no_notice_and_clears_it() {
        val steps = ArrayList<String>()
        val started = LabRetry.begin(5, { 6 }, { steps += "cancel old" }, { steps += "notice" }, { steps += "clear" })
        assertFalse(started)
        assertEquals(listOf("clear"), steps)               // no cancel, no notice, nothing sent
    }

    // ---- NA-2: the deadline follows the lab's own fallback time ----

    private fun resp(req: Request, body: String, code: Int = 200) = Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
        .code(code).message("ok").body(body.toResponseBody("application/json".toMediaType())).build()

    private fun client(seen: MutableList<Pair<String, String>>, answer: (Request) -> String): LabClient =
        LabClient(OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            val b = okio.Buffer().also { r.body?.writeTo(it) }.readUtf8()
            seen += r.url.encodedPath to b
            resp(r, answer(r))
        }.build(), "https://ghost.example", "test-token")

    @Test fun the_app_reads_the_lab_fallback_time_from_health_and_waits_15_s_more() {
        val lab = client(ArrayList()) { """{"ready":true,"speak_fallback_s":90.0,"versions":{}}""" }
        assertNull(lab.speakFallbackS)
        assertTrue(lab.healthy())
        assertEquals(90.0, lab.speakFallbackS!!, 0.0)
        assertEquals(105_000L, SpeakDeadlines.ms(lab.speakFallbackS))
        val other = client(ArrayList()) { """{"ready":true,"speak_fallback_s":30}""" }
        other.healthy()
        assertEquals(45_000L, SpeakDeadlines.ms(other.speakFallbackS))     // not a copied constant
    }

    // ---- NA-1/NA-5: the request id goes to the lab and the cancel call carries it ----

    @Test fun speak_sends_the_request_id_and_hands_over_its_call() {
        val seen = ArrayList<Pair<String, String>>()
        val lab = client(seen) {
            """{"index":0,"text":"Hi.","url":"/clips/s/a.mp4","lipsync":true,"words":[]}""" + "\n" + """{"done":true}""" + "\n"
        }
        var handed: okhttp3.Call? = null
        val lines = ArrayList<SpokenLine>()
        lab.speak("s".repeat(24), "as_is", listOf("Hi."), "t3-beef", onCall = { handed = it }) { lines += it }
        assertNotNull(handed)
        assertEquals(1, lines.size)
        val (path, body) = seen.single()
        assertEquals("/lab/speak", path)
        assertTrue(body, body.contains("\"request_id\":\"t3-beef\""))
        assertFalse(body.contains("test-token"))
    }

    @Test fun cancel_speak_posts_the_request_id_and_never_throws() {
        val seen = ArrayList<Pair<String, String>>()
        val lab = client(seen) { """{"cancelled":1}""" }
        lab.cancelSpeak("s".repeat(24), "t3-beef")
        lab.cancelSpeak("s".repeat(24), null)
        assertEquals("/lab/speak/cancel", seen[0].first)
        assertTrue(seen[0].second.contains("\"request_id\":\"t3-beef\""))
        assertFalse(seen[1].second.contains("request_id"))                 // all of the session's requests
        val broken = LabClient(OkHttpClient.Builder().addInterceptor { throw java.io.IOException("tunnel gone") }.build(), "https://ghost.example", "t")
        broken.cancelSpeak("s".repeat(24), "t3-beef")                      // best effort: no exception
    }
}
