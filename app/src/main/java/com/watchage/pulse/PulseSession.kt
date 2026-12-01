package com.watchage.pulse

import com.watchage.pulse.PulseConstants as C
import kotlin.math.max

/** The torch, behind an interface so tests can check it always goes off (HJ-3.7). */
interface Torch {
    fun on()
    fun off()
}

/** Why a ritual ended without a reading, or what the user must fix right now (HJ-4). */
enum class PulseProblem(val message: String) {
    NO_FINGER("The jar is empty. Cover the camera and flash with your fingertip."),
    TOO_BRIGHT("Too much moonlight. Cover the lens completely."),
    TOO_HARD("Gently, Doctor. You're squeezing the life out of it. Lighten your touch."),
    MOTION("The creature twitched. Hold still and we'll start again."),
    POOR_SIGNAL("The spirits are unclear. Try a warmer finger."),
    NO_FLASH("This phone has no flash, so the lab can't light your fingertip. Try another phone."),
    CAMERA_ERROR("The lab's lens is jammed. Close other camera apps and try again.");

    companion object {
        fun of(issue: FingerIssue): PulseProblem = when (issue) {
            FingerIssue.TOO_BRIGHT -> TOO_BRIGHT
            FingerIssue.TOO_HARD -> TOO_HARD
            FingerIssue.MOTION -> MOTION
            else -> NO_FINGER
        }
    }
}

sealed interface PulseState {
    data object Idle : PulseState
    /** Torch on, waiting for a steady finger; [problem] says what to fix. */
    data class Waiting(val problem: PulseProblem) : PulseState
    /** [elapsedMs] of the 25 s capture; [secondsLeft] for the countdown. */
    data class Measuring(val elapsedMs: Long, val secondsLeft: Int) : PulseState {
        val progress: Float get() = (elapsedMs.toFloat() / C.CAPTURE_MS).coerceIn(0f, 1f)
    }
    data class Done(val result: PulseResult) : PulseState
    data class Failed(val problem: PulseProblem) : PulseState
}

/**
 * The Heart in a Jar ritual (spec HJ-3, HJ-4): torch on at [start]; frames come in through
 * [onFrame]; the 25 s capture starts on the first good frame and restarts on motion or a lost
 * finger; [tick] enforces the 40 s hard cap even when frames stop. Every way out goes through
 * [stop], which turns the torch off exactly once. Pure Kotlin; times are milliseconds.
 */
class PulseSession(private val torch: Torch, private val process: (List<PulseSample>) -> PulseResult = PulseProcessor::process) {
    var state: PulseState = PulseState.Idle
        private set
    var torchOn = false
        private set

    private val finger = FingerCheck()
    private val samples = ArrayList<PulseSample>(1600)
    private var startedAt = 0L
    private var measureFrom = -1L
    private var lostSince = -1L
    private val live = LiveBeats()

    fun start(nowMs: Long) {
        stop()
        finger.reset(); samples.clear(); live.reset()
        measureFrom = -1L; lostSince = -1L
        startedAt = nowMs
        torch.on(); torchOn = true
        state = PulseState.Waiting(PulseProblem.NO_FINGER)
    }

    /** Feeds one frame. Returns true when this frame is a detected beat (for the heart and haptics). */
    fun onFrame(stats: FrameStats, frameMs: Long, nowMs: Long): Boolean {
        if (!running) return false
        if (capped(nowMs)) return false
        val issue = finger.check(stats)
        if (issue == FingerIssue.NONE) {
            lostSince = -1L
            if (measureFrom < 0) { measureFrom = frameMs; samples.clear(); live.reset() }
            samples.add(PulseSample(frameMs, stats.red))
            val elapsed = frameMs - measureFrom
            if (elapsed >= C.CAPTURE_MS) { finish(); return false }
            state = PulseState.Measuring(elapsed, secondsLeft(elapsed))
            return live.add(frameMs, stats.red)
        }
        if (measureFrom >= 0) {
            val elapsed = frameMs - measureFrom
            when {
                // Motion restarts the capture, except while it is still warming up (exposure settling).
                issue == FingerIssue.MOTION && elapsed > C.WARMUP_MS -> restart(PulseProblem.MOTION)
                issue == FingerIssue.MOTION -> Unit
                else -> {
                    if (lostSince < 0) lostSince = frameMs
                    if (frameMs - lostSince > C.FINGER_LOST_MS) restart(PulseProblem.of(issue))
                }
            }
        } else {
            state = PulseState.Waiting(PulseProblem.of(issue))
        }
        return false
    }

