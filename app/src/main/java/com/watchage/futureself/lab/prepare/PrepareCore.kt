package com.watchage.futureself.lab.prepare

/**
 * Spec future-self-background-preparation (BP-3 to BP-24): the pure parts of the background job, with no Android types so they are
 * unit-tested. The job state machine, the swipe-away rule, the clip check and the "capsule, notification or nothing" rule.
 */
enum class PreparePhase {
    IDLE, UPLOADING, BUILDING, DOWNLOADING, READY, FAILED, CANCELLED, EXPIRED;

    /** A job is in flight. */
    val running: Boolean get() = this == UPLOADING || this == BUILDING || this == DOWNLOADING
    /** BP-17: the phone polls the lab only in these phases. */
    val polls: Boolean get() = this == UPLOADING || this == BUILDING
}

/** What was chosen to tell the user that the preparation is ready (BP-13, BP-23). SEEN: the candle screen showed it itself. */
enum class Announced { NONE, CAPSULE, NOTIFICATION, SEEN }

data class PrepareState(
    val jobId: String = "",
    val modal: Boolean = false,
    val sessionId: String? = null,
    val phase: PreparePhase = PreparePhase.IDLE,
    val progress: Double = 0.0,
    val stage: String = "",
    val line: String = "",
    val startedAt: Long = 0L,
    val readyAt: Long = 0L,
    /** The "Continue in background" button was tapped (BP-6). */
    val background: Boolean = false,
    val announced: Announced = Announced.NONE,
    /** The capsule was dismissed or tapped, so it does not come back. */
    val capsuleClosed: Boolean = false,
    /** A short code, never a reason that names a face or an age: "under18", "cancelled: grace", a stage name. */
    val error: String? = null,
    /** Timestamp of the newest process exit already handled by the swipe-away rule (BP-6.1). */
    val exitSeen: Long = 0L,
)

sealed interface PrepareEvent {
    data class Uploaded(val sessionId: String) : PrepareEvent
    data class Polled(val done: Boolean, val error: String?, val progress: Double, val stage: String, val line: String) : PrepareEvent
    /** The lab answers 404 for the session: a restart, the 2 h wipe, or a grace or deadline cancel. */
    object SessionGone : PrepareEvent
    /** Network errors went on past the cap (BP-8). */
    object NetworkGaveUp : PrepareEvent
    data class UploadFailed(val under18: Boolean) : PrepareEvent
    data class Downloaded(val ok: Boolean, val callable: Boolean, val nowMs: Long) : PrepareEvent
    object Cancel : PrepareEvent
}

object PrepareMachine {
    fun begin(jobId: String, modal: Boolean, nowMs: Long) =
        PrepareState(jobId = jobId, modal = modal, phase = PreparePhase.UPLOADING, startedAt = nowMs)

    /** One step. A job that has ended (or never ran) ignores everything but nothing: it never polls or downloads again (BP-17). */
    fun reduce(s: PrepareState, e: PrepareEvent): PrepareState {
        if (!s.phase.running) return s
        return when (e) {
            is PrepareEvent.Uploaded -> s.copy(sessionId = e.sessionId, phase = PreparePhase.BUILDING, progress = 0.0, stage = "queued")
            is PrepareEvent.Polled -> when {
                e.error != null && e.error.startsWith("cancelled") -> s.copy(phase = PreparePhase.EXPIRED, error = e.error)
                e.error != null -> s.copy(phase = PreparePhase.FAILED, error = e.error)
                e.done -> s.copy(phase = PreparePhase.DOWNLOADING, progress = 1.0, stage = e.stage, line = e.line)
                // The bar never goes backwards (the lab reports per stage).
                else -> s.copy(phase = PreparePhase.BUILDING, progress = maxOf(s.progress, e.progress.coerceIn(0.0, 1.0)), stage = e.stage, line = e.line)
            }
            PrepareEvent.SessionGone -> s.copy(phase = PreparePhase.EXPIRED, error = "gone")
            PrepareEvent.NetworkGaveUp -> s.copy(phase = PreparePhase.EXPIRED, error = "offline")
            is PrepareEvent.UploadFailed -> s.copy(phase = PreparePhase.FAILED, error = if (e.under18) UNDER_18 else "upload")
            is PrepareEvent.Downloaded ->
                if (e.ok && e.callable) s.copy(phase = PreparePhase.READY, readyAt = e.nowMs, progress = 1.0)
                else s.copy(phase = PreparePhase.FAILED, error = "clips")
            PrepareEvent.Cancel -> s.copy(phase = PreparePhase.CANCELLED)
        }
    }

