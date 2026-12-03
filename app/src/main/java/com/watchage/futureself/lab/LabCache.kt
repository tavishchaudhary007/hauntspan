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

    private fun isOk(m: CacheManifest, key: String, versions: Map<String, String>): Boolean {
        val it = m.items[key] ?: return false
        val f = file(key)
        return it.version == versions[kindOf(key)] && f.isFile && f.length() == it.bytes && sha256(f) == it.sha256
    }

    /**
     * PC-9.1: the rendered filler clips this call can send as they are, and those the lab renders. A voiced clip counts
     * only for the exact looks age of today's call; the silent nod only for its bucket. A clip is never used when the face,
     * idle clip (or voice_conds and raw take, for a voiced one) it was built from is itself being rebuilt (see [base]).
     */
    fun fillerPlan(buckets: Map<String, Int>, ages: Map<String, Double>, versions: Map<String, String>, base: CachePlan): CachePlan {
        val m = manifest()
        val present = ArrayList<String>(); val missing = ArrayList<String>()
        for ((tl, b) in buckets) {
            val baseOk = key(tl, b, "face") !in base.missing && key(tl, b, "idle") !in base.missing
            val nod = nodKey(tl, b)
            (if (baseOk && isOk(m, nod, versions)) present else missing) += nod
            for (n in TAKE_FILLERS) {
                val k = fillerKey(tl, b, n, ages.getValue(tl))
                val srcOk = baseOk && VOICE_CONDS !in base.missing && key(tl, b, "take_$n") !in base.missing
                (if (srcOk && isOk(m, k, versions)) present else missing) += k
            }
        }
        return CachePlan(present, missing)
    }

    /** PC-9.1: only today's voiced clips are kept per future; clips made for another exact age are deleted. */
    fun evictOldFillers(ages: Map<String, Double>): List<String> {
        val m = manifest()
        val stale = m.items.keys.filter { k ->
            val tl = k.substringBefore('/')
            "@" in k && ages[tl] != null && k.substringAfter('@') != age1(ages.getValue(tl))
        }
        if (stale.isEmpty()) return emptyList()
        stale.forEach { File(dir, m.items.getValue(it).file).delete() }
        save(m.copy(items = m.items - stale.toSet()))
        return stale
    }

    /**
     * SP-8: the clips of today's greeting that this call can play as they are. All [sentences] clips must be stored for this exact
     * looks age and text hash, with the versions the lab reports now, and the face, idle clip and voice they were rendered from must
     * be the ones stored (not being rebuilt). Null when any is missing: the call then uses Gemini's live greeting, as today.
     */
    fun greeting(timeline: String, bucket: Int, age: Double, textHash: String, sentences: Int, versions: Map<String, String>): List<File>? {
        val base = plan(mapOf(timeline to bucket), versions)
        if (VOICE_CONDS in base.missing || key(timeline, bucket, "face") in base.missing || key(timeline, bucket, "idle") in base.missing) return null
        val m = manifest()
        val keys = (0 until sentences).map { greetKey(timeline, bucket, textHash, it, age) }
        if (keys.isEmpty() || !keys.all { isOk(m, it, versions) }) return null
        return keys.map { file(it) }
    }

    /** SP-8: the keys of today's greeting that are not stored yet (what the background job still has to render). */
    fun greetingMissing(timeline: String, bucket: Int, age: Double, textHash: String, sentences: Int, versions: Map<String, String>): List<String> {
        val m = manifest()
        return (0 until sentences).map { greetKey(timeline, bucket, textHash, it, age) }.filter { !isOk(m, it, versions) }
    }

    /**
     * Task 11: the stored answer to chip [question] at this exact looks age, or null. The text item names the line (its hash) and its
     * sentence count; every clip of that line must be stored for this age with the current versions, and the face, idle clip and voice
     * must be the ones stored. Returns the text and the clip files in order. Null: the call uses the existing live paths.
     */
    fun chip(timeline: String, bucket: Int, age: Double, question: String, versions: Map<String, String>): ChipAnswer? {
        val base = plan(mapOf(timeline to bucket), versions)
        if (VOICE_CONDS in base.missing || key(timeline, bucket, "face") in base.missing || key(timeline, bucket, "idle") in base.missing) return null
        val m = manifest()
        val tk = chipTextKey(timeline, bucket, question, age)
        if (!isOk(m, tk, versions)) return null
        val meta = runCatching { gson.fromJson(file(tk).readText(), ChipText::class.java) }.getOrNull() ?: return null
        if (meta.n !in 1..4 || meta.hash.length != 8 || meta.text.isBlank()) return null
        val keys = (0 until meta.n).map { chipKey(timeline, bucket, meta.hash, it, age) }
        if (!keys.all { isOk(m, it, versions) }) return null
        return ChipAnswer(meta.text, keys.map { file(it) }, keys + tk)
    }

    /** True when the chip answer of [question] is stored (so the background job does not render it again). */
    fun chipStored(timeline: String, bucket: Int, age: Double, question: String, versions: Map<String, String>): Boolean =
        chip(timeline, bucket, age, question, versions) != null

    /** Stores the rendered clips of one chip answer: the clips first, the text item last (so a half-stored answer is never played). */
    fun storeChip(timeline: String, bucket: Int, age: Double, question: String, text: String, clips: List<ByteArray>, version: String) {
        val hash = LabCache.textHash(text)
        clips.forEachIndexed { i, b -> store(chipKey(timeline, bucket, hash, i, age), b, version) }
        store(chipTextKey(timeline, bucket, question, age), gson.toJson(ChipText(text, hash, clips.size)).toByteArray(), version)
    }

    data class ChipText(val text: String, val hash: String, val n: Int)
    data class ChipAnswer(val text: String, val files: List<File>, val keys: List<String>)

    /** Stores [bytes] as built by the lab with [version], atomically; later loads give the same bytes. */
    fun store(key: String, bytes: ByteArray, version: String): File {
        val f = file(key)
        dir.mkdirs()
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile ?: dir, f.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        val now = clock()
        val m0 = manifest()
        // Never mixed (PC-9.1): a clip was rendered from the face, idle clip, raw take and voice_conds of one build, so a new
        // build of any of them removes the clips made from the old one (voice_conds: every clip; the others: that bucket's).
        val dependent = if (kindOf(key) == "filler_clip") emptyList() else m0.items.keys.filter { k ->
            kindOf(k) == "filler_clip" && (key == VOICE_CONDS || k.substringBeforeLast('/') == key.substringBeforeLast('/')) &&
                // the silent nod is made from the bucket's idle clip alone, so a new voice or take leaves it as it is; the greeting uses
                // the voice, face and idle clip but no raw take, so a new take leaves it as it is
                !(k.endsWith("/filler_nod") && (key == VOICE_CONDS || kindOf(key) == "filler_take")) &&
                !("/greet_" in k && kindOf(key) == "filler_take") &&
                // a chip answer is voice + face + idle only (no raw take); a thinking clip is the bucket's face and idle only
                !(("/chip" in k) && kindOf(key) == "filler_take") &&
                !("/think_" in k && (key == VOICE_CONDS || kindOf(key) == "filler_take"))
        }
        dependent.forEach { File(dir, m0.items.getValue(it).file).delete() }
        val m = m0.copy(items = m0.items - dependent.toSet())
        save(m.copy(items = m.items + (key to CacheItem(key, fileName(key), version, bytes.size.toLong(), sha256(bytes), now, now))))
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
        private val KEY = Regex("^(as_is|fixed)/(\\d{2,3})/(face|idle|take_filler_[a-z]{1,16}|filler_(?:remember|sigh|ah)@\\d{2,3}\\.\\d|filler_nod|greet_[0-9a-f]{8}_\\d@\\d{2,3}\\.\\d|chip_[0-9a-f]{8}_\\d@\\d{2,3}\\.\\d|chiptext_[0-9a-f]{8}@\\d{2,3}\\.\\d|think_\\d)$")

        /** PC-4: the looks age rounded down to an even number (81 -> 80, 82 -> 82). */
        fun bucket(looksAge: Double): Int = (Math.floor(looksAge / 2.0) * 2.0).toInt()

        fun key(timeline: String, bucket: Int, part: String) = "$timeline/$bucket/$part"

        /** The exact looks age to one decimal: the value the aged voice uses and the lab names a clip with. */
        fun age1(age: Double): String = String.format(java.util.Locale.US, "%.1f", age)

        /** A voiced filler clip, keyed to the exact looks age (never the bucket). */
        fun fillerKey(timeline: String, bucket: Int, name: String, age: Double) = key(timeline, bucket, "$name@${age1(age)}")

        /** The silent nod uses only the bucket's idle clip: future plus bucket. */
        fun nodKey(timeline: String, bucket: Int) = key(timeline, bucket, "filler_nod")

        fun itemsFor(timeline: String, bucket: Int): List<String> =
            listOf(key(timeline, bucket, "face"), key(timeline, bucket, "idle")) + TAKE_FILLERS.map { key(timeline, bucket, "take_$it") }

        fun kindOf(key: String): String = when {
            key == VOICE_CONDS -> "voice_conds"
            key.endsWith("/face") -> "face"
            key.endsWith("/idle") -> "idle"
            "/filler_" in key || "/greet_" in key || "/chip" in key || "/think_" in key -> "filler_clip"
            else -> "filler_take"
        }

        /**
         * Spec lab-call-speed SP-8: sentence [i] of the day's greeting, keyed to the exact looks age and to the text (its hash), so a clip
         * is reused only for the same age, the same line and the same versions.
         */
        fun greetKey(timeline: String, bucket: Int, textHash: String, i: Int, age: Double) = key(timeline, bucket, "greet_${textHash}_$i@${age1(age)}")

        /** Task 11: sentence [i] of a chip answer, keyed to the exact looks age and to the answer text's hash. */
        fun chipKey(timeline: String, bucket: Int, textHash: String, i: Int, age: Double) = key(timeline, bucket, "chip_${textHash}_$i@${age1(age)}")

        /** Task 11: the item that says which text (hash) and how many sentences answer [question] at this age. */
        fun chipTextKey(timeline: String, bucket: Int, question: String, age: Double) = key(timeline, bucket, "chiptext_${textHash(question)}@${age1(age)}")

        /** Task 11: a silent thinking clip of the bucket (face and idle only, so it carries no age). */
        fun thinkKey(timeline: String, bucket: Int, n: Int) = key(timeline, bucket, "think_$n")

        /** A short stable id of a text. */
        fun textHash(text: String): String = sha256(text.trim().toByteArray()).take(8)

        /** The looks age the lab renders with: the app's value clamped like the setup upload, never below the real age. */
        fun exactAge(looksAge: Double, chronological: Double): Double = maxOf(looksAge.coerceIn(10.0, 110.0), chronological.coerceIn(10.0, 110.0))

        /** A safe flat file name for a key, or IllegalArgumentException (no paths from the lab ever reach the disk). */
        fun fileName(key: String): String {
            if (key == VOICE_CONDS) return "voice_conds.safetensors"
            val m = KEY.matchEntire(key) ?: throw IllegalArgumentException("bad cache key")
            val (tl, b, part) = m.destructured
            // PC-9.1: rendered filler clips live in fillers/. A voiced clip is named by the exact looks age, the nod by the bucket.
            if (part.startsWith("filler_")) {
                return if (part == "filler_nod") "fillers/${tl}_b${b}_filler_nod.mp4"
                else "fillers/${tl}_${part.substringAfter('@')}_${part.substringBefore('@')}.mp4"
            }
            if (part.startsWith("greet_") || part.startsWith("chip_")) return "fillers/${tl}_${part.substringAfter('@')}_${part.substringBefore('@')}.mp4"
            if (part.startsWith("chiptext_")) return "fillers/${tl}_${part.substringAfter('@')}_${part.substringBefore('@')}.json"
            if (part.startsWith("think_")) return "fillers/${tl}_b${b}_$part.mp4"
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
