package com.watchage.futureself.lab

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Spec lab-call-phone-cache PC-10 (app side). */
class LabCacheTest {
    private lateinit var root: File
    private var now = 1_000L
    private val v = mapOf("voice_conds" to "cb/cache-1", "face" to "SAM/cache-1", "idle" to "LP/cache-1", "filler_take" to "cb/raw/cache-1", "filler_clip" to "clip/cache-1")
    private fun cache(rec: String = "rec1") = LabCache(root, rec) { now }

    @Before fun setUp() { root = Files.createTempDirectory("labcache").toFile() }
    @After fun tearDown() { root.deleteRecursively() }

    private fun bytes(key: String) = ("built:$key").toByteArray() + ByteArray(64) { it.toByte() }

    private fun fill(c: LabCache, tl: String, b: Int, versions: Map<String, String> = v) {
        LabCache.itemsFor(tl, b).forEach { c.store(it, bytes(it), versions.getValue(LabCache.kindOf(it))) }
    }

    @Test fun bucket_rounds_down_to_even() {
        assertEquals(80, LabCache.bucket(81.0)); assertEquals(82, LabCache.bucket(82.0)); assertEquals(80, LabCache.bucket(81.99))
        assertEquals(70, LabCache.bucket(70.4)); assertEquals(72, LabCache.bucket(73.0))
    }

    @Test fun cache_hit_skips_build() {
        val c = cache()
        c.store(LabCache.VOICE_CONDS, bytes("vc"), v.getValue("voice_conds"))
        fill(c, "as_is", 72); fill(c, "fixed", 70)
        val p = c.plan(mapOf("as_is" to 72, "fixed" to 70), v)
        assertFalse(p.needsBuild)
        assertEquals(1 + 2 * 5, p.present.size)
    }

    @Test fun missing_bucket_triggers_build_and_no_nearer_bucket_is_used() {
        val c = cache()
        c.store(LabCache.VOICE_CONDS, bytes("vc"), v.getValue("voice_conds"))
        fill(c, "as_is", 78); fill(c, "fixed", 70)
        val p = c.plan(mapOf("as_is" to 80, "fixed" to 70), v)
        assertTrue(p.needsBuild)
        assertEquals(LabCache.itemsFor("as_is", 80).toSet(), p.missing.toSet())       // 78 is close, but never used
        assertTrue(p.present.none { it.startsWith("as_is/78") })
    }

    @Test fun model_version_change_rebuilds_the_item_and_what_was_built_from_it() {
        val c = cache()
        c.store(LabCache.VOICE_CONDS, bytes("vc"), v.getValue("voice_conds"))
        fill(c, "as_is", 72)
        // A new face model: the face, and the idle clip made from it, are rebuilt; the voice takes stay.
        val p = c.plan(mapOf("as_is" to 72), v + ("face" to "SAM-2/cache-1"))
        assertEquals(setOf("as_is/72/face", "as_is/72/idle"), p.missing.toSet())
        // A new voice model: voice_conds and every take from it.
        val q = c.plan(mapOf("as_is" to 72), v + ("voice_conds" to "cb-2/cache-1"))
        assertEquals(setOf("voice_conds") + LabCache.TAKE_FILLERS.map { "as_is/72/take_$it" }, q.missing.toSet())
    }

    @Test fun damaged_or_missing_file_rebuilds() {
        val c = cache()
        c.store(LabCache.VOICE_CONDS, bytes("vc"), v.getValue("voice_conds"))
        fill(c, "fixed", 70)
        c.file("fixed/70/idle").appendBytes(byteArrayOf(1))
        assertTrue("fixed/70/idle" in c.plan(mapOf("fixed" to 70), v).missing)
        c.file("fixed/70/take_filler_ah").delete()
        assertTrue("fixed/70/take_filler_ah" in c.plan(mapOf("fixed" to 70), v).missing)
    }

