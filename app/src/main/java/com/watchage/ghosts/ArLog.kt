package com.watchage.ghosts

/**
 * Debug-only AR measurement (spec .kiro/specs/ar-solid, task 1). Writes "[ar] ..." lines (tag HauntspanAR) so ten runs can be
 * read as a table: availability, session state, every tracking change with its reason, planes and time to the first one, each
 * hit test, anchor state, frame rate, thermal state, exceptions, and one summary line when the AR screen is left.
 * Off (every call returns at once) unless [enabled]; the app passes BuildConfig.DEBUG. Never records frames, faces or health data.
 * Plain Kotlin with an injectable clock and sink, so the counting is unit-tested.
 */
class ArLog(
    private val enabled: Boolean,
    private val clockMs: () -> Long,
    private val sink: (String) -> Unit,
    private val thermal: () -> String = { "n/a" }
) {
    private var t0 = 0L
    private var lastState: String? = null
    private var lastReason: String? = null
    private var lastAnchor: String? = null
    private var lastPlanes = -1
    private var firstPlaneMs = -1L
    private var placedMs = -1L
    private var sessionMs = -1L
    private var failed: String? = null
    private var losses = 0
    private var recovered = 0
    private var lostNow = false
    private var frames = 0L
    private var lastFrameMs = 0L
    private var maxGapMs = 0L
    private var winStart = -1L
    private var winFrames = 0
    private var winMaxGap = 0L
    private var minFps = Float.MAX_VALUE
    private var worstThermal = "n/a"
    private var hits = 0
    private var hitFails = 0
    private var done = false
    private val reasons = LinkedHashMap<String, Int>()

    private fun now() = clockMs() - t0
    private fun out(s: String) { if (enabled) sink("[ar] ${now()} ms $s") }

    fun open(note: String = "") {
        if (!enabled) return
        t0 = clockMs(); winStart = -1L
        out("open $note".trim())
    }

    fun availability(a: String) = out("availability $a")
    fun permission(granted: Boolean) = out("camera permission ${if (granted) "granted" else "denied"}")
    fun sessionCreated() { if (sessionMs < 0) sessionMs = now(); out("session created") }
    fun sessionResumed() = out("session resumed")
    fun sessionPaused() = out("session paused")
    fun sessionFailed(e: Throwable) {
        failed = "${e.javaClass.simpleName}: ${e.message}"
        out("session FAILED $failed\n${e.stackTraceToString().take(1500)}")
    }

    /** Called every frame with the camera's tracking state and failure reason (their names) and the number of tracking planes. */
    fun frame(state: String, reason: String, planes: Int, anchor: String?) {
        if (!enabled) return
        val t = now()
        frames++
        if (lastFrameMs != 0L) {
            val gap = t - lastFrameMs
            if (gap > maxGapMs) maxGapMs = gap
            if (gap > winMaxGap) winMaxGap = gap
        }
        lastFrameMs = t
        winFrames++
        if (state != lastState || reason != lastReason) {
            out("tracking $state reason $reason")
            if (state != "TRACKING") reasons.merge(reason, 1, Int::plus)
            if (state != "TRACKING" && !lostNow && lastState == "TRACKING") { losses++; lostNow = true }
            if (state == "TRACKING" && lostNow) { recovered++; lostNow = false }
            lastState = state; lastReason = reason
        }
        if (planes != lastPlanes) {
            if (planes > 0 && firstPlaneMs < 0) { firstPlaneMs = t; out("first plane (planes $planes)") } else out("planes $planes")
            lastPlanes = planes
        }
        if (anchor != null && anchor != lastAnchor) { out("anchor $anchor"); lastAnchor = anchor }
        if (winStart < 0L) winStart = t
        if (t - winStart >= WINDOW_MS) {
            val fps = winFrames * 1000f / (t - winStart)
            val th = thermal()
            if (fps < minFps) minFps = fps
            if (rank(th) > rank(worstThermal)) worstThermal = th
            out("frames fps ${f1(fps)} max_gap ${winMaxGap} ms thermal $th")
            winStart = t; winFrames = 0; winMaxGap = 0L
        }
    }

    /** A hit test: what [kind] it was (plane, depth, point, instant), the trackable's state and the distance in metres. */
    fun hit(kind: String, ok: Boolean, trackable: String = "", distance: Float = -1f) {
        if (!enabled) return
        hits++
        if (!ok) hitFails++
        out("hit $kind ${if (ok) "ok" else "none"} $trackable${if (distance >= 0f) " ${String.format(java.util.Locale.US, "%.2f", distance)} m" else ""}".trim())
    }

    fun placed(via: String) {
        if (placedMs < 0) placedMs = now()
        out("placed via $via")
    }

    fun note(msg: String) = out(msg)

    /** One line for the run table; written once, when the AR screen is left. */
    fun summary(why: String) {
        if (!enabled || done) return
        done = true
        val t = now()
        val avg = if (frames > 1 && lastFrameMs > 0) (frames - 1) * 1000f / lastFrameMs else 0f
        sink("[ar] SUMMARY why=$why duration_ms=$t session_ms=$sessionMs first_plane_ms=$firstPlaneMs placed_ms=$placedMs " +
            "tracking_losses=$losses recovered=$recovered still_lost=$lostNow loss_reasons=$reasons frames=$frames avg_fps=${f1(avg)} " +
            "min_window_fps=${if (minFps == Float.MAX_VALUE) "n/a" else f1(minFps)} max_gap_ms=$maxGapMs worst_thermal=$worstThermal " +
            "hits=$hits hit_fails=$hitFails session_failed=${failed ?: "no"}")
    }

    private fun f1(x: Float) = String.format(java.util.Locale.US, "%.1f", x)

    private fun rank(s: String) = THERMAL.indexOf(s).coerceAtLeast(0)

    companion object {
        const val WINDOW_MS = 5000L
        private val THERMAL = listOf("n/a", "NONE", "LIGHT", "MODERATE", "SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN")
    }
}
