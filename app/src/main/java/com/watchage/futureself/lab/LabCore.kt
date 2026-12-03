package com.watchage.futureself.lab

import java.io.File
import java.security.MessageDigest
import java.text.Normalizer

/** Every realistic-call number in one place (spec future-self-realistic FR-C). */
object LabConstants {
    /** A sentence slower than this is answered by candlelight instead (FR-C.6). */
    const val SENTENCE_FALLBACK_MS = 20_000L
    /** The user counts as done speaking after this much quiet (filler starts then). */
    const val END_OF_SPEECH_MS = 600L
    const val VOICE_SAMPLE_MIN_S = 30
    const val VOICE_SAMPLE_MAX_S = 60
    const val DRIVING_VIDEO_S = 10
    const val UPLOAD_TRIES = 3
    /** Spec future-self-reuse-recording RU-3.4: bump when the consent wording changes; every saved take is asked again. */
    const val CONSENT_VERSION = 1
    const val CANDLELIGHT = "The lab is asleep, so future you came by candlelight instead."
    const val LIKENESS = "AI-generated likeness of you. Not a prediction."
    /** FSV2-8.5: the lab's age estimate says under 18. */
    const val UNDER_18 = "The lab only ages grown-ups. This face looks under 18, so it stops here."
    const val BREWING = "Brewing future you\u2026"
    val TIMELINES = listOf("as_is", "fixed")
    val FILLERS = listOf("filler_remember", "filler_sigh", "filler_nod", "filler_ah")

    fun consentLine(name: String) =
        "I'm ${name.ifBlank { "me" }}, and I agree to Hauntspan cloning my voice for my own future-self calls."

    /** The voice script (30-60 s read aloud). Starts with the consent line (FR-C.1). */
    fun voiceScript(name: String) = listOf(
        consentLine(name),
        "The old house creaks when the wind comes off the hill, and the candles lean toward the window.",
        "I keep a lamp by the bed, a book I never finish, and a clock that ticks a little too loud.",
        "Some nights I sleep like a stone. Other nights I count the beams in the ceiling until morning.",
        "If you are listening from far away, I hope you kept walking, kept breathing, and kept laughing.",
        "Numbers are only shadows of habits. Six thousand steps, seven hours, one slow heartbeat at a time."
    )

    /** Prompts for the 10 s selfie video, with the second each one starts. */
    val VIDEO_PROMPTS = listOf(0 to "Nod slowly", 2 to "Look left", 4 to "Look right", 6 to "Smile", 8 to "Say anything")
}

/** Sentence splitting, the same rules as lab-server/cache.py: never loses or reorders text. */
object LabSentences {
    private val END = Regex("""([.!?\u2026]+["'\u201d\u2019)\]]*)(\s+)""")
    private val ABBREV = setOf("mr.", "mrs.", "ms.", "dr.", "st.", "vs.", "e.g.", "i.e.", "etc.", "approx.", "no.")

    /** Whitespace runs to one space, no space at either end. Nothing else is touched. */
    fun collapse(text: String): String = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    fun split(text: String): List<String> {
        val t = collapse(text)
        if (t.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var start = 0
        for (m in END.findAll(t)) {
            val end = m.groups[1]!!.range.last + 1
            val piece = t.substring(start, end)
            if (piece.substringAfterLast(' ').lowercase() in ABBREV) continue
            // [t] is collapsed and [start] sits after a space, so the piece has no outer spaces to trim.
            if (piece.isNotEmpty()) out += piece
            start = m.range.last + 1
        }
        val rest = t.substring(start)
        if (rest.isNotEmpty()) out += rest
        return out
    }
}

/** The lab's cache key, the same as lab-server/cache.py clip_key: sha256 of session, timeline, text. */
object ClipKey {
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFC).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    fun of(session: String, timeline: String, text: String): String {
        val raw = listOf(session, timeline, normalize(text)).joinToString("\u001f").toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }.take(32)
    }
}

