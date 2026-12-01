package com.watchage.requiem.v2

import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.watchage.core.night.RequiemV2
import com.watchage.core.night.ScoreUpdate
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

/**
 * The phone's side of the Worker's /music relay (spec heartbeat-requiem-v2 HRV2-1, HRV2-4).
 * Message shapes follow the Lyria RealTime docs (setup, clientContent.weightedPrompts, musicGenerationConfig,
 * playbackControl; server: setupComplete and serverContent.audioChunks). Not yet checked against the live service.
 */
class LyriaClient(base: OkHttpClient, private val url: String, private val token: String) {
    interface Listener {
        fun onReady()
        fun onAudio(pcm: ByteArray)
        fun onFailed()
    }

    private val http = base.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    private var ws: WebSocket? = null
    @Volatile private var closed = false

    fun connect(listener: Listener) {
        val req = Request.Builder().url(url).header("X-App-Token", token).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                send(JsonObject().apply { add("setup", JsonObject().apply { addProperty("model", RequiemV2.MODEL) }) })
            }
            override fun onMessage(webSocket: WebSocket, text: String) = handle(text, listener)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8(), listener)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (!closed) listener.onFailed() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (!closed) listener.onFailed() }
        })
    }

    private fun handle(text: String, l: Listener) {
        val o = try { JsonParser.parseString(text).asJsonObject } catch (_: Exception) { return }
        if (o.has("setupComplete")) l.onReady()
        val chunks = o.getAsJsonObject("serverContent")?.getAsJsonArray("audioChunks") ?: return
        for (c in chunks) {
            val data = (c as? JsonObject)?.get("data")?.takeIf { it.isJsonPrimitive }?.asString ?: continue
            l.onAudio(Base64.decode(data, Base64.DEFAULT))
        }
    }

    /** Every update carries the whole config (a partial one would reset the rest). */
    fun sendUpdate(u: ScoreUpdate) {
        send(JsonObject().apply {
            add("clientContent", JsonObject().apply {
                add("weightedPrompts", JsonArray().apply {
                    u.prompts.forEach { add(JsonObject().apply { addProperty("text", it.text); addProperty("weight", it.weight) }) }
                })
            })
        })
        send(JsonObject().apply {
            add("musicGenerationConfig", JsonObject().apply {
                addProperty("bpm", u.bpm); addProperty("density", u.density); addProperty("brightness", u.brightness)
            })
        })
    }

    fun play() = send(JsonObject().apply { addProperty("playbackControl", "PLAY") })

    private fun send(o: JsonObject) { ws?.send(o.toString()) }

    fun close() {
        closed = true
        runCatching { send(JsonObject().apply { addProperty("playbackControl", "STOP") }) }
        ws?.close(1000, "done"); ws = null
    }
}
