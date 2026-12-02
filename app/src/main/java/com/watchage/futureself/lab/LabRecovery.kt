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
}

/** LS-4: how long /speak may take for each sentence: the first 90 s (TTS, ageing, motion, lip sync), later ones 60 s. */
object SpeakDeadlines {
    const val FIRST_MS = 90_000L
    const val NEXT_MS = 60_000L
    fun forLine(index: Int): Long = if (index <= 0) FIRST_MS else NEXT_MS
}

/**
 * The lab's root cause (LS-2): in the media-mode lab call the phone's echo canceller does not see the speaker, so the
 * mic hears the filler, counts it as the user talking, cancels the turn, and plays the filler again when it stops.
 * While a filler or an answer plays (and [TAIL_MS] after), the mic needs [LOUD] for [HOLD_MS] to count as a barge-in,
 * and until then Gemini gets silence instead of the speaker's echo.
 */
class EchoGuard(private val quiet: Float = 0.03f) {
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
        const val LOUD = 0.12f
        const val HOLD_MS = 300L
        const val TAIL_MS = 400L
    }
}
