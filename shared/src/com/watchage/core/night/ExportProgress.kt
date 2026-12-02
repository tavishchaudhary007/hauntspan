package com.watchage.core.night

import kotlin.math.roundToInt

/**
 * One export progress number, 0 to 100, that never goes backwards (spec requiem-player-fixes RP-5).
 * Composing music 0-60, mixing heartbeat 60-70, rendering video 70-100. With cached audio it starts at 60.
 */
class ExportProgress(cached: Boolean) {
    enum class Stage(val label: String, val from: Int, val to: Int) {
        COMPOSE("Composing music", 0, 60),
        MIX("Mixing heartbeat", 60, 70),
        RENDER("Rendering video", 70, 100)
    }

    var stage: Stage = if (cached) Stage.MIX else Stage.COMPOSE
        private set
    /** 0..100, monotonic. */
    var percent: Int = if (cached) Stage.MIX.from else 0
        private set

    /** Reports [fraction] (0..1) of [stage]; earlier stages or lower values never lower the number. */
    fun report(stage: Stage, fraction: Double): Int {
        if (stage.ordinal >= this.stage.ordinal) this.stage = stage
        val v = (stage.from + (stage.to - stage.from) * fraction.coerceIn(0.0, 1.0)).roundToInt()
        if (v > percent) percent = v.coerceAtMost(100)
        return percent
    }

    fun done(): Int { stage = Stage.RENDER; percent = 100; return percent }
}
