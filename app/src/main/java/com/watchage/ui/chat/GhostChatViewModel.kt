package com.watchage.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.Evidence
import com.watchage.data.HealthRepository
import com.watchage.engine.AgeResult
import com.watchage.network.ChatRateLimiter
import com.watchage.network.ChatTurn
import com.watchage.network.GhostDoctorClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** A chat bubble. Notices (rate-limit text) are shown but never sent as history. */
/** [timeMs]: when the message was added, shown as HH:mm in its bubble. */
data class ChatMessage(
    val turn: ChatTurn,
    val isNotice: Boolean = false,
    val timeMs: Long = System.currentTimeMillis()
)

data class GhostChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val isTyping: Boolean = false
)

@HiltViewModel
class GhostChatViewModel @Inject constructor(
    private val repository: HealthRepository,
    private val client: GhostDoctorClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(GhostChatUiState())
    val uiState: StateFlow<GhostChatUiState> = _uiState

    private val limiter = ChatRateLimiter()

    /** Returns true when the question was accepted (the input box can clear). */
    fun ask(raw: String): Boolean {
        val question = raw.trim().take(Evidence.GHOST_CHAT_MAX_QUESTION_CHARS)
        val current = _uiState.value
        if (question.isBlank() || current.isTyping) return false

        val history = current.messages.filterNot { it.isNotice }.map { it.turn }
        val userMsg = ChatMessage(ChatTurn(ChatTurn.ROLE_USER, question))

        val waitMs = limiter.tryAcquire()
        if (waitMs > 0L) {
            val seconds = (waitMs + MS_PER_SECOND - 1) / MS_PER_SECOND
            val notice = ChatMessage(
                ChatTurn(ChatTurn.ROLE_GHOST, "👻 Too many whispers, mortal. Wait $seconds s and ask again."),
                isNotice = true
            )
            _uiState.value = current.copy(messages = current.messages + notice)
            return false
        }

        _uiState.value = current.copy(messages = current.messages + userMsg, isTyping = true)

        viewModelScope.launch {
            val chronAge = repository.observeRecent(1).first().firstOrNull()?.chronologicalAge
            val result = chronAge?.let { repository.computeAgeResult(it) }
            val reply = withContext(Dispatchers.IO) {
                when (result) {
                    is AgeResult.Computed -> client.askGhostDoctor(question, history, result)
                    is AgeResult.Insufficient -> client.chatCalibrating(result.daysAvailable)
                    null -> client.chatCalibrating(0)
                }
            }
            val ghostMsg = ChatMessage(ChatTurn(ChatTurn.ROLE_GHOST, reply))
            _uiState.value = _uiState.value.copy(
                messages = _uiState.value.messages + ghostMsg,
                isTyping = false
            )
        }
        return true
    }

    private companion object {
        const val MS_PER_SECOND = 1000L
    }
}