    /** Called a few times a second: the hard cap holds even when the camera stops sending frames. */
    fun tick(nowMs: Long) { if (running) capped(nowMs) }

    /** A camera-level failure (no flash, camera busy): stop with that message. */
    fun fail(problem: PulseProblem) { stop(); state = PulseState.Failed(problem) }

    /** Cancel, leave the screen, error or finish: the torch goes off. Safe to call any time. */
    fun stop() {
        if (torchOn) { torchOn = false; torch.off() }
        if (state is PulseState.Waiting || state is PulseState.Measuring) state = PulseState.Idle
    }

    val running: Boolean get() = state is PulseState.Waiting || state is PulseState.Measuring

    private fun capped(nowMs: Long): Boolean {
        if (nowMs - startedAt < C.HARD_CAP_MS) return false
        fail(PulseProblem.POOR_SIGNAL)
        return true
    }

    private fun restart(problem: PulseProblem) {
        measureFrom = -1L; lostSince = -1L; samples.clear(); live.reset(); finger.reset()
        state = PulseState.Waiting(problem)
    }

    private fun finish() {
        val result = process(samples.toList())
        torchOn.let { if (it) { torchOn = false; torch.off() } }
        state = if (result.bpm != null) PulseState.Done(result) else PulseState.Failed(PulseProblem.POOR_SIGNAL)
    }

    /** The detrended live signal for the green trace (newest last), and how many points are valid. */
    fun trace(out: FloatArray): Int = live.trace(out)

    companion object {
        fun secondsLeft(elapsedMs: Long): Int = max(0L, (C.CAPTURE_MS - elapsedMs + 999) / 1000).toInt()
    }
}

/**
 * Live beat detection for the animation and haptic tick: the red value minus its 1 s average,
 * flipped (blood darkens the frame), with a beat at each local peak above half the recent
 * maximum, at least 290 ms apart. Fixed buffers, nothing allocated per frame.
 */
class LiveBeats {
    private val t = LongArray(N); private val v = DoubleArray(N); private val d = FloatArray(N)
    private var n = 0; private var head = 0
    private var lastBeat = Long.MIN_VALUE / 2

    fun reset() { n = 0; head = 0; lastBeat = Long.MIN_VALUE / 2 }

    fun add(tMs: Long, red: Double): Boolean {
        t[head] = tMs; v[head] = red
        // 1 s moving average of the newest samples.
        var sum = 0.0; var k = 0
        var i = head
        while (k < n + 1 && tMs - t[i] <= 1000L) { sum += v[i]; k++; i = (i - 1 + N) % N }
        val det = (-(red - sum / k)).toFloat()
        d[head] = det
        head = (head + 1) % N; if (n < N) n++
        if (n < 3) return false
        // Is the previous sample a peak above half the recent max?
        val p = (head - 2 + N) % N; val pp = (head - 3 + N) % N; val c = (head - 1 + N) % N
        if (!(d[p] > d[pp] && d[p] >= d[c])) return false
        var mx = 0f; var j = 0; i = c
        while (j < n && tMs - t[i] <= C.LIVE_WINDOW_MS) { mx = maxOf(mx, d[i]); j++; i = (i - 1 + N) % N }
        if (mx <= 0f || d[p] < 0.5f * mx || t[p] - lastBeat < C.LIVE_REFRACTORY_MS) return false
        lastBeat = t[p]
        return true
    }

    /** Copies the newest points (oldest first) into [out]; returns how many were written. */
    fun trace(out: FloatArray): Int {
        val m = minOf(n, out.size)
        for (k in 0 until m) out[k] = d[(head - m + k + N) % N]
        return m
    }

    companion object { const val N = 256 }
}

/** The Ghost Doctor's one-line comment by bpm (HJ-2.6). */
object PulseComment {
    fun forBpm(bpm: Int): String = when {
        bpm < 55 -> "Slow as a crypt door."
        bpm <= 75 -> "Steady as a gravestone."
        bpm <= 90 -> "A lively corpse."
        bpm <= 110 -> "Racing like a bat out of the belfry."
        else -> "Your heart is fleeing the castle. Rest, then try again."
    }

    /** TalkBack line for a result (HJ-7.1). */
    fun spoken(r: PulseResult): String =
        if (r.bpm == null) "No reading. ${PulseProblem.POOR_SIGNAL.message}"
        else "${r.bpm} beats per minute, ${r.confidence.label.lowercase()} confidence"
}