/** One thing the player can show. */
sealed interface Clip {
    val url: String
    data class Idle(override val url: String) : Clip
    data class Filler(override val url: String) : Clip
    /** Task 11: a silent "thinking" clip (face and idle only), played after the fillers while the answer is still being made. */
    data class Think(override val url: String) : Clip
    data class Answer(val index: Int, override val url: String) : Clip
}

/**
 * The call's playlist (FR-C.3), as plain logic so the order is testable. The idle loop plays while
 * listening; the moment the user stops speaking a filler plays; each answer clip queues in sentence
 * order as it arrives (gapless); when the answer is complete and played, back to idle.
 */
class PlaybackPlanner(private var idle: Clip.Idle, private var fillers: List<Clip.Filler>, private var thinks: List<Clip.Think> = emptyList()) {
    private val queue = ArrayDeque<Clip>()
    private val arrived = sortedMapOf<Int, Clip.Answer>()
    private var nextIndex = 0
    private var fillerTurn = 0
    private var thinkTurn = 0
    private var thinksThisTurn = 0
    private var answering = false
    private var answerDone = false
    var current: Clip = idle
        private set

    /** What is queued after [current], in order. */
    val upcoming: List<Clip> get() = queue.toList()

    /** A new timeline: its idle loop and fillers. */
    fun setIdle(clip: Clip.Idle, newFillers: List<Clip.Filler> = fillers, newThinks: List<Clip.Think> = thinks) { idle = clip; fillers = newFillers; thinks = newThinks; if (current is Clip.Idle) current = clip }

    /** True when [url] is one of this future's thinking clips (the player cuts away from it as soon as an answer is ready). */
    fun isThink(url: String?): Boolean = url != null && thinks.any { it.url == url }

    val isAnswering: Boolean get() = answering

    /** An answer clip is playing, queued or waiting for its turn in order (spec lab-call-no-answer NA-3). */
    val hasAnswerClip: Boolean get() = current is Clip.Answer || queue.any { it is Clip.Answer } || arrived.isNotEmpty()

    /** The user stopped speaking: a filler right away (returns it so the player can cut to it). At most
     *  [MAX_FILLERS] fillers play until an answer clip plays (spec lab-call-stuck-filler LS-5: never a filler loop). */
    fun userStopped(): Clip? {
        if (answering) return null
        answering = true; answerDone = false; nextIndex = 0; arrived.clear(); queue.clear(); thinksThisTurn = 0
        return nextFiller()
    }

    /** Fillers played since the last answer clip. */
    var fillersSinceAnswer = 0
        private set

    /**
     * A new answer starts while the previous one is still playing (a waiting or cutting-in reply, fix 3 Dec): the clip on screen
     * plays to its end, the older answer's clips not yet shown are dropped, and the new answer's sentences queue from index 0.
     * Before this, the new answer's clips waited for indexes the old answer had used and never played.
     */
    fun nextAnswer() {
        queue.clear(); arrived.clear(); nextIndex = 0; answering = true; answerDone = false; thinksThisTurn = 0
    }

    /** After an error state the next question may have its filler again. */
    fun resetFillers() { fillersSinceAnswer = 0 }

    private fun nextFiller(): Clip? {
        if (fillersSinceAnswer >= MAX_FILLERS) return null
        val f = fillers.getOrNull(fillerTurn++ % fillers.size.coerceAtLeast(1)) ?: return null
        fillersSinceAnswer++
        current = f
        return f
    }

    /** Task 11: after the fillers (never instead of them, and the filler limit stays) up to [MAX_THINKS] silent clips per turn. */
    private fun nextThink(): Clip? {
        if (thinksThisTurn >= MAX_THINKS) return null
        val t = thinks.getOrNull(thinkTurn++ % thinks.size.coerceAtLeast(1)) ?: return null
        thinksThisTurn++
        current = t
        return t
    }

