package com.lelekaka.sarvamstt

import android.util.Base64
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Authenticated bridge to the backend's Sarvam realtime WebSocket.
 * The Sarvam subscription key remains only on the backend.
 */
class LiveSarvamApiClient(
    private val backendUrl: String = BuildConfig.VOIP_BACKEND_URL,
    private val demoKey: String = BuildConfig.VOIP_DEMO_KEY,
    private val client: OkHttpClient = defaultClient,
) {
    interface Listener {
        fun onReady()
        fun onTranscript(text: String, isFinal: Boolean)
        fun onFailure(message: String)
        fun onClosed()
    }

    val isConfigured: Boolean
        get() = backendUrl.startsWith("https://") &&
            demoKey.isNotBlank() &&
            !backendUrl.contains("PASTE_YOUR") &&
            !demoKey.contains("PASTE_YOUR")

    fun open(
        languageCode: String,
        mode: String,
        listener: Listener,
    ): WebSocket? {
        if (!isConfigured) {
            listener.onFailure("Captions are not ready. Check your connection and try again.")
            return null
        }

        // OkHttp accepts an HTTPS URL here and upgrades it to a secure WebSocket.
        val url = backendUrl
            .trimEnd('/')
            .plus("/local-transcription")
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("languageCode", languageCode)
            .addQueryParameter("mode", mode)
            .build()

        return client.newWebSocket(
            Request.Builder()
                .url(url)
                .header(DEMO_KEY_HEADER, demoKey)
                .build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val json = JSONObject(text)
                        when (json.optString("type")) {
                            "ready" -> listener.onReady()
                            "partial", "final" -> json.optString("text")
                                .trim()
                                .takeIf(String::isNotEmpty)
                                ?.let { listener.onTranscript(it, json.optString("type") == "final") }
                            "error" -> listener.onFailure(
                                json.optString("message", "Live captions could not start."),
                            )
                        }
                    }.onFailure {
                        listener.onFailure("A live transcription update could not be read.")
                    }
                }

                override fun onFailure(
                    webSocket: WebSocket,
                    throwable: Throwable,
                    response: Response?,
                ) {
                    listener.onFailure(throwable.message ?: "Live captions could not connect.")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    listener.onClosed()
                }
            },
        )
    }

    fun sendAudio(webSocket: WebSocket, pcm16Audio: ByteArray): Boolean =
        webSocket.send(
            JSONObject()
                .put("event", "audio_input")
                .put("audio", Base64.encodeToString(pcm16Audio, Base64.NO_WRAP))
                .toString(),
        )

    companion object {
        private const val DEMO_KEY_HEADER = "X-Demo-Key"

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }
}
