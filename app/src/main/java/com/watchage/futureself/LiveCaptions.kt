package com.watchage.futureself

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One spoken word and when it is heard, in ms on its source's playback clock (spec future-self-live-captions LC-1). */
data class CaptionWord(val text: String, val startMs: Long, val endMs: Long) {
    val endsSentence: Boolean get() = text.endsWith('.') || text.endsWith('?') || text.endsWith('!')
}

/** Word timing sources: TTS ranges, Whisper words aligned to the script, and an estimate when there is nothing else. */
object WordTimings {
    /** Pause after a comma and after a full stop in the estimate (LC-1.4). */
    const val COMMA_MS = 150L
    const val STOP_MS = 300L

    /** The script split into words with their character ranges. */
    fun tokens(text: String): List<Pair<String, IntRange>> {
        val out = ArrayList<Pair<String, IntRange>>()
        var i = 0
        while (i < text.length) {
            while (i < text.length && text[i].isWhitespace()) i++
            if (i >= text.length) break
            val s = i
            while (i < text.length && !text[i].isWhitespace()) i++
            out += text.substring(s, i) to (s until i)
        }
        return out
    }

    /**
     * Android TTS onRangeStart (LC-1.1): each call gives a character range and the audio frame where it starts.
     * Every script word takes the start of the first range that touches it; its end is the next word's start (the
     * last word ends at [durationMs]). Words no range touched are spread between their neighbours.
     */
    fun fromRanges(text: String, ranges: List<Triple<Int, Int, Long>>, durationMs: Long): List<CaptionWord> {
        val toks = tokens(text)
        if (toks.isEmpty()) return emptyList()
        val starts = LongArray(toks.size) { -1L }
        for ((s, e, ms) in ranges.sortedBy { it.third }) {
            for (k in toks.indices) {
                val r = toks[k].second
                if (starts[k] < 0 && s <= r.last && e > r.first) starts[k] = ms
            }
        }
        fillGaps(starts, durationMs)
        return toks.indices.map { k -> CaptionWord(toks[k].first, starts[k], if (k + 1 < toks.size) starts[k + 1] else max(durationMs, starts[k] + 1)) }
    }

    /** Unknown starts (-1) are spread evenly between the known neighbours; monotonic. */
    private fun fillGaps(starts: LongArray, durationMs: Long) {
        if (starts.all { it < 0 }) { for (k in starts.indices) starts[k] = durationMs * k / starts.size; return }
        var k = 0
        while (k < starts.size) {
            if (starts[k] >= 0) { k++; continue }
            val a = k - 1
            var b = k
            while (b < starts.size && starts[b] < 0) b++
            val from = if (a >= 0) starts[a] else 0L
            val to = if (b < starts.size) starts[b] else durationMs
            val n = b - a
            for (j in k until b) starts[j] = from + (to - from) * (j - a) / n
            k = b
        }
        for (j in 1 until starts.size) if (starts[j] < starts[j - 1]) starts[j] = starts[j - 1]
    }

    /** Rough syllables: groups of vowels, at least one. */
    fun syllables(word: String): Int {
        val w = word.lowercase().filter { it.isLetter() }
        if (w.isEmpty()) return 1
        var n = 0; var inVowel = false
        for (c in w) { val v = c in "aeiouy"; if (v && !inVowel) n++; inVowel = v }
        if (w.endsWith("e") && n > 1 && !w.endsWith("le")) n--
        return max(1, n)
    }

    /**
     * The estimate (LC-1.4): each word's share of [durationMs] follows its syllables, with pauses after commas and
     * full stops, then each start snaps to the nearest silence gap within 120 ms in [envelope] (one level per
     * [stepMs]) when there is one. Starts at [offsetMs]; the words fill the duration exactly.
     */
    fun estimate(text: String, durationMs: Long, offsetMs: Long = 0L, envelope: FloatArray? = null, stepMs: Long = 20L): List<CaptionWord> {
        val toks = tokens(text).map { it.first }
        if (toks.isEmpty() || durationMs <= 0) return emptyList()
        val pauses = toks.map { if (it.endsWith(',') || it.endsWith(';')) COMMA_MS else if (it.endsWith('.') || it.endsWith('?') || it.endsWith('!')) STOP_MS else 0L }
        val pauseTotal = pauses.dropLast(1).sum().coerceAtMost(durationMs / 3)
        val syl = toks.map { syllables(it).toDouble() }
        val speak = (durationMs - pauseTotal).toDouble()
        val total = syl.sum()
        val out = ArrayList<CaptionWord>(toks.size)
        var t = 0.0
        for (k in toks.indices) {
            val len = speak * syl[k] / total
            var s = t
            if (envelope != null && k > 0) s = snap(s, envelope, stepMs)
            val e = t + len
            out += CaptionWord(toks[k], offsetMs + s.toLong(), offsetMs + e.toLong())
            t = e + if (k < toks.size - 1) pauses[k] * (pauseTotal.toDouble() / max(1L, pauses.dropLast(1).sum())).coerceAtMost(1.0) else 0.0
        }
        // The last word ends exactly at the end of the clip.
        val last = out.last(); out[out.size - 1] = last.copy(endMs = offsetMs + durationMs)
        return out
    }

