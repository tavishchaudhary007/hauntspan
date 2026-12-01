package com.watchage.futureself.lab

import com.google.gson.JsonParser

/** Progress from `GET /lab/status` (FSV2-5.2). */
data class LabStatus(val stage: Stage, val percent: Int, val readyFutures: List<String>) {
    enum class Stage(val id: String, val line: String) {
        AGING("aging", "Ageing your face..."),
        VOICE("voice", "Learning your voice..."),
        MOTION("motion", "Waking them up..."),
        FILLERS("fillers", "Waking them up..."),
        DONE("done", "They are ready."),
        UNKNOWN("", "Brewing future you...");

        companion object { fun of(id: String?) = entries.firstOrNull { it.id == id && it != UNKNOWN } ?: UNKNOWN }
    }

    val line: String get() = stage.line
    val done: Boolean get() = stage == Stage.DONE

    companion object {
        /** Reads `{"stage":"aging","pct":40,"ready":["as_is"]}`. Bad input gives a safe unknown status. */
        fun parse(json: String?): LabStatus {
            val o = runCatching { JsonParser.parseString(json ?: "").asJsonObject }.getOrNull()
                ?: return LabStatus(Stage.UNKNOWN, 0, emptyList())
            val pct = runCatching { o.get("pct").asInt }.getOrDefault(0).coerceIn(0, 100)
            val ready = runCatching { o.getAsJsonArray("ready").map { it.asString } }.getOrDefault(emptyList())
            val stage = Stage.of(runCatching { o.get("stage").asString }.getOrNull())
            return LabStatus(stage, if (stage == Stage.DONE) 100 else pct, ready)
        }
    }
}
