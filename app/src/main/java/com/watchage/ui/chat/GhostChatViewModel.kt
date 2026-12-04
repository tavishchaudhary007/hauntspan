package com.watchage.ui.chat

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.watchage.CHRONOLOGICAL_AGE_KEY
import com.watchage.DEMO_MODE_KEY
import com.watchage.Evidence
import com.watchage.core.memory.Adherence
import com.watchage.core.memory.MemoryConstants
import com.watchage.core.memory.PrescriptionRules
import com.watchage.core.memory.TargetParser
import com.watchage.core.memory.VisitPolicy
import com.watchage.core.night.NightResult
import com.watchage.core.night.NightSpikeDetector
import com.watchage.data.HealthRepository
import com.watchage.data.chat.ChatMemory
import com.watchage.data.chat.VisitEntity
import com.watchage.dataStore
import com.watchage.engine.AgeResult
import com.watchage.network.ChatRateLimiter
import com.watchage.network.ChatTurn
import com.watchage.network.GhostDoctorClient
import com.watchage.network.SummaryParser
import com.watchage.network.tools.GhostToolLoop
import com.watchage.network.tools.GhostToolTransport
import com.watchage.network.tools.LabChips
import com.watchage.network.tools.LoopResult
import com.watchage.network.tools.ToolContext
import com.watchage.network.tools.ToolHabit
import com.watchage.network.tools.ToolRegistry
import com.watchage.network.tools.ToolTrace
import com.watchage.requiem.DemoNight
import com.watchage.requiem.NightReader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** Spec ghost-doctor-memory GDM-5.3: "Doctor remembers me", default on. */
val DOCTOR_REMEMBERS_KEY = booleanPreferencesKey("doctor_remembers")
private val PRIVACY_SEEN_KEY = booleanPreferencesKey("doctor_privacy_line_seen")

/**
 * A chat bubble. Notices (rate-limit text) are shown but never sent as history. [timeMs]: when the
 * message was added, shown as HH:mm. [traces]: the tools behind this reply ("Calculated in the lab").
 * [labCard]: an offline tool result shown as a plain card, with no AI wording (GDT-4.4).
 * [visitStart]: the start of the visit it belongs to, used for the date headers and the context window.
 */
data class ChatMessage(
    val turn: ChatTurn,
    val isNotice: Boolean = false,
    val timeMs: Long = System.currentTimeMillis(),
    val traces: List<ToolTrace> = emptyList(),
    val labCard: Boolean = false,
    val visitStart: Long = 0L
)

data class GhostChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val isTyping: Boolean = false,
    /** True while tools run on the phone ("Stirring the cauldron..."). */
    val toolsRunning: Boolean = false,
    val hasOlder: Boolean = false,
    val remembers: Boolean = true,
    val showPrivacyLine: Boolean = false,
    /** Habits whose advice was kept: shown as a "cured" stamp in the history. */
    val cured: Set<String> = emptySet(),
    /** A "New consultation" was started: the header shows before the first message. */
    val pendingVisitStart: Long? = null,
    val burning: Boolean = false
)