    /** The quietest point within 120 ms of [ms] when it is clearly a gap (below 30% of the local peak). */
    private fun snap(ms: Double, env: FloatArray, stepMs: Long): Double {
        val c = (ms / stepMs).toInt()
        val w = (120 / stepMs).toInt()
        val a = (c - w).coerceAtLeast(0); val b = (c + w).coerceAtMost(env.size - 1)
        if (a >= b) return ms
        var best = c.coerceIn(a, b); var peak = 0f
        for (i in a..b) { if (env[i] < env[best]) best = i; peak = max(peak, env[i]) }
        return if (env[best] < 0.3f * peak) best * stepMs.toDouble() + stepMs else ms
    }

    /** An RMS envelope of 16-bit PCM at one value per [stepMs]. */
    fun envelope(pcm: ShortArray, rate: Int, stepMs: Long = 20L): FloatArray {
        val n = (rate * stepMs / 1000).toInt().coerceAtLeast(1)
        return FloatArray((pcm.size + n - 1) / n) { i ->
            var s = 0.0; val a = i * n; val b = min(pcm.size, a + n)
            for (k in a until b) { val v = pcm[k] / 32768.0; s += v * v }
            kotlin.math.sqrt(s / max(1, b - a)).toFloat()
        }
    }

    /** Whisper's words (LC-1.2): the timings come from Whisper, the spelling from the script. */
    data class WhisperWord(val word: String, val startMs: Long, val endMs: Long)

    fun parseCaptionsJson(json: String): List<WhisperWord> = runCatching {
        val arr = com.google.gson.JsonParser.parseString(json).let { if (it.isJsonArray) it.asJsonArray else it.asJsonObject.getAsJsonArray("words") }
        arr.map { e -> val o = e.asJsonObject; WhisperWord(o.get("word").asString.trim(), o.get("start").asLong, o.get("end").asLong) }
    }.getOrDefault(emptyList())

    /**
     * Aligns the script's words to Whisper's by edit distance on letters only (dynamic programming). A script word
     * matched to a Whisper word takes its times; unmatched script words are spread between their neighbours.
     */
    fun align(script: String, whisper: List<WhisperWord>, durationMs: Long): List<CaptionWord> {
        val toks = tokens(script).map { it.first }
        if (toks.isEmpty()) return emptyList()
        if (whisper.isEmpty()) return estimate(script, durationMs)
        fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val a = toks.map(::norm); val b = whisper.map { norm(it.word) }
        val n = a.size; val m = b.size
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) d[i][0] = i
        for (j in 0..m) d[0][j] = j
        fun cost(x: String, y: String) = if (x == y) 0 else if (x.isNotEmpty() && y.isNotEmpty() && (x.startsWith(y) || y.startsWith(x) || lev(x, y) <= max(1, x.length / 3))) 1 else 2
        for (i in 1..n) for (j in 1..m) d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost(a[i - 1], b[j - 1]))
        val starts = LongArray(n) { -1L }; val ends = LongArray(n) { -1L }
        var i = n; var j = m
        while (i > 0 && j > 0) {
            val c = cost(a[i - 1], b[j - 1])
            when {
                d[i][j] == d[i - 1][j - 1] + c && c < 2 -> { starts[i - 1] = whisper[j - 1].startMs; ends[i - 1] = whisper[j - 1].endMs; i--; j-- }
                d[i][j] == d[i - 1][j] + 1 -> i--
                d[i][j] == d[i][j - 1] + 1 -> j--
                else -> { i--; j-- }
            }
        }
        fillGaps(starts, durationMs)
        return toks.indices.map { k -> CaptionWord(toks[k], starts[k], if (ends[k] > starts[k]) ends[k] else if (k + 1 < n) starts[k + 1] else durationMs) }
    }

    private fun lev(x: String, y: String): Int {
        val p = IntArray(y.length + 1) { it }
        for (i in 1..x.length) {
            var prev = p[0]; p[0] = i
            for (j in 1..y.length) { val t = p[j]; p[j] = minOf(p[j] + 1, p[j - 1] + 1, prev + if (x[i - 1] == y[j - 1]) 0 else 1); prev = t }
        }
        return p[y.length]
    }
}

