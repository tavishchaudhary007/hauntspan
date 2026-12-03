package com.watchage.futureself.lab

import com.watchage.futureself.Timeline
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

/** Spec lab-call-speed SP-8 (task 8): the greeting rendered before the call, reused only for the same age, line and versions. */
class GreetingCacheTest {
    private lateinit var root: File
    private val v = mapOf("voice_conds" to "cb/1", "face" to "SAM/1", "idle" to "LP/1", "filler_take" to "cb/raw/1", "filler_clip" to "clip/1")
    private fun cache() = LabCache(root, "rec1") { 5_000L }

    @Before fun setUp() { root = Files.createTempDirectory("greeting").toFile() }
    @After fun tearDown() { root.deleteRecursively() }

    private fun bytes(s: String) = ("clip:$s").toByteArray() + ByteArray(32) { it.toByte() }

    /** The face, idle clip, takes and voice the greeting is rendered from, for one future and bucket. */
    private fun base(c: LabCache, tl: String = "as_is", bucket: Int = 72) {
        c.store(LabCache.VOICE_CONDS, bytes("vc"), v.getValue("voice_conds"))
        LabCache.itemsFor(tl, bucket).forEach { c.store(it, bytes(it), v.getValue(LabCache.kindOf(it))) }
    }

    private fun greeting(c: LabCache, g: GreetingLine.Job, version: String = v.getValue("filler_clip")) {
        g.sentences.indices.forEach { i -> c.store(LabCache.greetKey(g.timeline.id, g.bucket, g.hash, i, g.age), bytes("g$i"), version) }
    }

    private val job = GreetingLine.job(Timeline.AS_IS, 72.6, 33.0, "sleep")
    private val n = job.sentences.size

    // ---- the line ----

    @Test fun the_line_follows_the_prompts_opening_and_names_the_worst_habit() {
        assertEquals("So... you finally called. Sit down, we need to talk about your sleep.", GreetingLine.text(Timeline.AS_IS, "sleep"))
        assertEquals("So... you finally called. Sit down, we need to talk about your resting heart rate.", GreetingLine.text(Timeline.AS_IS, " Resting Heart Rate "))
        assertEquals("So... you finally called. Sit down, we should talk about how we are doing.", GreetingLine.text(Timeline.AS_IS, null))
        assertEquals("So... you finally called. Sit down, I want to thank you for the change you made.", GreetingLine.text(Timeline.FIXED, "sleep"))
    }

    @Test fun a_job_has_the_exact_age_the_bucket_the_sentences_and_a_hash_of_the_text() {
        assertEquals(72.6, job.age, 0.0); assertEquals(72, job.bucket)
        assertEquals(LabSentences.split(job.text).take(4), job.sentences)                       // the live greeting is split the same way
        assertTrue(job.sentences.last() == "Sit down, we need to talk about your sleep." && job.sentences.size >= 2)
        assertEquals(job.hash, GreetingLine.hash(job.text)); assertEquals(8, job.hash.length)
        assertTrue(GreetingLine.hash(GreetingLine.text(Timeline.AS_IS, "steps")) != job.hash)
        assertEquals(33.0, GreetingLine.job(Timeline.AS_IS, 20.0, 33.0, null).age, 0.0)       // never below the real age, like the lab's setup
        assertTrue(GreetingLine.jobs(emptyMap(), "sleep", 33.0).isEmpty())
    }

    // ---- reuse rules ----

    @Test fun a_stored_greeting_is_played_only_for_the_same_looks_age_text_and_versions() {
        val c = cache(); base(c); greeting(c, job)
        val files = c.greeting("as_is", job.bucket, job.age, job.hash, job.sentences.size, v)
        assertNotNull(files); assertEquals(n, files!!.size)
        assertTrue(files.all { it.isFile })
        assertNull("another exact age", c.greeting("as_is", job.bucket, 72.8, job.hash, n, v))                       // same bucket, different age
        assertNull("another line", c.greeting("as_is", job.bucket, job.age, GreetingLine.hash("Another line."), n, v))
        assertNull("another clip version", c.greeting("as_is", job.bucket, job.age, job.hash, n, v + ("filler_clip" to "clip/2")))
        assertNull("more sentences than stored", c.greeting("as_is", job.bucket, job.age, job.hash, n + 1, v))
        assertNull("the other future", c.greeting("fixed", job.bucket, job.age, job.hash, n, v))
    }

