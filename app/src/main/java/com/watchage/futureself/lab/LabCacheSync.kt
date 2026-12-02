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
        LabLog.i("cache", "${if (plan.needsBuild) "miss" else "hit"}: ${plan.present.size} items reused, ${plan.missing.size} to build, buckets $buckets")
        val t0 = SystemClock.elapsedRealtime()
        val voice = if (LabCache.VOICE_CONDS in plan.present) c.load(LabCache.VOICE_CONDS) else null
        val opened = retrying(sleep = { delay(it) }) { lab.openSession(up.consentClip, voice, up.chronological, up.ages, up.declining) }
        LabLog.i("cache", "session open in ${SystemClock.elapsedRealtime() - t0} ms, voice_conds ${if (voice != null) "${voice.size / 1024} KB" else "to build"}")
        for ((tl, b) in buckets) {
            val keys = LabCache.itemsFor(tl, b).filter { it in plan.present }
            if (keys.isEmpty()) continue
            val face = LabCache.key(tl, b, "face").takeIf { it in keys }?.let { c.load(it) }
            val idle = LabCache.key(tl, b, "idle").takeIf { it in keys }?.let { c.load(it) }
            val takes = LabCache.TAKE_FILLERS.mapNotNull { n -> LabCache.key(tl, b, "take_$n").takeIf { it in keys }?.let { k -> c.load(k)?.let { n to it } } }.toMap()
            val size = (face?.size ?: 0) + (idle?.size ?: 0) + takes.values.sumOf { it.size }
            val t1 = SystemClock.elapsedRealtime()
            // PC-6: a failed bucket is retried on its own.
            retrying(sleep = { delay(it) }) { lab.uploadBucket(opened.sessionId, tl, b, face, idle, takes) }
            LabLog.i("cache", "bucket $tl/$b uploaded: ${keys.size} items, ${size / 1024} KB in ${SystemClock.elapsedRealtime() - t1} ms")
        }
        val needVoice = LabCache.VOICE_CONDS in plan.missing
        val needFace = plan.missing.any { it.endsWith("/face") }
        // The recording leaves the phone only when voice_conds or a face has to be built.
        lab.build(opened.sessionId, if (needFace) up.photo else null, if (needVoice) up.scriptVideo else null)
        c.touch(plan.present)
        pending = Triple(c, versions, plan.missing.toSet())
        remember(up)
        return opened.sessionId
    }

    /** The build is done: store each item the phone lacked exactly as the lab built it, then keep the cache in bounds. */
    fun storeBuilt(items: Map<String, String>) {
        val (c, versions, missing) = pending ?: return
        var stored = 0; var bytes = 0L
        for ((key, url) in items) {
            if (key !in missing) continue
            val version = versions[LabCache.kindOf(key)] ?: continue
            runCatching { LabCache.fileName(key) }.getOrNull() ?: continue          // only known, safe names
            val b = runCatching { lab.download(url) }.getOrNull() ?: continue
            c.store(key, b, version); stored++; bytes += b.size
        }
        c.touch(missing)
        val evicted = c.evict()
        LabLog.i("cache", "stored $stored built items, ${bytes / 1024} KB" + if (evicted.isNotEmpty()) ", removed $evicted" else "")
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
        fun wipe(context: Context) = LabCache.wipeAll(File(context.noBackupFilesDir, "future_lab_cache"))
    }
}
