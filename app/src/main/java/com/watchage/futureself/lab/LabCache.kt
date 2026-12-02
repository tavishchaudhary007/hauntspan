package com.watchage.futureself.lab

import com.google.gson.Gson
import java.io.File
import java.security.MessageDigest

/** One stored item (spec lab-call-phone-cache PC-2): what built it, its exact bytes, and when it was last used. */
data class CacheItem(val key: String, val file: String, val version: String, val bytes: Long, val sha256: String,
                     val createdMs: Long, val lastUsedMs: Long)

data class CacheManifest(val recording: String, val items: Map<String, CacheItem> = emptyMap())

/** What a call can upload as it is, and what the lab has to build. */
data class CachePlan(val present: List<String>, val missing: List<String>) {
    val needsBuild get() = missing.isNotEmpty()
}

/**
 * The lab call's phone cache (spec lab-call-phone-cache). One folder per saved recording (its SHA-256), in app-private
 * storage kept out of backup. Only exact copies of what the lab built are kept: every item carries the versions that
 * built it and its SHA-256, and a changed version or a damaged file rebuilds it, together with what was built from it
 * (an idle clip is always from its own face, a filler take from its own voice_conds), so builds are never mixed.
 * Pure JVM code, unit tested.
 */
class LabCache(private val root: File, val recording: String, private val clock: () -> Long = System::currentTimeMillis) {
    val dir = File(root, recording)
    private val manifestFile = File(dir, "manifest.json")
    private val gson = Gson()

    fun manifest(): CacheManifest = runCatching { gson.fromJson(manifestFile.readText(), CacheManifest::class.java) }
        .getOrNull()?.takeIf { it.recording == recording } ?: CacheManifest(recording)

    private fun save(m: CacheManifest) {
        dir.mkdirs()
        val tmp = File(dir, "manifest.json.tmp")
        tmp.writeText(gson.toJson(m))
        if (!tmp.renameTo(manifestFile)) { manifestFile.delete(); tmp.renameTo(manifestFile) }
    }

    fun file(key: String): File = File(dir, fileName(key))

    /** PC-2 and PC-9: what this call's buckets can reuse, and what the lab builds. A nearer bucket never counts. */
    fun plan(buckets: Map<String, Int>, versions: Map<String, String>): CachePlan {
        val m = manifest()
        fun ok(key: String): Boolean {
            val it = m.items[key] ?: return false
            val f = file(key)
            return it.version == versions[kindOf(key)] && f.isFile && f.length() == it.bytes && sha256(f) == it.sha256
        }
        val voiceOk = ok(VOICE_CONDS)
        val missing = ArrayList<String>()
        if (!voiceOk) missing += VOICE_CONDS
        for ((tl, b) in buckets) {
            val face = key(tl, b, "face")
            val faceOk = ok(face)
            if (!faceOk) missing += face
            // Never mixed: an idle clip is reused only with the face it was built from.
            val idle = key(tl, b, "idle")
            if (!faceOk || !ok(idle)) missing += idle
            for (n in TAKE_FILLERS) {
                val take = key(tl, b, "take_$n")
                if (!voiceOk || !ok(take)) missing += take
            }
        }
        val all = listOf(VOICE_CONDS) + buckets.flatMap { (tl, b) -> itemsFor(tl, b) }
        return CachePlan(all.filter { it !in missing }, missing)
    }

    /** Stores [bytes] as built by the lab with [version], atomically; later loads give the same bytes. */
    fun store(key: String, bytes: ByteArray, version: String): File {
        val f = file(key)
        dir.mkdirs()
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        val now = clock()
        val m = manifest()
        save(m.copy(items = m.items + (key to CacheItem(key, f.name, version, bytes.size.toLong(), sha256(bytes), now, now))))
        return f
    }

    fun load(key: String): ByteArray? = manifest().items[key]?.let { file(key).takeIf { f -> f.isFile }?.readBytes() }

