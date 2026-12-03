package com.watchage.futureself.lab

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Spec lab-call-speed task 11: a chip answer rendered ahead is reused only for the same age, question text and versions. */
class ChipCacheTest {
    private lateinit var root: File
    private val v = mapOf("voice_conds" to "cb/1", "face" to "SAM/1", "idle" to "LP/1", "filler_take" to "cb/raw/1", "filler_clip" to "clip/1")
    private fun cache() = LabCache(root, "rec1") { 5_000L }
    private val q = ChipPlan.QUESTIONS[0]
    private val text = "It was the late nights. They cost us two years."

    @Before fun setUp() { root = Files.createTempDirectory("chip").toFile() }
    @After fun tearDown() { root.deleteRecursively() }

    private fun bytes(s: String) = ("clip:$s").toByteArray() + ByteArray(32) { it.toByte() }

    private fun base(c: LabCache, tl: String = "as_is", bucket: Int = 72) {
        c.store(LabCache.VOICE_CONDS, bytes("vc"), v.getValue("voice_conds"))
        LabCache.itemsFor(tl, bucket).forEach { c.store(it, bytes(it), v.getValue(LabCache.kindOf(it))) }
    }

    private fun chip(c: LabCache, t: String = text, age: Double = 72.6, question: String = q) =
        c.storeChip("as_is", 72, age, question, t, listOf(bytes("a"), bytes("b")), v.getValue("filler_clip"))

    @Test fun a_stored_answer_is_found_for_the_same_age_question_and_versions() {
        val c = cache(); base(c); chip(c)
        val a = c.chip("as_is", 72, 72.6, q, v)
        assertNotNull(a); assertEquals(text, a!!.text); assertEquals(2, a.files.size)
        assertTrue(a.files.all { it.isFile })
        assertTrue(c.chipStored("as_is", 72, 72.6, q, v))
    }

    @Test fun another_age_question_or_version_never_plays_it() {
        val c = cache(); base(c); chip(c)
        assertNull(c.chip("as_is", 72, 72.7, q, v))                                          // exact looks age
        assertNull(c.chip("as_is", 72, 72.6, ChipPlan.QUESTIONS[1], v))                      // another question
        assertNull(c.chip("as_is", 72, 72.6, q, v + ("filler_clip" to "clip/2")))            // the lab was updated: rebuild whole
        assertNull(c.chip("fixed", 72, 72.6, q, v))
    }

    @Test fun a_changed_text_is_a_new_clip_and_the_text_item_names_the_line() {
        val c = cache(); base(c); chip(c)
        chip(c, t = "Not so many nights now. Keep it up.")
        assertEquals("Not so many nights now. Keep it up.", c.chip("as_is", 72, 72.6, q, v)!!.text)
    }

    @Test fun half_stored_or_missing_clips_never_play() {
        val c = cache(); base(c); chip(c)
        val key = LabCache.chipKey("as_is", 72, LabCache.textHash(text), 1, 72.6)
        c.file(key).delete()
        assertNull(c.chip("as_is", 72, 72.6, q, v))
        assertFalse(c.chipStored("as_is", 72, 72.6, q, v))
    }

    @Test fun a_new_voice_face_or_idle_clip_drops_the_answers_but_a_new_take_does_not() {
        val c = cache(); base(c); chip(c)
        c.store(LabCache.key("as_is", 72, "take_filler_sigh"), bytes("newtake"), v.getValue("filler_take"))
        assertNotNull(c.chip("as_is", 72, 72.6, q, v))
        c.store(LabCache.key("as_is", 72, "idle"), bytes("newidle"), v.getValue("idle"))
        assertNull(c.chip("as_is", 72, 72.6, q, v))
    }

    @Test fun an_answer_for_another_age_is_evicted_and_delete_wipes_everything() {
        val c = cache(); base(c); chip(c)
        c.evictOldFillers(mapOf("as_is" to 73.0))
        assertNull(c.chip("as_is", 72, 72.6, q, v))
        chip(c, age = 73.0)
        LabCache.wipeAll(root)
        assertFalse(root.exists())
    }

    @Test fun keys_are_safe_flat_names() {
        val k = LabCache.chipKey("fixed", 80, "0a1b2c3d", 3, 80.4)
        assertEquals("fillers/fixed_80.4_chip_0a1b2c3d_3.mp4", LabCache.fileName(k))
        assertTrue(LabCache.fileName(LabCache.chipTextKey("fixed", 80, q, 80.4)).endsWith(".json"))
        assertEquals("filler_clip", LabCache.kindOf(k))
        assertEquals("filler_clip", LabCache.kindOf(LabCache.thinkKey("as_is", 72, 1)))
        assertEquals("fillers/as_is_b72_think_1.mp4", LabCache.fileName(LabCache.thinkKey("as_is", 72, 1)))
        try { LabCache.fileName("as_is/72/chip_../../x_0@72.6"); org.junit.Assert.fail() } catch (_: IllegalArgumentException) { }
    }

    @Test fun the_script_request_has_only_engine_numbers_and_a_chip_question() {
        assertEquals(3, ChipPlan.QUESTIONS.size)
        val b = ChipPlan.request("dev", "fixed", 61.4, q, 40.2, "sleep", "go to bed by 11", 2.44)
        assertEquals("B", b.get("future").asString); assertEquals(61, b.get("looks").asInt); assertEquals(40, b.get("age").asInt)
        assertEquals(2.4, b.get("years_saved").asDouble, 0.0); assertEquals(q, b.get("question").asString)
        assertFalse(b.has("system"))
        assertFalse(ChipPlan.request("dev", "as_is", 61.4, q, 40.2, null, null, 0.0).has("years_saved"))
    }
}
