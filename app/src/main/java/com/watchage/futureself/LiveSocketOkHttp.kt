package com.watchage.futureself

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * The Live API WebSocket over OkHttp (spec future-self-call FS-5.2): the constrained endpoint with the
 * ephemeral token as `access_token`. Messages can arrive as text or binary frames; both are JSON.
 */
class OkHttpLiveConnector(base: OkHttpClient, private val token: String) : LiveConnector {
    private val log: (String) -> Unit = { runCatching { android.util.Log.i(LOG_TAG, it) } }
    // P1 fix 4 Dec (see LiveNet.kt): same resolver, IPv4 tried first and IPv6 kept as the fallback; each attempt logged. The connect
    // timeout stays the base client's 10 s: with the order fixed a broken family costs one attempt, and a slow valid link is kept.
    private val client = base.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .dns(LiveDns(log))
        // No EventListener: OkHttp's WebSocket replaces it with EventListener.NONE (seen 4 Dec: no attempt lines), so the open and
        // failure times are logged from the socket callbacks below instead.
        .build()

    companion object { const val LOG_TAG = "LiveNet" }

    override fun connect(listener: LiveSocketListener): LiveSocket {
        val url = LiveConstants.WS_URL + "?access_token=" + URLEncoder.encode(token, "UTF-8")
        var wrapper: LiveSocket? = null
        val t0 = System.nanoTime()
        val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                log("socket open after ${(System.nanoTime() - t0) / 1_000_000} ms (DNS, connect and TLS)")
                listener.onOpen(wrapper ?: wrap(webSocket).also { wrapper = it })
            }
            override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = listener.onMessage(bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { listener.onCloseCode(code); listener.onClosed(failed = code != 1000) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                log("socket failed after ${(System.nanoTime() - t0) / 1_000_000} ms: ${t.javaClass.simpleName}")
                listener.onCloseCode(response?.code ?: 0); listener.onClosed(failed = true)
            }
        })
        return wrapper ?: wrap(ws).also { wrapper = it }
    }

    private fun wrap(ws: WebSocket) = object : LiveSocket {
        override fun send(text: String): Boolean = ws.send(text)
        override fun close() { ws.close(1000, "bye") }
    }
}