    @Test fun missing_clips_are_listed_for_the_background_job() {
        val c = cache(); base(c)
        assertEquals(n, c.greetingMissing("as_is", job.bucket, job.age, job.hash, n, v).size)
        greeting(c, job)
        assertTrue(c.greetingMissing("as_is", job.bucket, job.age, job.hash, n, v).isEmpty())
        assertEquals(1, c.greetingMissing("as_is", job.bucket, job.age, job.hash, n + 1, v).size)       // a longer line: the new sentence is missing
    }

    @Test fun it_is_never_played_without_the_face_idle_clip_and_voice_it_was_rendered_from() {
        val c = cache(); base(c); greeting(c, job)
        assertNotNull(c.greeting("as_is", job.bucket, job.age, job.hash, n, v))
        assertNull("a new face version", c.greeting("as_is", job.bucket, job.age, job.hash, n, v + ("face" to "SAM/2")))
        assertNull("a new voice version", c.greeting("as_is", job.bucket, job.age, job.hash, n, v + ("voice_conds" to "cb/2")))
        c.file("as_is/72/face").delete()                       // the face it was rendered from is gone (a damaged cache)
        assertNull(c.greeting("as_is", job.bucket, job.age, job.hash, n, v))
    }

    @Test fun a_rebuilt_face_idle_or_voice_removes_the_greeting_but_a_new_take_does_not() {
        val c = cache(); base(c); greeting(c, job)
        c.store("as_is/72/take_filler_ah", bytes("take"), v.getValue("filler_take"))
        assertNotNull(c.greeting("as_is", 72, job.age, job.hash, n, v))                  // the greeting uses no raw take
        c.store("as_is/72/idle", bytes("idle2"), v.getValue("idle"))
        assertNull(c.greeting("as_is", 72, job.age, job.hash, n, v))                     // rendered from the old idle clip: never mixed
        greeting(c, job)
        c.store(LabCache.VOICE_CONDS, bytes("vc2"), v.getValue("voice_conds"))
        assertTrue(c.manifest().items.keys.none { "/greet_" in it })                     // another voice: none of the old greeting
    }

    @Test fun only_todays_greeting_of_a_future_stays() {
        val c = cache(); base(c); greeting(c, job)
        val tomorrow = GreetingLine.job(Timeline.AS_IS, 72.9, 33.0, "sleep")
        greeting(c, tomorrow)
        val removed = c.evictOldFillers(mapOf("as_is" to tomorrow.age))
        assertEquals(n, removed.size)
        assertNull(c.greeting("as_is", 72, job.age, job.hash, n, v))
        assertNotNull(c.greeting("as_is", 72, tomorrow.age, tomorrow.hash, n, v))
    }

    @Test fun the_clips_count_in_the_cap_are_in_fillers_and_delete_my_data_wipes_them() {
        val c = cache(); base(c); greeting(c, job)
        val files = c.greeting("as_is", 72, job.age, job.hash, n, v)!!
        assertTrue(files.all { it.parentFile.name == "fillers" })
        assertEquals(c.manifest().items.values.sumOf { it.bytes }, c.manifest().items.values.sumOf { File(c.dir, it.file).length() })
        c.evict(maxBytes = c.manifest().items.values.sumOf { it.bytes } - 1)              // over the cap: the oldest bucket goes, greeting with it
        assertTrue(c.manifest().items.keys.none { "/greet_" in it })
        base(c); greeting(c, job)
        LabCache.wipeAll(root)
        assertFalse(File(c.dir, "fillers").exists())
    }

    @Test fun greeting_keys_and_file_names_are_safe() {
        val k = LabCache.greetKey("as_is", 72, "0123abcd", 1, 72.6)
        assertEquals("as_is/72/greet_0123abcd_1@72.6", k)
        assertEquals("fillers/as_is_72.6_greet_0123abcd_1.mp4", LabCache.fileName(k))
        assertEquals("filler_clip", LabCache.kindOf(k))
        for (bad in listOf("as_is/72/greet_xyz_1@72.6", "as_is/72/greet_0123abcd_1@72", "as_is/72/greet_0123abcd_1@72.6/../x", "other/72/greet_0123abcd_1@72.6")) {
            assertTrue(bad, runCatching { LabCache.fileName(bad) }.isFailure)
        }
    }
}