@HiltViewModel
class GhostChatViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: HealthRepository,
    private val client: GhostDoctorClient,
    private val nightReader: NightReader,
    private val memory: ChatMemory
) : ViewModel() {

    private val _uiState = MutableStateFlow(GhostChatUiState())
    val uiState: StateFlow<GhostChatUiState> = _uiState

    private val limiter = ChatRateLimiter()
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** The visit the next message joins, and whether it is the first message of that visit. */
    private var forceNewVisit = false
    private var scores: Map<Long, Adherence> = emptyMap()
    private var followUpDone = false
    private var oldestLoaded = Long.MAX_VALUE

    init {
        viewModelScope.launch { load() }
    }

    private var loadedOnce = false

    /** Called when the chat opens: picks up changes made in About (remember toggle, burned records). */
    fun reload() {
        if (!loadedOnce) { loadedOnce = true; return }       // init already loaded
        if (_uiState.value.isTyping) return
        viewModelScope.launch {
            scores = emptyMap(); followUpDone = false; forceNewVisit = false
            load()
        }
    }

    private suspend fun load() = withContext(Dispatchers.IO) {
        val prefs = context.dataStore.data.first()
        val remembers = prefs[DOCTOR_REMEMBERS_KEY] ?: true
        val latest = memory.latestVisit()
        val msgs = latest?.let { v -> memory.messages(v.id).map { it.toUi(v.startedAt) } }.orEmpty()
        oldestLoaded = latest?.startedAt ?: Long.MAX_VALUE
        val hasOlder = latest != null && memory.olderVisits(oldestLoaded, 1).isNotEmpty()
        _uiState.value = _uiState.value.copy(
            messages = msgs, hasOlder = hasOlder, remembers = remembers,
            showPrivacyLine = !(prefs[PRIVACY_SEEN_KEY] ?: false), cured = memory.curedHabits()
        )
        // Summarise visits that ended (on the next app open), including the latest one when it is stale.
        val lastAt = latest?.endedAt
        val stale = latest != null && VisitPolicy.shouldStartNew(lastAt, System.currentTimeMillis(), zone)
        memory.unsummarised(if (stale) -1L else latest?.id ?: -1L).forEach { summarise(it) }
    }

    /** Older visits load lazily, three at a time (GDM-1.3). */
    fun loadOlder() {
        viewModelScope.launch(Dispatchers.IO) {
            val older = memory.olderVisits(oldestLoaded, 3)
            if (older.isEmpty()) { _uiState.value = _uiState.value.copy(hasOlder = false); return@launch }
            val chunk = older.asReversed().flatMap { v -> memory.messages(v.id).map { it.toUi(v.startedAt) } }
            oldestLoaded = older.last().startedAt
            val more = memory.olderVisits(oldestLoaded, 1).isNotEmpty()
            _uiState.value = _uiState.value.copy(messages = chunk + _uiState.value.messages, hasOlder = more)
        }
    }

    fun newConsultation() {
        if (_uiState.value.isTyping) return
        forceNewVisit = true
        _uiState.value = _uiState.value.copy(pendingVisitStart = System.currentTimeMillis())
    }

    fun setRemembers(on: Boolean) {
        _uiState.value = _uiState.value.copy(remembers = on)
        viewModelScope.launch { context.dataStore.edit { it[DOCTOR_REMEMBERS_KEY] = on } }
    }

    fun dismissPrivacyLine() {
        _uiState.value = _uiState.value.copy(showPrivacyLine = false)
        viewModelScope.launch { context.dataStore.edit { it[PRIVACY_SEEN_KEY] = true } }
    }

    /** "Burn the records": deletes every visit, message, summary and prescription (GDM-5.2). */
    fun burn() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { memory.burn() }
            scores = emptyMap(); followUpDone = false; forceNewVisit = false; oldestLoaded = Long.MAX_VALUE
            _uiState.value = _uiState.value.copy(messages = emptyList(), hasOlder = false, cured = emptySet(), pendingVisitStart = null, burning = false)
        }
    }

    fun burnAnimationStart() { _uiState.value = _uiState.value.copy(burning = true) }

    /** Returns true when the question was accepted (the input box can clear). */
    fun ask(raw: String): Boolean {
        val question = raw.trim().take(Evidence.GHOST_CHAT_MAX_QUESTION_CHARS)
        val current = _uiState.value
        if (question.isBlank() || current.isTyping) return false

        val now = System.currentTimeMillis()
        val real = current.messages.filterNot { it.isNotice }
        val lastReal = real.lastOrNull()
        val startNew = forceNewVisit || VisitPolicy.shouldStartNew(lastReal?.timeMs, now, zone)
        val visitStart = if (startNew || lastReal == null) (current.pendingVisitStart ?: now) else lastReal.visitStart

        // Lab cards are not sent as history: they are local results, not the ghost's words. Only the
        // current visit is sent, last 20 messages (GDM-2.1, GDM-2.3).
        val history = if (startNew) emptyList() else
            real.filter { it.visitStart == visitStart && !it.labCard }.takeLast(CONTEXT_MESSAGES).map { it.turn }
        val userMsg = ChatMessage(ChatTurn(ChatTurn.ROLE_USER, question), timeMs = now, visitStart = visitStart)

        val waitMs = limiter.tryAcquire()
        if (waitMs > 0L) {
            val seconds = (waitMs + MS_PER_SECOND - 1) / MS_PER_SECOND
            val notice = ChatMessage(
                ChatTurn(ChatTurn.ROLE_GHOST, "Too many whispers, mortal. Wait $seconds s and ask again."),
                isNotice = true, visitStart = visitStart
            )
            _uiState.value = current.copy(messages = current.messages + notice)
            return false
        }

        _uiState.value = current.copy(messages = current.messages + userMsg, isTyping = true, pendingVisitStart = null)
        if (current.showPrivacyLine) dismissPrivacyLine()

        viewModelScope.launch {
            val entered = withContext(Dispatchers.IO) { memory.enterVisit(now, forceNew = startNew) }
            if (entered.startedNew) {
                forceNewVisit = false; scores = emptyMap(); followUpDone = false
                entered.previous?.let { prev -> launch(Dispatchers.IO) { summarise(prev) } }
            }
            withContext(Dispatchers.IO) { memory.addMessage(entered.visit.id, ChatTurn.ROLE_USER, question, emptyList(), now) }
            val first = history.isEmpty() && !followUpDone
            val reply = withContext(Dispatchers.IO) { answer(question, history, entered.visit, first) }
                .copy(visitStart = visitStart)
            if (!reply.isNotice) withContext(Dispatchers.IO) {
                memory.addMessage(entered.visit.id, ChatTurn.ROLE_GHOST, reply.turn.text, reply.traces.map { it.name }, reply.timeMs)
            }
            _uiState.value = _uiState.value.copy(
                messages = _uiState.value.messages + reply,
                isTyping = false,
                toolsRunning = false,
                cured = withContext(Dispatchers.IO) { memory.curedHabits() }
            )
        }
        return true
    }

    private suspend fun answer(question: String, history: List<ChatTurn>, visit: VisitEntity, firstOfVisit: Boolean): ChatMessage {
        val snapshots = repository.observeAll().first()
        // Same real age the pumpkin uses (the setting), not the age frozen on the newest record.
        val configuredAge = runCatching { context.dataStore.data.first()[CHRONOLOGICAL_AGE_KEY] }.getOrNull()
        val chronAge = configuredAge
            ?: snapshots.maxByOrNull { it.date }?.chronologicalAge
            ?: return ghost(client.chatCalibrating(0))
        val ctx = ToolContext(snapshots, chronAge, LocalDate.now(), lastNight = { lastNight() })
        val result = ctx.result
        if (result is AgeResult.Insufficient) return ghost(client.chatCalibrating(result.daysAvailable))
        result as AgeResult.Computed
        val registry = ToolRegistry(ctx)
        val remembers = _uiState.value.remembers

        if (client.hasWorker()) {
            // GDM-4: score old advice on the phone (not model calls), then send the memory block.
            if (remembers && firstOfVisit) { scores = followUps(registry); followUpDone = true }
            var block = memory.memoryBlock(remembers, visit.id, scores)
            if (block.isNotBlank() && firstOfVisit && scores.isNotEmpty()) {
                block += "\nThis is the first message of a new visit: open by checking in on the open advice above in one or two lines " +
                    "(praise first if it went well, otherwise a mischievous nudge, never shaming), then answer the question."
            }
            val sent = if (block.isBlank()) history
                else listOf(ChatTurn(ChatTurn.ROLE_USER, block), ChatTurn(ChatTurn.ROLE_GHOST, "Understood. I will use these notes.")) + history
            val loop = GhostToolLoop(
                transport = GhostToolTransport { c, d, m -> client.toolTurn(c, d, m) },
                registry = registry,
                onToolsRunning = { running -> _uiState.value = _uiState.value.copy(toolsRunning = running) }
            )
            when (val r = loop.run(sent, question)) {
                is LoopResult.Answer -> return ChatMessage(ChatTurn(ChatTurn.ROLE_GHOST, r.text), traces = r.traces)
                is LoopResult.Failed -> Unit
            }
        }
        // Offline or the Worker failed: a chip still works, run its tool here (GDT-4.4).
        LabChips.toolFor(question, LocalDate.now())?.let { (name, args) ->
            _uiState.value = _uiState.value.copy(toolsRunning = true)
            val t = registry.execute(name, args)
            return ChatMessage(ChatTurn(ChatTurn.ROLE_GHOST, LabChips.cardText(question, t)), traces = listOf(t), labCard = true)
        }
        return ghost(if (client.hasWorker()) client.chatLostSignal(result) else client.chatFallback(result))
    }

    /** GDM-4.1: for each active prescription older than 2 days, count the days the target was met. */
    private suspend fun followUps(registry: ToolRegistry): Map<Long, Adherence> {
        val today = LocalDate.now().toEpochDay()
        val out = HashMap<Long, Adherence>()
        for (p in memory.dueForFollowUp(LocalDate.now())) {
            val habit = ToolHabit.of(p.habit.trim().lowercase().replace(' ', '_')) ?: continue
            val target = TargetParser.numeric(p.target) ?: continue
            val sinceDays = (today - p.givenAtDay).toInt().coerceAtLeast(1)
            val args = JsonObject().apply { addProperty("habit", habit.id); addProperty("days", sinceDays) }
            val t = registry.execute("get_habit_history", args)
            val values = (t.result.getAsJsonArray("values") ?: JsonArray()).mapNotNull {
                runCatching { it.asJsonObject.get("value").asDouble }.getOrNull()
            }
            val window = sinceDays.coerceAtMost(MemoryConstants.WINDOW_DAYS)
            val met = Adherence.score(values.takeLast(window), target, higherIsBetter = !habit.lowerIsBetter).met
            val a = Adherence(met, window)
            out[p.id] = a
            val reviewed = PrescriptionRules.review(p, a)
            if (reviewed.status != p.status) memory.setStatus(reviewed)
        }
        return out
    }

    /** GDM-3: one text call per ended visit; falls back to the last 5 lines (kept for a later retry). */
    private suspend fun summarise(visit: VisitEntity) {
        val lines = memory.messages(visit.id)
        if (lines.isEmpty()) return
        val digest = try {
            if (!client.hasWorker() || !_uiState.value.remembers) null else {
                val transcript = lines.joinToString("\n") { (if (it.role == ChatTurn.ROLE_USER) "User: " else "Doctor: ") + it.text }
                val contents = GhostToolLoop.contents(emptyList(), SummaryParser.SYSTEM_PROMPT + "\n\nChat:\n" + transcript)
                val content = client.toolTurn(contents, ToolRegistry.declarations(), "NONE")
                content?.let { SummaryParser.parse(GhostToolLoop.textOf(it), LocalDate.now().toEpochDay()) }
            }
        } catch (_: Exception) { null }
        memory.finishVisit(visit, digest, LocalDate.now().toEpochDay())
    }

    private fun ghost(text: String) = ChatMessage(ChatTurn(ChatTurn.ROLE_GHOST, text))

    private fun com.watchage.data.chat.MessageEntity.toUi(visitStart: Long) =
        ChatMessage(ChatTurn(role, text), timeMs = createdAt, visitStart = visitStart)

    /** Last night for get_last_night: the demo night in demo mode, else the night reader. */
    private suspend fun lastNight(): NightResult? {
        val demo = context.dataStore.data.first()[DEMO_MODE_KEY] ?: false
        if (demo) return NightResult.Ok(DemoNight.spiky)
        if (nightReader.access() != NightReader.Access.GRANTED) return null
        return NightSpikeDetector.analyse(nightReader.lastNight())
    }

    private companion object {
        const val MS_PER_SECOND = 1000L
        const val CONTEXT_MESSAGES = 20
    }
}
