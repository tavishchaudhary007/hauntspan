package com.watchage.network.tools

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.watchage.network.ChatTurn

/** One Gemini turn through the Worker: the model's content object, unchanged (it may carry thought signatures). */
fun interface GhostToolTransport {
    /** [mode] is "AUTO" (tools allowed) or "NONE" (answer now). Returns null or throws on failure. */
    suspend fun generate(contents: JsonArray, declarations: JsonArray, mode: String): JsonObject?
}

sealed interface LoopResult {
    data class Answer(val text: String, val traces: List<ToolTrace>) : LoopResult
    /** The Worker or network failed. [traces]: tools that already ran, if any. */
    data class Failed(val traces: List<ToolTrace>) : LoopResult
}

/**
 * The function-calling loop on the phone (spec ghost-doctor-tools GDT-1.4): send the chat and the
 * tool declarations, run each functionCall locally, send back a functionResponse, and repeat until the
 * model answers in text. At most [maxCalls] tool calls per user message; after that the model is asked
 * to answer with what it has (function calling mode NONE).
 */
class GhostToolLoop(
    private val transport: GhostToolTransport,
    private val registry: ToolRegistry,
    private val maxCalls: Int = ToolConstants.MAX_TOOL_CALLS,
    private val declarations: JsonArray = ToolRegistry.declarations(),
    private val onToolsRunning: (Boolean) -> Unit = {}
) {
    companion object {
        /** Gemini contents from the chat history and the new question. Text only, no health data. */
        fun contents(history: List<ChatTurn>, question: String): JsonArray {
            val out = JsonArray()
            fun add(role: String, text: String) {
                val last = if (out.size() > 0) out.get(out.size() - 1).asJsonObject else null
                if (last != null && last.get("role").asString == role) {
                    val p = last.getAsJsonArray("parts").get(0).asJsonObject
                    p.addProperty("text", p.get("text").asString + "\n" + text)
                } else {
                    out.add(JsonObject().apply {
                        addProperty("role", role)
                        add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", text) }) })
                    })
                }
            }
            history.forEach { t -> if (t.text.isNotBlank()) add(if (t.role == ChatTurn.ROLE_GHOST) "model" else "user", t.text) }
            // Gemini wants the chat to start with the user.
            while (out.size() > 0 && out.get(0).asJsonObject.get("role").asString == "model") out.remove(0)
            add("user", question)
            return out
        }

        fun textOf(content: JsonObject): String =
            (content.getAsJsonArray("parts") ?: JsonArray()).mapNotNull { p ->
                val o = p as? JsonObject ?: return@mapNotNull null
                if (o.get("thought")?.takeIf { it.isJsonPrimitive }?.asBoolean == true) null
                else o.get("text")?.takeIf { it.isJsonPrimitive }?.asString
            }.joinToString("").trim()

        fun calls(content: JsonObject): List<JsonObject> =
            (content.getAsJsonArray("parts") ?: JsonArray()).mapNotNull { (it as? JsonObject)?.getAsJsonObject("functionCall") }
    }

    suspend fun run(history: List<ChatTurn>, question: String): LoopResult {
        val contents = contents(history, question)
        val traces = ArrayList<ToolTrace>()
        var used = 0
        repeat(ToolConstants.MAX_ROUNDS) {
            val mode = if (used >= maxCalls) "NONE" else "AUTO"
            val content = try {
                transport.generate(contents, declarations, mode)
            } catch (e: Exception) {
                null
            } ?: return LoopResult.Failed(traces)
            val fcs = calls(content)
            if (fcs.isEmpty()) {
                val text = textOf(content)
                return if (text.isNotEmpty()) LoopResult.Answer(text, traces) else LoopResult.Failed(traces)
            }
            if (mode == "NONE") return LoopResult.Failed(traces)
            // Keep the model's turn exactly as sent (thought signatures must come back unchanged).
            contents.add(content.deepCopy().apply { if (!has("role")) addProperty("role", "model") })
            val responses = JsonArray()
            onToolsRunning(true)
            for (fc in fcs) {
                val name = fc.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
                val result: JsonObject = if (used >= maxCalls) {
                    ToolRegistry.error("tool_call_limit", "Answer now with the results you already have.")
                } else {
                    used++
                    val t = registry.execute(name, fc.get("args") as? JsonObject)
                    traces += t
                    t.result
                }
                responses.add(JsonObject().apply {
                    add("functionResponse", JsonObject().apply {
                        fc.get("id")?.let { add("id", it) }
                        addProperty("name", name)
                        add("response", result)
                    })
                })
            }
            onToolsRunning(false)
            contents.add(JsonObject().apply { addProperty("role", "user"); add("parts", responses) })
        }
        return LoopResult.Failed(traces)
    }
}
