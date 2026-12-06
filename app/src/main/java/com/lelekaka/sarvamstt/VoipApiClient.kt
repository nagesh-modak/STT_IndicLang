package com.lelekaka.sarvamstt

import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class VoipApiClient(
    private val backendUrl: String = BuildConfig.VOIP_BACKEND_URL,
    private val demoKey: String = BuildConfig.VOIP_DEMO_KEY,
    private val client: OkHttpClient = defaultClient,
) {
    data class Session(
        val accessToken: String,
        val sessionId: String,
        val captionWebSocketUrl: String,
    )

    data class Caption(
        val speaker: String,
        val text: String,
        val isFinal: Boolean,
        val language: String?,
    )

    sealed interface SessionResult {
        data class Success(val session: Session) : SessionResult
        data class Failure(val message: String) : SessionResult
    }

    interface CaptionListener {
        fun onOpen()
        fun onCaption(caption: Caption)
        fun onFailure(message: String)
        fun onClosed()
    }

    val isConfigured: Boolean
        get() = backendUrl.startsWith("https://") &&
            demoKey.isNotBlank() &&
            !backendUrl.contains("PASTE_YOUR") &&
            !demoKey.contains("PASTE_YOUR")

    fun createSession(
        identity: String,
        languageCode: String,
        mode: String,
        onResult: (SessionResult) -> Unit,
    ): Call? {
        if (!isConfigured) {
            onResult(SessionResult.Failure("The captioned-call backend is not configured."))
            return null
        }

        val body = JSONObject()
            .put("identity", identity)
            .put("languageCode", languageCode)
            .put("mode", mode)
            .toString()
            .toRequestBody(JSON_MEDIA_TYPE)

        val request = Request.Builder()
            .url("${backendUrl.trimEnd('/')}/api/mobile-session")
            .header(DEMO_KEY_HEADER, demoKey)
            .post(body)
            .build()

        return client.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, exception: IOException) {
                    val message = if (call.isCanceled()) {
                        "Call setup was cancelled."
                    } else {
                        exception.message ?: "Could not reach the captioned-call backend."
                    }
                    onResult(SessionResult.Failure(message))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        val responseText = it.body?.string().orEmpty()
                        if (!it.isSuccessful) {
                            onResult(SessionResult.Failure(serverMessage(responseText, it.code)))
                            return
                        }

                        runCatching {
                            val json = JSONObject(responseText)
                            Session(
                                accessToken = json.getString("accessToken"),
                                sessionId = json.getString("sessionId"),
                                captionWebSocketUrl = json.getString("captionWebSocketUrl"),
                            )
                        }.fold(
                            onSuccess = { session -> onResult(SessionResult.Success(session)) },
                            onFailure = { error ->
                                onResult(
                                    SessionResult.Failure(
                                        error.message ?: "The backend response was invalid.",
                                    ),
                                )
                            },
                        )
                    }
                }
            })
        }
    }

    fun addParticipant(
        sessionId: String,
        phoneNumber: String,
        onResult: (Result<Unit>) -> Unit,
    ): Call? {
        val body = JSONObject()
            .put("sessionId", sessionId)
            .put("phoneNumber", phoneNumber)
            .toString()
            .toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url("${backendUrl.trimEnd('/')}/api/call-participant")
            .header(DEMO_KEY_HEADER, demoKey)
            .post(body)
            .build()
        return client.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, exception: IOException) {
                    onResult(Result.failure(exception))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (it.isSuccessful) onResult(Result.success(Unit))
                        else onResult(Result.failure(IOException(serverMessage(it.body?.string().orEmpty(), it.code))))
                    }
                }
            })
        }
    }

    fun openCaptionSocket(
        session: Session,
        listener: CaptionListener,
    ): WebSocket {
        val request = Request.Builder()
            .url(session.captionWebSocketUrl)
            .header(DEMO_KEY_HEADER, demoKey)
            .build()

        return client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                listener.onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val json = JSONObject(text)
                    when (json.optString("type")) {
                        "caption" -> Caption(
                            speaker = json.optString("speaker", "Caller"),
                            text = json.optString("text").trim(),
                            isFinal = json.optBoolean("isFinal"),
                            language = json.optString("language")
                                .trim()
                                .takeIf(String::isNotEmpty),
                        ).takeIf { it.text.isNotEmpty() }
                        "error" -> {
                            listener.onFailure(json.optString("message", "Captioning failed."))
                            null
                        }
                        else -> null
                    }
                }.onSuccess { caption ->
                    if (caption != null) listener.onCaption(caption)
                }.onFailure { error ->
                    listener.onFailure(error.message ?: "A caption update could not be read.")
                }
            }

            override fun onFailure(
                webSocket: WebSocket,
                throwable: Throwable,
                response: Response?,
            ) {
                listener.onFailure(
                    throwable.message ?: "The live-caption connection was interrupted.",
                )
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                listener.onClosed()
            }
        })
    }

    private fun serverMessage(body: String, statusCode: Int): String =
        runCatching { JSONObject(body).optString("error") }
            .getOrDefault("")
            .trim()
            .ifEmpty { "Captioned-call backend returned HTTP $statusCode." }

    companion object {
        private const val DEMO_KEY_HEADER = "X-Demo-Key"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }
}