    /** Marks items as used by this call (for the LRU). */
    fun touch(keys: Collection<String>) {
        val now = clock()
        val m = manifest()
        save(m.copy(items = m.items.mapValues { (k, v) -> if (k in keys) v.copy(lastUsedMs = now) else v }))
    }

    /**
     * PC-2: at most [perFuture] buckets per future, least recently used removed first, then whole buckets until the
     * folder is under [maxBytes]. voice_conds stays. Returns the buckets removed ("as_is/72").
     */
    fun evict(perFuture: Int = MAX_BUCKETS_PER_FUTURE, maxBytes: Long = MAX_BYTES): List<String> {
        var m = manifest()
        val removed = ArrayList<String>()
        fun buckets(): List<Pair<String, Long>> = m.items.values.filter { it.key != VOICE_CONDS }
            .groupBy { it.key.substringBeforeLast('/') }
            .map { (b, items) -> b to items.maxOf { it.lastUsedMs } }
            .sortedBy { it.second }
        fun drop(b: String) {
            m.items.values.filter { it.key.startsWith("$b/") }.forEach { File(dir, it.file).delete() }
            m = m.copy(items = m.items.filterKeys { !it.startsWith("$b/") })
            removed += b
        }
        for (tl in TIMELINES) {
            val mine = buckets().filter { it.first.startsWith("$tl/") }
            if (mine.size > perFuture) mine.take(mine.size - perFuture).forEach { drop(it.first) }
        }
        while (m.items.values.sumOf { it.bytes } > maxBytes) {
            val oldest = buckets().firstOrNull() ?: break
            drop(oldest.first)
        }
        save(m)
        return removed
    }

    companion object {
        const val VOICE_CONDS = "voice_conds"
        const val MAX_BUCKETS_PER_FUTURE = 6
        const val MAX_BYTES = 400L * 1024 * 1024
        val TIMELINES = listOf("as_is", "fixed")
        /** The fillers that have a voice (the silent nod needs no take). */
        val TAKE_FILLERS = listOf("filler_remember", "filler_sigh", "filler_ah")
        private val KEY = Regex("^(as_is|fixed)/(\\d{2,3})/(face|idle|take_filler_[a-z]{1,16})$")

        /** PC-4: the looks age rounded down to an even number (81 -> 80, 82 -> 82). */
        fun bucket(looksAge: Double): Int = (Math.floor(looksAge / 2.0) * 2.0).toInt()

        fun key(timeline: String, bucket: Int, part: String) = "$timeline/$bucket/$part"

        fun itemsFor(timeline: String, bucket: Int): List<String> =
            listOf(key(timeline, bucket, "face"), key(timeline, bucket, "idle")) + TAKE_FILLERS.map { key(timeline, bucket, "take_$it") }

        fun kindOf(key: String): String = when {
            key == VOICE_CONDS -> "voice_conds"
            key.endsWith("/face") -> "face"
            key.endsWith("/idle") -> "idle"
            else -> "filler_take"
        }

        /** A safe flat file name for a key, or IllegalArgumentException (no paths from the lab ever reach the disk). */
        fun fileName(key: String): String {
            if (key == VOICE_CONDS) return "voice_conds.safetensors"
            val m = KEY.matchEntire(key) ?: throw IllegalArgumentException("bad cache key")
            val (tl, b, part) = m.destructured
            val ext = when (part) { "face" -> "png"; "idle" -> "mp4"; else -> "wav" }
            return "${tl}_${b}_$part.$ext"
        }

        /** Record again (PC-9): every other recording's folder goes. */
        fun dropOtherRecordings(root: File, keep: String) {
            root.listFiles()?.filter { it.isDirectory && it.name != keep }?.forEach { it.deleteRecursively() }
        }

        /** Delete my face and voice (PC-9): the whole cache. */
        fun wipeAll(root: File) { root.deleteRecursively() }

        fun sha256(f: File): String = runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
            hex(md.digest())
        }.getOrDefault("")
        fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

        private fun hex(d: ByteArray) = d.joinToString("") { "%02x".format(it) }
    }
}