    @Test fun store_then_load_is_byte_identical() {
        val c = cache()
        for (k in listOf(LabCache.VOICE_CONDS) + LabCache.itemsFor("as_is", 72)) {
            val b = bytes(k)
            c.store(k, b, v.getValue(LabCache.kindOf(k)))
            assertArrayEquals(b, c.load(k))
            assertArrayEquals(b, cache().load(k))                      // a new instance reads the same manifest
            assertEquals(LabCache.sha256(b), c.manifest().items.getValue(k).sha256)
        }
    }

    @Test fun lru_keeps_six_buckets_per_future() {
        val c = cache()
        c.store(LabCache.VOICE_CONDS, bytes("vc"), v.getValue("voice_conds"))
        for (b in 60..76 step 2) { now += 1000; fill(c, "as_is", b) }   // 9 buckets, 60 the oldest
        now += 1000; c.touch(LabCache.itemsFor("as_is", 60))            // 60 used again: newest now
        val removed = c.evict()
        assertEquals(listOf("as_is/62", "as_is/64", "as_is/66"), removed)
        val left = c.manifest().items.keys.filter { it.startsWith("as_is/") }.map { it.split('/')[1].toInt() }.toSet()
        assertEquals(setOf(60, 68, 70, 72, 74, 76), left)
        assertTrue(c.file(LabCache.VOICE_CONDS).isFile)
        assertFalse(c.file("as_is/62/face").exists())
    }

    @Test fun total_size_cap_drops_oldest_buckets() {
        val c = cache()
        fill(c, "as_is", 70); now += 10; fill(c, "fixed", 70)
        val one = LabCache.itemsFor("as_is", 70).sumOf { bytes(it).size.toLong() }
        assertEquals(listOf("as_is/70"), c.evict(maxBytes = one + 10))
    }

    @Test fun delete_my_data_wipes_the_cache_and_record_again_drops_the_old_recording() {
        val a = cache("rec1"); fill(a, "as_is", 72)
        val b = cache("rec2"); fill(b, "as_is", 72)
        LabCache.dropOtherRecordings(root, "rec2")
        assertFalse(a.dir.exists()); assertTrue(b.dir.exists())
        LabCache.wipeAll(root)
        assertFalse(root.exists())
    }

    // ---- PC-9.1: rendered filler clips ----

    private val buckets = mapOf("as_is" to 72, "fixed" to 70)
    private val ages = mapOf("as_is" to 73.0, "fixed" to 71.2)

    private fun fillWithClips(c: LabCache, a: Map<String, Double> = ages, clipVersion: String = v.getValue("filler_clip")) {
        c.store(LabCache.VOICE_CONDS, bytes("vc"), v.getValue("voice_conds"))
        fill(c, "as_is", 72); fill(c, "fixed", 70)
        for ((tl, b) in buckets) {
            c.store(LabCache.nodKey(tl, b), bytes("nod$tl"), clipVersion)
            for (n in LabCache.TAKE_FILLERS) c.store(LabCache.fillerKey(tl, b, n, a.getValue(tl)), bytes("$tl$n"), clipVersion)
        }
    }

    private fun fplan(c: LabCache, a: Map<String, Double> = ages, versions: Map<String, String> = v): CachePlan =
        c.fillerPlan(buckets, a, versions, c.plan(buckets, versions))

    @Test fun clips_are_reused_only_when_the_exact_age_and_versions_match() {
        val c = cache(); fillWithClips(c)
        val p = fplan(c)
        assertTrue(p.missing.isEmpty()); assertEquals(2 * 4, p.present.size)
        // A different exact age (same bucket, 73.0 -> 73.4): the voiced clips are rendered again, the nod is kept.
        val moved = fplan(c, mapOf("as_is" to 73.4, "fixed" to 71.2))
        assertEquals(LabCache.TAKE_FILLERS.map { LabCache.fillerKey("as_is", 72, it, 73.4) }.toSet(), moved.missing.toSet())
        assertTrue(LabCache.nodKey("as_is", 72) in moved.present)
        // Another model version for the clips: rendered whole.
        val ver = fplan(c, versions = v + ("filler_clip" to "clip/cache-2"))
        assertEquals(2 * 4, ver.missing.size)
    }

