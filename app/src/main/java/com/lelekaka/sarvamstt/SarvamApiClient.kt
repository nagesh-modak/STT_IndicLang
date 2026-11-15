package com.lelekaka.sarvamstt

import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class SarvamApiClient(
    private val apiKey: String = BuildConfig.SARVAM_API_KEY,
    private val client: OkHttpClient = defaultClient,
) {
    data class Transcription(
        val text: String,
        val detectedLanguageCode: String?,
        val requestId: String?,
    )

    sealed interface Result {
        data class Success(val transcription: Transcription) : Result
        data class Failure(val message: String) : Result
    }

    fun transcribe(
        audioFile: File,
        languageCode: String,
        mode: String,
        onResult: (Result) -> Unit,
    ): Call? {
        if (apiKey.isBlank() || apiKey.contains("PASTE_YOUR")) {
            onResult(Result.Failure("API key is missing."))
            return null
        }
        if (!audioFile.exists() || audioFile.length() <= WAV_HEADER_BYTES) {
            onResult(Result.Failure("The recording is empty."))
            return null
        }

        val requestBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                audioFile.name,
                audioFile.asRequestBody("audio/wav".toMediaType()),
            )
            .addFormDataPart("model", MODEL)
            .addFormDataPart("language_code", languageCode)
            .addFormDataPart("mode", mode)
            .build()

        val request = Request.Builder()
            .url(ENDPOINT)
            .header("api-subscription-key", apiKey)
            .header("Accept", "application/json")
            .post(requestBody)
            .build()

        return client.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, exception: IOException) {
                    val message = if (call.isCanceled()) {
                        "The request was cancelled."
                    } else {
                        exception.message ?: "Could not connect to Sarvam AI."
                    }
                    onResult(Result.Failure(message))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        val responseText = it.body?.string().orEmpty()
                        if (!it.isSuccessful) {
                            onResult(Result.Failure(apiErrorMessage(it.code, responseText)))
                            return
                        }

                        runCatching {
                            val json = JSONObject(responseText)
                            val transcript = json.optString("transcript").trim()
                            check(transcript.isNotEmpty()) { "Sarvam returned an empty transcript." }
                            Transcription(
                                text = transcript,
                                detectedLanguageCode = json.optNullableString("language_code"),
                                requestId = json.optNullableString("request_id"),
                            )
                        }.fold(
                            onSuccess = { transcription ->
                                onResult(Result.Success(transcription))
                            },
                            onFailure = { error ->
                                onResult(Result.Failure(error.message ?: "The response could not be read."))
                            },
                        )
                    }
                }
            })
        }
    }

    private fun apiErrorMessage(statusCode: Int, body: String): String {
        val serverMessage = runCatching {
            val json = JSONObject(body)
            when (val error = json.opt("error")) {
                is JSONObject -> error.optString("message")
                is String -> error
                else -> json.optString("message")
            }
        }.getOrDefault("").trim()

        val fallback = when (statusCode) {
            400 -> "Sarvam rejected the audio or request settings."
            403 -> "The Sarvam API key is missing, invalid, or not authorized."
            413 -> "The recording is too large. Keep it under 30 seconds."
            429 -> "The Sarvam rate limit was reached. Try again shortly."
            in 500..599 -> "Sarvam AI is temporarily unavailable."
            else -> "Sarvam returned HTTP $statusCode."
        }
        return serverMessage.ifEmpty { fallback }
    }

    private fun JSONObject.optNullableString(name: String): String? =
        optString(name).trim().takeIf { it.isNotEmpty() && it != "null" }

    companion object {
        private const val ENDPOINT = "https://api.sarvam.ai/speech-to-text"
        private const val MODEL = "saaras:v4"
        private const val WAV_HEADER_BYTES = 44L

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(45, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }
    }
}
