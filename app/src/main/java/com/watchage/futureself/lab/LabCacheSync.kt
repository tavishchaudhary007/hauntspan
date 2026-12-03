package com.watchage.futureself.lab

import android.content.Context
import android.os.SystemClock
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.watchage.dataStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.IOException

/**
 * The phone side of spec lab-call-phone-cache, shared by the call and the background job: open a lab session from the
 * cache (voice_conds and the consent clip, then one bucket set per request, each retried alone), ask the lab to build
 * only what is missing, and store what it built, byte for byte. Never logs a token or a file's contents.
 */
class LabCacheSync(private val context: Context, private val lab: LabClient) {
    val root: File get() = File(context.noBackupFilesDir, "future_lab_cache")
    private val saved get() = SavedRecording(LabStore.work(context))

    /** What the last open asked the lab to build, so the result can be stored when the build is done. */
    private var pending: Triple<LabCache, Map<String, String>, Set<String>>? = null
    /** PC-9.2: how many filler clips the last open reused from the phone and how many the lab had to render. */
    var fillerClipsReused = 0; private set
    var fillerClipsRendered = 0; private set
    private var pendingAges: Map<String, Double> = emptyMap()
    private var buildStarted = 0L

    /** The saved recording's identity: its consent record plus the exact video and photo bytes. */
    fun recordingHash(): String? {
        val r = saved.load() ?: return null
        return LabCache.sha256((r.consentSha256 + SavedRecording.sha256(saved.video) + SavedRecording.sha256(saved.photo)).toByteArray())
    }

    /**
     * Opens a session for [up] from the cache and starts the build of what is missing (always called: it also renders
     * this call's fillers with the exact age). Returns the session id. UnderAgeException when the lab refuses the face.
     */
    suspend fun open(up: LabUpload): String {
        val versions = lab.versions() ?: throw IOException("the lab gave no versions")
        val hash = recordingHash() ?: throw IOException("no saved recording")
        LabCache.dropOtherRecordings(root, hash)
        val c = LabCache(root, hash)
        val ages = up.ages.mapValues { (_, a) -> maxOf(a, up.chronological) }
        val buckets = ages.mapValues { (_, a) -> LabCache.bucket(a) }
        val plan = c.plan(buckets, versions)
        // PC-9.1: filler clips rendered ahead, reusable only for this exact looks age and these versions.
        val fplan = c.fillerPlan(buckets, ages, versions, plan)
        fillerClipsReused = fplan.present.size; fillerClipsRendered = fplan.missing.size
        LabLog.i("cache", "${if (plan.needsBuild) "miss" else "hit"}: ${plan.present.size} items reused, ${plan.missing.size} to build, buckets $buckets; filler clips ${fplan.present.size} reused, ${fplan.missing.size} to render")
        val t0 = SystemClock.elapsedRealtime()
        val voice = if (LabCache.VOICE_CONDS in plan.present) c.load(LabCache.VOICE_CONDS) else null
        val opened = retrying(sleep = { delay(it) }) { lab.openSession(up.consentClip, voice, up.chronological, up.ages, up.declining) }
        LabLog.i("cache", "session open in ${SystemClock.elapsedRealtime() - t0} ms, voice_conds ${if (voice != null) "${voice.size / 1024} KB" else "to build"}")
        for ((tl, b) in buckets) {
            val keys = LabCache.itemsFor(tl, b).filter { it in plan.present }
            val clipKeys = fplan.present.filter { it.startsWith("$tl/$b/") }
            if (keys.isEmpty() && clipKeys.isEmpty()) continue
            val face = LabCache.key(tl, b, "face").takeIf { it in keys }?.let { c.load(it) }
            val idle = LabCache.key(tl, b, "idle").takeIf { it in keys }?.let { c.load(it) }
            val takes = LabCache.TAKE_FILLERS.mapNotNull { n -> LabCache.key(tl, b, "take_$n").takeIf { it in keys }?.let { k -> c.load(k)?.let { n to it } } }.toMap()
            val clips = clipKeys.mapNotNull { k -> c.load(k)?.let { k.substringAfterLast('/').substringBefore('@') to it } }.toMap()
            val size = (face?.size ?: 0) + (idle?.size ?: 0) + takes.values.sumOf { it.size } + clips.values.sumOf { it.size }
            val t1 = SystemClock.elapsedRealtime()
            // PC-6: a failed bucket is retried on its own.
            retrying(sleep = { delay(it) }) { lab.uploadBucket(opened.sessionId, tl, b, face, idle, takes, clips, ages.getValue(tl)) }
            LabLog.i("cache", "bucket $tl/$b uploaded: ${keys.size} items and ${clips.size} filler clips, ${size / 1024} KB in ${SystemClock.elapsedRealtime() - t1} ms")
        }
        val needVoice = LabCache.VOICE_CONDS in plan.missing
        val needFace = plan.missing.any { it.endsWith("/face") }
        // The recording leaves the phone only when voice_conds or a face has to be built.
        lab.build(opened.sessionId, if (needFace) up.photo else null, if (needVoice) up.scriptVideo else null)
        c.touch(plan.present + fplan.present)
        pending = Triple(c, versions, (plan.missing + fplan.missing).toSet())
        pendingAges = ages
        buildStarted = SystemClock.elapsedRealtime()
        remember(up)
        return opened.sessionId
    }

