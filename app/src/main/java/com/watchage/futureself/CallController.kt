package com.watchage.futureself

enum class CallState { IDLE, PREPARING, CONNECTING, LIVE, ENDED }

/** What the controller drives. The ViewModel supplies the real one, tests supply a fake. */
interface CallBackend {
    /** Builds both futures (faces, loops, voice). The backend calls [CallController.onPrepared] when done. */
    fun prepare()
    /** Opens the one Live session. Called at most once per call. */
    fun openSession()
    /** Says the one opening line. Called at most once per call. */
    fun greet()
    /** Sends the context turn for a switch ("Now speaking: B ..."). */
    fun sendContext(to: Timeline)
    /** Starts the 400 ms crossfade; a speaking player fades out over the same time. */
    fun crossfade(from: Timeline, to: Timeline)
    fun closeSession()
    fun stopAudio()
    fun releasePlayers()
    fun showEndCard()
    fun pop()
}

/**
 * The single owner of a call (spec future-self-v2 FSV2-1). Idle -> Preparing -> Connecting -> Live ->
 * Ended. Fallback is a flag on Live: same session, same history. Not thread safe by itself: call it
 * from one thread (the main thread in the app).
 */
class CallController(private val backend: CallBackend, private val clock: () -> Long) {
    var state: CallState = CallState.IDLE; private set
    /** True once the call runs on the phone's own face (the same session and history). */
    var fallback: Boolean = false; private set
    var future: Timeline = Timeline.AS_IS; private set
    /** The one start time of the call (the single timer). 0 until Live. */
    var startedAtMs: Long = 0L; private set
    var greetings: Int = 0; private set
    var sessionsOpened: Int = 0; private set
    var endCardShown: Boolean = false; private set
    private var hungUp = false

    /** Only the first call from Idle does anything. */
    fun start(): Boolean {
        if (state != CallState.IDLE) return false
        state = CallState.PREPARING
        backend.prepare()
        return true
    }

    fun onPrepared() {
        if (state != CallState.PREPARING) return
        state = CallState.CONNECTING
        sessionsOpened++
        backend.openSession()
    }

    /** The socket said setupComplete. A resume after a drop comes here again and does nothing new. */
    fun onLive() {
        if (state != CallState.CONNECTING) return
        state = CallState.LIVE
        startedAtMs = clock()
        if (greetings == 0) { greetings++; backend.greet() }
    }

    fun elapsedMs(): Long = if (state == CallState.LIVE) clock() - startedAtMs else 0L

    /** Allowed at any time in Live, also mid-sentence. The same future twice does nothing. */
    fun switchTo(to: Timeline): Boolean {
        if (state != CallState.LIVE || to == future) return false
        val from = future
        future = to
        backend.crossfade(from, to)
        backend.sendContext(to)
        return true
    }

    /** The lab failed: keep the session and history, show the phone's own face. */
    fun enterFallback() { if (state == CallState.LIVE || state == CallState.CONNECTING) fallback = true }

    /** Stop audio, release players, show the end card, then leave. Idempotent. Never a black frame. */
    fun hangUp() {
        if (hungUp || state == CallState.IDLE) return
        hungUp = true
        state = CallState.ENDED
        backend.closeSession()
        backend.stopAudio()
        backend.releasePlayers()
        endCardShown = true
        backend.showEndCard()
        // The caller pops when the end card's Close is pressed, so [pop] is separate.
    }

    /** The end card's Close button. Only after the end card was shown. */
    fun close() { if (endCardShown) backend.pop() }
}