    /** An answer clip arrived; queued only in sentence order. */
    fun answer(index: Int, url: String) {
        if (!answering) return
        arrived[index] = Clip.Answer(index, url)
        while (arrived.containsKey(nextIndex)) { queue.addLast(arrived.remove(nextIndex)!!); nextIndex++ }
        if (current is Clip.Idle || current is Clip.Think) advance()
    }

    /** No more sentences for this turn. */
    fun answerComplete() { answerDone = true; if (current is Clip.Idle && queue.isEmpty()) answering = false }

    /** The current clip finished: returns what to play next (idle loops). */
    fun ended(): Clip = advance()

    /** A prerendered chip answer: plays at once, no filler (FR-C.4). Returns the first clip. */
    fun playNow(clips: List<String>): Clip? {
        if (clips.isEmpty()) return null
        queue.clear(); arrived.clear()
        answering = true; answerDone = true; nextIndex = clips.size
        clips.drop(1).forEachIndexed { i, u -> queue.addLast(Clip.Answer(i + 1, u)) }
        current = Clip.Answer(0, clips[0])
        fillersSinceAnswer = 0
        return current
    }

    /** Drop the turn (barge-in or fallback) and go back to idle. */
    fun cancel(): Clip { queue.clear(); arrived.clear(); answering = false; current = idle; return idle }

    private fun advance(): Clip {
        val was = current
        current = queue.removeFirstOrNull() ?: run {
            if (answerDone) answering = false
            // Still waiting after the first filler: one more (LS-5), then the idle loop. Never a third.
            if (answering && was is Clip.Filler) nextFiller()?.let { return it }
            if (answering && !answerDone && (was is Clip.Filler || was is Clip.Think)) nextThink()?.let { return it }
            idle
        }
        if (current is Clip.Answer) fillersSinceAnswer = 0
        return current
    }

    companion object { const val MAX_FILLERS = 2; const val MAX_THINKS = 3 }
}

/** When a turn is answered by candlelight instead of the lab (FR-C.6). */
object FallbackPolicy {
    enum class Mode { LAB, CANDLELIGHT }

    fun atStart(labHealthy: Boolean, setupDone: Boolean): Mode =
        if (labHealthy && setupDone) Mode.LAB else Mode.CANDLELIGHT

    /** During a turn: no first sentence after the limit means candlelight for this turn. */
    fun forTurn(start: Mode, waitedMs: Long, firstClipArrived: Boolean): Mode = when {
        start == Mode.CANDLELIGHT -> Mode.CANDLELIGHT
        !firstClipArrived && waitedMs > LabConstants.SENTENCE_FALLBACK_MS -> Mode.CANDLELIGHT
        else -> Mode.LAB
    }
}

/** Runs [block] up to [tries] times with a growing pause; the last failure is rethrown. */
suspend fun <T> retrying(tries: Int = LabConstants.UPLOAD_TRIES, pauseMs: (Int) -> Long = { 1000L * it * it }, sleep: suspend (Long) -> Unit, block: suspend (attempt: Int) -> T): T {
    var last: Throwable? = null
    for (attempt in 1..tries) {
        try { return block(attempt) } catch (e: Exception) { last = e; if (attempt < tries) sleep(pauseMs(attempt)) }
    }
    throw last ?: IllegalStateException("no attempts")
}

/** Rendered clips on the phone, by the lab's cache key (FR-C.4). Plain files, wiped on delete. */
class LabClipCache(private val dir: File) {
    init { dir.mkdirs() }
    fun file(key: String): File = File(dir, "$key.mp4")
    fun get(key: String): File? = file(key).takeIf { it.isFile && it.length() > 0 }
    fun put(key: String, bytes: ByteArray): File = file(key).also { it.writeBytes(bytes) }
    fun keyFor(session: String, timeline: String, text: String) = ClipKey.of(session, timeline, text)
    fun clear(): Boolean = dir.deleteRecursively().also { dir.mkdirs() }
}
