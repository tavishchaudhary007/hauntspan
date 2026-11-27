package com.watchage.network

import com.watchage.Evidence
import com.watchage.engine.AgeResult

/** One chat message. [role] is "user" or "ghost" (matches the Lambda chat action). */
data class ChatTurn(val role: String, val text: String) {
    companion object {
        const val ROLE_USER = "user"
        const val ROLE_GHOST = "ghost"
    }
}

/**
 * Body sent to the Lambda chat action. By construction it holds ONLY the question,
 * the last few messages and the computed summary -- never raw health series.
 */
data class GhostChatRequest(
    val action: String,
    val question: String,
    val history: List<ChatTurn>,
    val summary: GhostDoctorPayload
) {
    companion object {
        const val ACTION_CHAT = "chat"
    }
}

/** Builds the chat request: trims the question and keeps the last few history messages. */
fun buildGhostChatRequest(
    question: String,
    history: List<ChatTurn>,
    result: AgeResult.Computed
): GhostChatRequest = GhostChatRequest(
    action = GhostChatRequest.ACTION_CHAT,
    question = question.trim().take(Evidence.GHOST_CHAT_MAX_QUESTION_CHARS),
    history = history.takeLast(Evidence.GHOST_CHAT_HISTORY_MESSAGES),
    summary = GhostDoctorPayload(
        age = result.weeklyAge,
        range = String.format("%.1f–%.1f", result.rangeLow, result.rangeHigh),
        pace = result.paceOfAging,
        perMetricYears = result.perMetricYears,
        notableEvents = result.notableEvents
    )
)

/** Simple sliding-window limiter so the free Gemini tier is not hit. */
class ChatRateLimiter(
    private val maxPerWindow: Int = Evidence.GHOST_CHAT_MAX_QUESTIONS_PER_WINDOW,
    private val windowMs: Long = Evidence.GHOST_CHAT_RATE_WINDOW_MS,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val stamps = ArrayDeque<Long>()

    /** Returns 0 and records the call if allowed, else the milliseconds to wait. */
    @Synchronized
    fun tryAcquire(): Long {
        val now = clock()
        while (stamps.isNotEmpty() && now - stamps.first() >= windowMs) stamps.removeFirst()
        if (stamps.size >= maxPerWindow) return windowMs - (now - stamps.first())
        stamps.addLast(now)
        return 0L
    }
}