    /** The build is done: store each item the phone lacked exactly as the lab built it, then keep the cache in bounds. */
    fun storeBuilt(items: Map<String, String>) {
        val (c, versions, missing) = pending ?: return
        val buildMs = SystemClock.elapsedRealtime() - buildStarted
        var stored = 0; var bytes = 0L
        val perBucket = HashMap<String, LongArray>()          // bucket -> [bytes, download ms, items]
        // Never mixed (PC-9.1): the faces, idle clips and takes of this build go first (storing one removes the clips made
        // from an older build of it), then the clips rendered from them.
        val ordered = items.entries.sortedBy { LabCache.kindOf(it.key) == "filler_clip" }
        for ((key, url) in ordered) {
            if (key !in missing) continue
            val version = versions[LabCache.kindOf(key)] ?: continue
            runCatching { LabCache.fileName(key) }.getOrNull() ?: continue          // only known, safe names
            val t = SystemClock.elapsedRealtime()
            val b = runCatching { lab.download(url) }.getOrNull() ?: continue
            c.store(key, b, version); stored++; bytes += b.size
            val s = perBucket.getOrPut(key.substringBeforeLast('/')) { LongArray(3) }
            s[0] += b.size; s[1] += SystemClock.elapsedRealtime() - t; s[2]++
        }
        c.touch(missing)
        val removed = c.evictOldFillers(pendingAges)         // PC-9.1: only today's voiced clips stay
        val evicted = c.evict()
        for ((b, s) in perBucket) LabLog.i("cache", "bucket $b downloaded: ${s[2]} items, ${s[0] / 1024} KB in ${s[1]} ms")
        LabLog.i("cache", "stored $stored built items, ${bytes / 1024} KB, lab build ${buildMs} ms" +
            (if (removed.isNotEmpty()) ", removed ${removed.size} filler clips of another age" else "") +
            (if (evicted.isNotEmpty()) ", removed $evicted" else ""))
        pending = null
    }

    /** The last call's exact ages, for the background build (PC-8). */
    private suspend fun remember(up: LabUpload) {
        context.dataStore.edit { p ->
            p[LAST_AGES] = com.google.gson.Gson().toJson(mapOf("chronological" to up.chronological, "declining" to up.declining) + up.ages)
        }
    }

    suspend fun lastAges(): Map<String, Any>? = runCatching {
        @Suppress("UNCHECKED_CAST")
        com.google.gson.Gson().fromJson(context.dataStore.data.first()[LAST_AGES] ?: return null, Map::class.java) as Map<String, Any>
    }.getOrNull()

    companion object {
        private val LAST_AGES = stringPreferencesKey("future_lab_last_ages")

        /** Delete my face and voice, and Record again (PC-9). */
        fun wipe(context: Context) { LabCache.wipeAll(File(context.noBackupFilesDir, "future_lab_cache")); LabDevice.wipe(context) }
    }
}
