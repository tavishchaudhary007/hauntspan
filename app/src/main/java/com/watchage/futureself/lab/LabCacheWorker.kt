package com.watchage.futureself.lab

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import android.os.SystemClock
import androidx.hilt.work.HiltWorker
import com.watchage.data.HealthRepository
import com.watchage.dataStore
import com.watchage.futureself.FutureAges
import com.watchage.futureself.Timeline
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import okhttp3.OkHttpClient

/**
 * Spec lab-call-phone-cache PC-8: after the daily data sync, if the lab is awake and this phone's buckets are missing,
 * build them in the background (unmetered network, charging not required) and store them, then close the session.
 * The ages are today's, from [FutureAges.today], the same function the Future Self screen uses (PC-9.1 gate).
 */
@HiltWorker
class LabCacheWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: HealthRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // Spec future-self-background-preparation BP-4: it waits while a preparation is uploading, building or downloading.
        if (com.watchage.futureself.lab.prepare.PrepareStore.read(applicationContext).phase.running) {
            LabLog.i("cache", "background build skipped: a preparation is running"); return Result.success()
        }
        // Spec modal-lab: the greeting and chips are rendered on the lab the user last called (Modal or Colab), so the next call on
        // that lab finds its opening line ready. The cache keys hold the model versions, so either lab's clips are reused only as built.
        val lab = if (LabDevice.lastLabModal(applicationContext))
            LabClient(OkHttpClient(), prefix = LabEndpoint.MODAL, deviceId = LabDevice.id(applicationContext)) else LabClient(OkHttpClient())
        // Task 4 (4 Dec): every skip says why (the job used to return silently, so a missing greeting left no trace).
        if (!lab.configured) { LabLog.i("cache", "background build skipped: no lab configured"); return Result.success() }
        val saved = SavedRecording(LabStore.work(applicationContext))
        if (!saved.valid()) { LabLog.i("cache", "background build skipped: no valid saved recording"); return Result.success() }
        val sync = LabCacheSync(applicationContext, lab)
        // Task 4: session mode. The greetings and chip answers are rendered in the session the call or the preparation already has,
        // so nothing is uploaded, built or opened again, and the session is left open for the call.
        inputData.getString(KEY_SESSION)?.let { sid -> return inSession(lab, sync, sid) }
        // PC-9.1 gate: today's looks ages come from the very same function the Future Self screen uses, from the same
        // inputs. Without them the job does nothing: no lab build on a guessed age.
        val savedAge = runCatching { applicationContext.dataStore.data.first()[com.watchage.CHRONOLOGICAL_AGE_KEY] }.getOrNull()
        val today = runCatching { FutureAges.today(repository.observeAll().first(), LocalDate.now(), savedAge = savedAge) }.getOrNull()
        if (today == null) { LabLog.i("cache", "background build skipped: today's looks ages are not available"); return Result.success() }
        val chron = today.chronological.coerceIn(10.0, 110.0)
        val ages = LabConstants.TIMELINES.associateWith { id -> today.looks.getValue(Timeline.entries.first { it.id == id }).looksAge.coerceIn(10.0, 110.0) }
        val declining = today.looks.values.firstOrNull { it.declining }?.timeline?.id ?: Timeline.AS_IS.id
        val versions = lab.versions() ?: run { LabLog.i("cache", "background build skipped: the lab is asleep"); return Result.success() }
        val hash = sync.recordingHash() ?: run { LabLog.i("cache", "background build skipped: no recording hash"); return Result.success() }
        val buckets = ages.mapValues { (_, a) -> LabCache.bucket(maxOf(a, chron)) }
        val cache = LabCache(sync.root, hash)
        val plan = cache.plan(buckets, versions)
        // PC-9.1: today's fillers too (same ages the call would use: never below the real age).
        val fillers = cache.fillerPlan(buckets, ages.mapValues { (_, a) -> maxOf(a, chron) }, versions, plan)
        // SP-8: today's greeting for each future (a fixed line, rendered at the exact looks age) when it is not stored yet.
        val habit = runCatching { today.registry.steps().firstOrNull()?.habit?.label }.getOrNull()
        val greetings = if (versions["filler_clip"] == null) emptyList() else GreetingLine.jobs(today.looks, habit, today.chronological)
            .filter { cache.greetingMissing(it.timeline.id, it.bucket, it.age, it.hash, it.sentences.size, versions).isNotEmpty() }
        if (!plan.needsBuild && !fillers.needsBuild && greetings.isEmpty() && !chipsMissing(cache, versions, ages.mapValues { (_, a) -> maxOf(a, chron) })) {
            LabLog.i("cache", "background build: nothing missing"); return Result.success()
        }
        LabLog.i("cache", "background build for buckets $buckets, ${plan.missing.size} items, ${fillers.missing.size} filler clips and ${greetings.size} greetings to build")
        val up = LabUpload(saved.photo, saved.video, saved.consent, ages, chron, declining)
        val sid = runCatching { sync.open(up) }.getOrElse { e ->
            if (e is UnderAgeException) saved.delete()
            LabLog.i("cache", "background build not started: ${e.javaClass.simpleName}")
            return Result.success()
        }
        try {
            repeat(BUILD_POLLS) {
                val built = lab.buildStatus(sid)
                if (built?.status?.error != null) { LabLog.i("cache", "background build failed at ${built.status.error}"); return Result.success() }
                if (built?.status?.done == true) {
                    sync.storeBuilt(built.items)
                    renderGreetings(lab, sid, cache, versions, greetings)
                    val step = runCatching { today.registry.steps().firstOrNull() }.getOrNull()
                    renderChips(lab, sid, cache, versions, ages.mapValues { (_, a) -> maxOf(a, chron) }, chron, step?.habit?.label, step?.habit?.stepText, step?.yearsSaved)
                    return Result.success()
                }
                delay(5000)
            }
            return Result.retry()
        } finally {
            lab.closeSession(sid)
        }
    }

    /**
     * Spec lab-call-speed SP-8: renders each future's greeting in the open session (the lab's /prerender: the same pipeline as an
     * answer line, at the session's exact looks age) and stores it. Kept only when every sentence came back as a real lip-synced clip
     * and downloaded: a voice-over fallback or a missing clip is never cached as the day's greeting (the call then uses Gemini's live one).
     */
    private suspend fun renderGreetings(lab: LabClient, sid: String, cache: LabCache, versions: Map<String, String>, todo: List<GreetingLine.Job>) {
        val clipVersion = versions["filler_clip"] ?: return
        for (g in todo) {
            val t0 = SystemClock.elapsedRealtime()
            val job = runCatching { lab.prerender(sid, g.timeline.id, mapOf("greeting" to g.sentences)) }.getOrNull()
            if (job == null) { LabLog.i("greeting", "${g.timeline.id}: not started"); continue }
            var st: LabClient.Prerendered? = null
            var polls = 0
            while (polls++ < GREETING_POLLS) {
                delay(5000)
                st = runCatching { lab.prerenderStatusFull(job) }.getOrNull()
                if (st?.done == true) break
            }
            val done = st?.takeIf { it.done }
            if (done == null) { LabLog.i("greeting", "${g.timeline.id}: timed out after ${(SystemClock.elapsedRealtime() - t0) / 1000} s, not cached"); continue }
            val urls = done.items["greeting"].orEmpty(); val ok = done.synced["greeting"].orEmpty()
            if (urls.size != g.sentences.size || ok.size != g.sentences.size || !ok.all { it }) {
                LabLog.i("greeting", "${g.timeline.id}: not cached, a clip is missing or not lip-synced"); continue
            }
            val clips = urls.map { u -> runCatching { lab.download(u) }.getOrNull() }
            if (clips.any { it == null }) { LabLog.i("greeting", "${g.timeline.id}: not cached, a download failed"); continue }
            clips.forEachIndexed { i, b -> cache.store(LabCache.greetKey(g.timeline.id, g.bucket, g.hash, i, g.age), b!!, clipVersion) }
            LabLog.i("greeting", "${g.timeline.id}: ${clips.size} clips, ${clips.sumOf { it!!.size } / 1024} KB, rendered and stored in ${(SystemClock.elapsedRealtime() - t0) / 1000} s")
        }
        cache.evictOldFillers(todo.associate { it.timeline.id to it.age })      // only today's clips of a future stay
        cache.evict()
    }

    /**
     * Task 11: the answers to the first three chips of each future, written by Gemini (the Worker's /script) and rendered by the lab
     * ahead of the call. Built only while the lab is reachable (this runs inside the build session); a refused or failed script
     * (rate limit, no network) skips that chip silently and the on-device line is used at the tap, as before. Kept only when every
     * sentence came back lip-synced and downloaded.
     */
    private suspend fun renderChips(lab: LabClient, sid: String, cache: LabCache, versions: Map<String, String>, ages: Map<String, Double>,
                                    chron: Double, habit: String?, step: String?, yearsSaved: Double?) {
        val clipVersion = versions["filler_clip"] ?: return
        val device = LabDevice.id(applicationContext)
        for ((tl, age) in ages) {
            val bucket = LabCache.bucket(age)
            val todo = ChipPlan.QUESTIONS.filter { !cache.chipStored(tl, bucket, age, it, versions) }
            if (todo.isEmpty()) continue
            val texts = LinkedHashMap<String, String>()
            for (q in todo) {
                val text = lab.script(ChipPlan.request(device, tl, age, q, chron, habit, step, yearsSaved)) ?: continue
                texts[q] = text
            }
            if (texts.isEmpty()) { LabLog.i("chip", "$tl: no script (skipped silently)"); continue }
            val items = texts.entries.mapIndexed { i, (_, t) -> "chip_$i" to LabSentences.split(t).take(4) }.toMap()
            val job = runCatching { lab.prerender(sid, tl, items) }.getOrNull() ?: continue
            var st: LabClient.Prerendered? = null
            var polls = 0
            while (polls++ < GREETING_POLLS) {
                delay(5000)
                st = runCatching { lab.prerenderStatusFull(job) }.getOrNull()
                if (st?.done == true) break
            }
            val done = st?.takeIf { it.done } ?: run { LabLog.i("chip", "$tl: timed out, not cached"); null } ?: continue
            texts.entries.forEachIndexed { i, (q, t) ->
                val urls = done.items["chip_$i"].orEmpty(); val ok = done.synced["chip_$i"].orEmpty()
                val want = items.getValue("chip_$i").size
                if (urls.size != want || ok.size != want || !ok.all { it }) { LabLog.i("chip", "$tl: chip $i not cached, a clip is missing or not lip-synced"); return@forEachIndexed }
                val clips = urls.map { u -> runCatching { lab.download(u) }.getOrNull() }
                if (clips.any { it == null }) { LabLog.i("chip", "$tl: chip $i not cached, a download failed"); return@forEachIndexed }
                cache.storeChip(tl, bucket, age, q, t, clips.map { it!! }, clipVersion)
                LabLog.i("chip", "$tl: chip $i stored (${clips.size} clips, ${clips.sumOf { it!!.size } / 1024} KB)")
            }
        }
        cache.evictOldFillers(ages)
        cache.evict()
    }

    /**
     * Task 4 session mode: today's greetings (exact looks age, same keys and checks as before) and then the chip answers, rendered in
     * [sid] with the lab's /prerender, which waits while a call line is being made and gives way to /speak between stages. A greeting
     * already stored is never rendered again; one job at a time (unique work), so two greetings are never made at once.
     */
    private suspend fun inSession(lab: LabClient, sync: LabCacheSync, sid: String): Result {
        val savedAge = runCatching { applicationContext.dataStore.data.first()[com.watchage.CHRONOLOGICAL_AGE_KEY] }.getOrNull()
        val today = runCatching { FutureAges.today(repository.observeAll().first(), LocalDate.now(), savedAge = savedAge) }.getOrNull()
            ?: run { LabLog.i("greeting", "session build skipped: today's looks ages are not available"); return Result.success() }
        val versions = lab.versions() ?: run { LabLog.i("greeting", "session build skipped: the lab is not answering"); return Result.success() }
        val hash = sync.recordingHash() ?: run { LabLog.i("greeting", "session build skipped: no recording hash"); return Result.success() }
        val chron = today.chronological.coerceIn(10.0, 110.0)
        val ages = LabConstants.TIMELINES.associateWith { id -> maxOf(today.looks.getValue(Timeline.entries.first { it.id == id }).looksAge.coerceIn(10.0, 110.0), chron) }
        val cache = LabCache(sync.root, hash)
        val habit = runCatching { today.registry.steps().firstOrNull()?.habit?.label }.getOrNull()
        val greetings = if (versions["filler_clip"] == null) emptyList() else GreetingLine.jobs(today.looks, habit, today.chronological)
            .filter { cache.greetingMissing(it.timeline.id, it.bucket, it.age, it.hash, it.sentences.size, versions).isNotEmpty() }
        val chips = chipsMissing(cache, versions, ages)
        LabLog.i("greeting", "session build in ${sid.take(6)}: ${greetings.size} greetings to render, chips missing ${if (chips) "yes" else "no"}")
        if (greetings.isEmpty() && !chips) return Result.success()
        renderGreetings(lab, sid, cache, versions, greetings)
        if (chips) {
            val step = runCatching { today.registry.steps().firstOrNull() }.getOrNull()
            renderChips(lab, sid, cache, versions, ages, chron, step?.habit?.label, step?.habit?.stepText, step?.yearsSaved)
        }
        return Result.success()                                   // the session stays open: it is the call's
    }

    private fun chipsMissing(cache: LabCache, versions: Map<String, String>, ages: Map<String, Double>): Boolean =
        versions["filler_clip"] != null && ages.any { (tl, age) -> ChipPlan.QUESTIONS.any { !cache.chipStored(tl, LabCache.bucket(age), age, it, versions) } }

    companion object {
        private const val GREETING_POLLS = 120          // 10 min per future
        private const val NAME = "LabCacheWorker"
        private const val BUILD_POLLS = 180          // 15 min

        /** BP-11: a cancelled preparation stops the queued cache build too. */
        fun cancel(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(NAME) }

        private const val KEY_SESSION = "session"

        /**
         * Task 4: greetings and chips in an existing session [sid] (after a call ends, or a preparation finished while the app was
         * in the background). Any network (the clips are small); KEEP, so a second request while one runs adds nothing.
         */
        fun enqueueForSession(context: Context, sid: String) {
            val req = OneTimeWorkRequestBuilder<LabCacheWorker>()
                .setInputData(androidx.work.workDataOf(KEY_SESSION to sid))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, req)
        }

        /** Queued after a successful sync; one at a time. */
        fun enqueue(context: Context) {
            val req = OneTimeWorkRequestBuilder<LabCacheWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, req)
        }
    }
}
