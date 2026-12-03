package com.watchage.futureself.lab

import java.io.IOException
import java.io.InterruptedIOException

/** Why a lab turn failed (spec lab-call-stuck-filler LS-4). */
enum class LabFailure { TIMEOUT, SESSION_GONE, AUTH, SERVER, NETWORK, EMPTY_SCRIPT }

/** What the call does about it. */
enum class LabAction { RETRY, RESETUP_THEN_RETRY, FALLBACK_TO_DEVICE, ERROR_STATE }

/** /speak answered with an HTTP error. */
class SpeakHttpException(val code: Int, body: String) : IOException("speak HTTP $code ${body.take(160)}")

/** The lab rendered the sentence but a stage failed ({stage, error} on the line). */
class SpeakStageException(val stage: String, val error: String) : IOException("stage $stage: $error")

/** No line arrived within its deadline. */
class SpeakTimeoutException(val index: Int, val ms: Long) : InterruptedIOException("sentence $index: no reply in $ms ms")

object LabRecovery {
    const val WEAK_LINE = "The line is weak. Trying again..."
    const val LAB_UNAVAILABLE = "Lab unavailable, using on-device call"
    const val EMPTY_SCRIPT = "Future you didn't catch that. Ask again?"
    const val RESETTING = "The lab forgot us. Setting it up again from your recording\u2026"

    fun classify(e: Throwable): LabFailure = when (e) {
        is SpeakTimeoutException -> LabFailure.TIMEOUT
        is SpeakHttpException -> when (e.code) { 404 -> LabFailure.SESSION_GONE; 401, 403 -> LabFailure.AUTH; else -> LabFailure.SERVER }
        is SpeakStageException -> LabFailure.SERVER
        is InterruptedIOException -> LabFailure.TIMEOUT          // OkHttp's own timeouts
        is IOException -> LabFailure.NETWORK
        else -> LabFailure.SERVER
    }

    /**
     * One retry per turn (LS-5): a timeout, a server stage error or a network drop is retried once; a forgotten session
     * is set up again from the saved recording and then retried once (or, with no saved recording, goes on-device); a
     * wrong token cannot be fixed by retrying. After the retry, the on-device call takes over. An empty script is an
     * error state: nothing is sent to the lab and the filler stops.
     */
    fun next(f: LabFailure, retriesUsed: Int, canResetup: Boolean): LabAction = when {
        f == LabFailure.EMPTY_SCRIPT -> LabAction.ERROR_STATE
        retriesUsed >= 1 -> LabAction.FALLBACK_TO_DEVICE
        f == LabFailure.AUTH -> LabAction.FALLBACK_TO_DEVICE
        f == LabFailure.SESSION_GONE -> if (canResetup) LabAction.RESETUP_THEN_RETRY else LabAction.FALLBACK_TO_DEVICE
        else -> LabAction.RETRY
    }

    /**
     * Spec lab-call-no-answer NA-3 (changes LS-5): what an empty Gemini turn (0 characters) does. With a lab answer pending
     * (a request running, or an answer clip playing or queued) it is ignored: it must not cancel or drop the answer.
     * With nothing pending and a filler playing it is the error state, as before.
     */
    fun emptyTurn(speakInFlight: Boolean, answerClip: Boolean, answering: Boolean): EmptyTurn = when {
        speakInFlight || answerClip -> EmptyTurn.IGNORE_PENDING
        answering -> EmptyTurn.ERROR_STATE
        else -> EmptyTurn.NOTHING
    }

    /**
     * Spec NA-4: the "weak line" notice shows only when a retry really starts, i.e. the turn is still the current one.
     * A retry of a turn that a newer turn has replaced is dropped (and its notice cleared).
     */
    fun retryStarts(myTurn: Int, currentTurn: Int): Boolean = myTurn == currentTurn
}

/**
 * Spec lab-call-no-answer NA-1, NA-4: the start of a retry, in this order. Dropped (false) when a newer turn replaced the
 * turn: the notice is cleared and nothing is sent. Otherwise the old request is cancelled first (it keeps its request id,
 * so the lab renders the retry under the same id), then the notice shows, then the caller sends the retry.
 */
object LabRetry {
    fun begin(myTurn: Int, currentTurn: () -> Int, cancelOld: () -> Unit, showNotice: () -> Unit, clearNotice: () -> Unit): Boolean {
        if (!LabRecovery.retryStarts(myTurn, currentTurn())) { clearNotice(); return false }
        cancelOld()
        showNotice()
        return true
    }
}

/** What an empty Gemini turn does (spec lab-call-no-answer NA-3). */
enum class EmptyTurn { IGNORE_PENDING, ERROR_STATE, NOTHING }

/**
 * Spec lab-call-no-answer NA-1: the one /speak in flight for a call. A new turn takes it ([take]) and cancels it; the
 * request id and connection are only what is needed to cancel. Thread safe (the mic, the main thread and the IO threads
 * all touch it).
 */
class SpeakInFlight {
    private val lock = Any()
    private var call: okhttp3.Call? = null
    private var req: String? = null
    private var turn = 0