/**
 * The words of one speaker on one playback clock (LC-2): binary search by position, a fresh line after a
 * sentence end or a pause over 1.2 s, and a 2 s fade after speech stops. No allocation per lookup.
 */
class CaptionTrack {
    private var words: Array<CaptionWord> = emptyArray()
    /** First word of each run (a sentence or a stretch without long pauses). */
    private var runStart: IntArray = IntArray(0)

    @Synchronized fun set(list: List<CaptionWord>) { words = list.toTypedArray(); index() }
    @Synchronized fun append(list: List<CaptionWord>) { words = (words.toList() + list).sortedBy { it.startMs }.toTypedArray(); index() }
    @Synchronized fun clear() { words = emptyArray(); runStart = IntArray(0) }
    @Synchronized fun all(): Array<CaptionWord> = words

    private fun index() {
        val r = IntArray(words.size)
        var cur = 0
        for (k in words.indices) {
            if (k > 0 && (words[k - 1].endsSentence || words[k].startMs - words[k - 1].endMs > CaptionWindow.PAUSE_BREAK_MS)) cur = k
            r[k] = cur
        }
        runStart = r
    }

    /** The last word whose start has been reached, or -1. */
    @Synchronized fun lastStarted(posMs: Long): Int {
        val w = words
        if (w.isEmpty() || posMs < w[0].startMs) return -1
        var lo = 0; var hi = w.size - 1
        while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (w[mid].startMs <= posMs) lo = mid else hi = mid - 1 }
        return lo
    }

    /** What shows at [posMs]: the run's first word up to the last started word, and the box alpha (fades 2 s after). */
    @Synchronized fun window(posMs: Long): CaptionWindow {
        val last = lastStarted(posMs)
        if (last < 0) return CaptionWindow.EMPTY
        val w = words[last]
        // A pause long enough clears the line even before the next word.
        if (posMs - w.endMs > CaptionWindow.PAUSE_BREAK_MS + CaptionWindow.HOLD_MS) return CaptionWindow.EMPTY
        val since = posMs - w.endMs - CaptionWindow.HOLD_MS
        val alpha = if (since <= 0) 1f else (1f - since / 300f).coerceIn(0f, 1f)
        return CaptionWindow(runStart[last], last, alpha)
    }

    @Synchronized fun word(i: Int): CaptionWord = words[i]
    /** The full sentence a run makes, for TalkBack once it ends. */
    @Synchronized fun runText(from: Int, to: Int): String = (from..to).joinToString(" ") { words[it].text }
    @Synchronized fun runEnded(to: Int, posMs: Long): Boolean = to >= 0 && words[to].endsSentence && posMs >= words[to].endMs
}

/** Words [from]..[to] of a track are on screen at [alpha]. */
data class CaptionWindow(val from: Int, val to: Int, val alpha: Float) {
    val empty: Boolean get() = to < 0 || alpha <= 0f
    companion object {
        val EMPTY = CaptionWindow(0, -1, 0f)
        const val PAUSE_BREAK_MS = 1200L
        /** Captions stay this long after speech stops, then fade (LC-2.4). */
        const val HOLD_MS = 2000L
        const val POP_MS = 80L
        const val ROLL_MS = 150L
    }
}

/**
 * Line breaking (LC-2.2): words are packed greedily into lines of at most [maxWidth]; a word wider than a line gets
 * its own line. Only the last two lines show; when a third starts, the top line rolls up and out.
 */
object CaptionLines {
    /** Line index of each word, for word widths [widths] (space width [space]). */
    fun breakLines(widths: FloatArray, space: Float, maxWidth: Float, out: IntArray): Int {
        var line = 0; var x = 0f
        for (k in widths.indices) {
            val w = widths[k]
            if (x > 0f && x + space + w > maxWidth) { line++; x = 0f }
            x += (if (x > 0f) space else 0f) + w
            out[k] = line
        }
        return if (widths.isEmpty()) 0 else line + 1
    }

    /** The first line still on screen when [lines] lines exist (two at most). */
    fun firstVisible(lines: Int): Int = (lines - 2).coerceAtLeast(0)

    /** 0..1 progress of the roll-up after a new line started at [lineStartMs]; 1 when done or with reduced motion. */
    fun roll(posMs: Long, lineStartMs: Long, still: Boolean): Float =
        if (still) 1f else ((posMs - lineStartMs).toFloat() / CaptionWindow.ROLL_MS).coerceIn(0f, 1f)

    /** A word's pop-in alpha (LC-2.1); 1 with reduced motion. */
    fun pop(posMs: Long, startMs: Long, still: Boolean): Float =
        if (still) 1f else ((posMs - startMs).toFloat() / CaptionWindow.POP_MS).coerceIn(0f, 1f)

    fun near(a: Long, b: Long, tol: Long) = abs(a - b) <= tol
}