    const val UNDER_18 = "under18"
}

/** BP-6.1: what the previous process's exit tells the restarted job. */
object ExitRule {
    /** ApplicationExitInfo.REASON_USER_REQUESTED (a swipe from recents on most phones) and REASON_USER_STOPPED (force stop). */
    const val USER_REQUESTED = 10
    const val USER_STOPPED = 11

    data class Exit(val reason: Int, val timestamp: Long)

    /**
     * True when the job must cancel: it is running without "Continue in background", and the newest exit of the app's process that
     * happened after the job began (and was not already handled) was a user exit. Any system kill (low memory, crash, OS update)
     * leaves it running; so does an unknown or missing reason.
     */
    fun cancelOnRestart(s: PrepareState, exits: List<Exit>): Boolean {
        if (!s.phase.running || s.background) return false
        val since = maxOf(s.startedAt, s.exitSeen)
        val newest = exits.filter { it.timestamp > since }.maxByOrNull { it.timestamp } ?: return false
        return newest.reason == USER_REQUESTED || newest.reason == USER_STOPPED
    }

    /** The timestamp to remember so the same exit is not handled twice. */
    fun newestAfter(s: PrepareState, exits: List<Exit>): Long = maxOf(s.exitSeen, exits.maxOfOrNull { it.timestamp } ?: 0L)
}

/** BP-13: a clip is valid when it is present, big enough and an MP4 (`ftyp` box at offset 4). */
object ClipCheck {
    const val MIN_BYTES = 2048L

    fun validHeader(size: Long, head: ByteArray): Boolean =
        size >= MIN_BYTES && head.size >= 8 && head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() && head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte()

    /** Every clip the lab listed is valid and the count matches (BP-13). [valid] holds one result per listed clip. */
    fun allValid(listed: Int, valid: List<Boolean>): Boolean = listed > 0 && valid.size == listed && valid.all { it }

    /** BP-30: ready only when a future can be called: its idle loop is among the valid clips. */
    fun callable(validNames: Set<String>, timelines: List<String>): Boolean = timelines.any { "idle_$it" in validNames }
}

enum class Announce { NONE, CAPSULE, NOTIFICATION }

/** Where the user is, for the announce rule. */
data class Presence(val foreground: Boolean, val locked: Boolean, val onCandleScreen: Boolean, val inCall: Boolean)

object AnnounceRule {
    /**
     * BP-13, BP-20, BP-23: the one way the user hears that the preparation is ready.
     * Nothing unless it is ready, callable and not announced yet. In the background or locked: the Android notification. In the
     * foreground: the capsule, except on the candle screen (it shows the result itself) or in a call (it waits until the call ends).
     */
    fun decide(s: PrepareState, callable: Boolean, p: Presence): Announce = when {
        s.phase != PreparePhase.READY || !callable || s.announced != Announced.NONE -> Announce.NONE
        !p.foreground || p.locked -> Announce.NOTIFICATION
        p.onCandleScreen || p.inCall -> Announce.NONE
        else -> Announce.CAPSULE
    }

    /** BP-24: the session is kept by the lab for this long after ready (Colab: 15 min idle; Modal: 10 min scale-down). */
    fun stillCallable(modal: Boolean, readyAt: Long, nowMs: Long): Boolean =
        readyAt > 0 && nowMs - readyAt < (if (modal) 10 else 15) * 60_000L
}