    /** [turn]'s answer is pending from now on (before its connection exists). */
    fun begin(turn: Int) = synchronized(lock) { this.turn = turn }

    fun active(): Boolean = synchronized(lock) { turn != 0 }

    /** [turn]'s connection exists; false when the turn was already replaced (the caller then cancels [call] itself). */
    fun attach(turn: Int, call: okhttp3.Call, req: String): Boolean = synchronized(lock) {
        if (this.turn != turn) false else { this.call = call; this.req = req; true }
    }

    /**
     * Takes what is in flight and clears it; null when nothing was. Fix 4 Dec (spec lab-call-startup-latency P3): the turn is
     * remembered as cancelled on purpose, with [why] (a cut-in, a barge-in, a hang-up, a switch), so its failing stream is not
     * counted as a network failure, not retried and never sends the call on-device.
     */
    fun take(why: String = "cancelled"): Pair<okhttp3.Call?, String?>? = synchronized(lock) {
        if (turn != 0) { cancelled[turn] = why; while (cancelled.size > KEEP) cancelled.remove(cancelled.keys.first()) }
        if (turn == 0 && call == null && req == null) null else (call to req).also { call = null; req = null; turn = 0 }
    }

    /** Why [turn] was cancelled on purpose, or null when it was not. */
    fun cancelledWhy(turn: Int): String? = synchronized(lock) { cancelled[turn] }

    private val cancelled = LinkedHashMap<Int, String>()

    private companion object { const val KEEP = 16 }

    /** [turn] ended (however it ended); a newer turn's request is left alone. */
    fun finish(turn: Int) = synchronized(lock) { if (this.turn == turn) { call = null; req = null; this.turn = 0 } }
}

/**
 * Spec lab-call-no-answer NA-2: how long the app waits for a sentence. The lab's own fallback (voice over the idle loop)
 * fires at its `speak_fallback_s` (90 s) and needs a few seconds more to finish, so the app waits that plus
 * [MARGIN_MS] and never gives up before the lab answers. Every sentence has the lab's fallback, so every sentence gets
 * the same wait. The one source of the fallback time is the lab ([LAB_FALLBACK_DEFAULT_S] only when /health has none).
 */
object SpeakDeadlines {
    const val LAB_FALLBACK_DEFAULT_S = 90.0
    const val MARGIN_MS = 15_000L
    fun ms(fallbackSeconds: Double? = null): Long =
        ((fallbackSeconds?.takeIf { it > 0 } ?: LAB_FALLBACK_DEFAULT_S) * 1000).toLong() + MARGIN_MS
    fun forLine(index: Int, fallbackSeconds: Double? = null): Long = ms(fallbackSeconds)
}

/**
 * The lab's root cause (LS-2): in the media-mode lab call the phone's echo canceller does not see the speaker, so the
 * mic hears the filler, counts it as the user talking, cancels the turn, and plays the filler again when it stops.
 * While a filler or an answer plays (and [TAIL_MS] after), the mic needs [LOUD] for [HOLD_MS] to count as a barge-in,
 * and until then Gemini gets silence instead of the speaker's echo.
 */
class EchoGuard(private val quiet: Float = QUIET) {
    @Volatile var playing = false
        private set
    @Volatile private var tailUntil = 0L
    private var loudSince = -1L
    private var speaking = false

    fun playback(on: Boolean, nowMs: Long) {
        if (playing && !on) tailUntil = nowMs + TAIL_MS
        playing = on
    }

    private fun guarded(nowMs: Long) = playing || nowMs < tailUntil

    /** True when the mic's audio may go to Gemini as it is (else send silence). */
    fun pass(nowMs: Long): Boolean = !guarded(nowMs) || speaking

    /** The mic level (RMS 0..1) of one chunk; returns a new speaking edge, or null. */
    fun level(rms: Float, nowMs: Long): Boolean? {
        val loud = if (guarded(nowMs)) {
            if (rms > LOUD) { if (loudSince < 0) loudSince = nowMs; nowMs - loudSince >= HOLD_MS } else { loudSince = -1; false }
        } else { loudSince = -1; rms > quiet }
        if (loud == speaking) return null
        speaking = loud
        return loud
    }

    companion object {
        /**
         * Speech level while nothing plays. Was 0.03: on the phone (Samsung, call mic with noise suppression) no speech crossed it in
         * a whole call (3 Dec log: "no mic speech yet" on every turn), so talking never counted. The peaks are now logged.
         */
        const val QUIET = 0.012f
        const val LOUD = 0.12f
        const val HOLD_MS = 300L
        const val TAIL_MS = 400L
    }
}

/** P2-a diagnostic (4 Dec): a mic RMS (0..1) as dBFS, so very quiet call-mic levels read as numbers instead of 0.000. */
object MicLevel {
    fun dbfs(rms: Float): Int = if (rms <= 0f) -120 else (20.0 * kotlin.math.log10(rms.toDouble())).toInt().coerceAtLeast(-120)
}