    @Test fun a_looks_age_change_triggers_a_re_render_and_the_old_days_clips_are_deleted() {
        val c = cache(); fillWithClips(c)
        val old = LabCache.fillerKey("as_is", 72, "filler_ah", 73.0)
        assertTrue(c.file(old).isFile)
        val newAges = mapOf("as_is" to 74.1, "fixed" to 71.2)
        c.store(LabCache.fillerKey("as_is", 72, "filler_ah", 74.1), bytes("new"), v.getValue("filler_clip"))
        assertEquals(LabCache.TAKE_FILLERS.size, c.evictOldFillers(newAges).filter { it.startsWith("as_is/") }.size)
        assertFalse(c.file(old).exists())
        assertTrue(c.file(LabCache.fillerKey("as_is", 72, "filler_ah", 74.1)).isFile)    // today's set stays
        assertTrue(c.file(LabCache.fillerKey("fixed", 70, "filler_ah", 71.2)).isFile)    // the other future is untouched
        assertTrue(c.file(LabCache.nodKey("as_is", 72)).isFile)                           // the nod has no age
    }

    @Test fun the_nod_is_keyed_to_the_bucket_and_voiced_clips_to_the_exact_age() {
        assertEquals("as_is/72/filler_nod", LabCache.nodKey("as_is", 72))
        assertEquals("as_is/72/filler_ah@73.0", LabCache.fillerKey("as_is", 72, "filler_ah", 73.0))
        assertEquals("fillers/as_is_b72_filler_nod.mp4", LabCache.fileName("as_is/72/filler_nod"))
        assertEquals("fillers/as_is_73.0_filler_ah.mp4", LabCache.fileName("as_is/72/filler_ah@73.0"))
        assertEquals("filler_clip", LabCache.kindOf("as_is/72/filler_ah@73.0"))
        assertEquals("filler_take", LabCache.kindOf("as_is/72/take_filler_ah"))
    }

    @Test fun a_rebuilt_face_removes_the_clips_made_from_the_old_one() {
        val c = cache(); fillWithClips(c)
        c.store("as_is/72/face", bytes("new face"), v.getValue("face"))
        val p = c.manifest().items.keys
        assertTrue(p.none { it.startsWith("as_is/72/filler_") })          // never mixed
        assertTrue(p.any { it.startsWith("fixed/70/filler_") })
        c.store(LabCache.VOICE_CONDS, bytes("new vc"), v.getValue("voice_conds"))
        assertTrue(c.manifest().items.keys.none { "/filler_" in it && "@" in it })       // voiced clips: all gone
        assertTrue(c.manifest().items.keys.any { it.endsWith("/filler_nod") })          // the nod uses no voice: kept
    }

    @Test fun clips_count_in_the_cap_and_go_with_their_bucket_and_with_delete_my_data() {
        val c = cache(); fillWithClips(c)
        val size = c.manifest().items.values.sumOf { it.bytes }
        assertEquals(size, c.manifest().items.values.sumOf { File(c.dir, it.file).length() })
        c.evict(maxBytes = size - 1)                                          // over the cap: the oldest bucket goes whole
        assertTrue(c.manifest().items.keys.none { it.startsWith("as_is/72/") } || c.manifest().items.keys.none { it.startsWith("fixed/70/") })
        LabCache.wipeAll(root)
        assertFalse(File(c.dir, "fillers").exists())
    }

    @Test fun file_names_are_safe() {
        assertEquals("as_is_72_face.png", LabCache.fileName("as_is/72/face"))
        assertEquals("fixed_80_take_filler_ah.wav", LabCache.fileName("fixed/80/take_filler_ah"))
        for (bad in listOf("../x", "as_is/72/../../x", "as_is/7/face", "other/72/face", "as_is/72/face.png", "as_is/72/take_../x")) {
            assertTrue(bad, runCatching { LabCache.fileName(bad) }.isFailure)
        }
    }
}
