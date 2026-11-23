package com.lelekaka.sarvamstt

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class DeviceSpeechRecognizer(
    context: Context,
    private val listener: Listener,
) : RecognitionListener {
    interface Listener {
        fun onListeningStateChanged(listening: Boolean, onDevice: Boolean)
        fun onReady()
        fun onTextChanged(text: String)
        fun onError(message: String)
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val completedSegments = mutableListOf<String>()

    private var recognizer: SpeechRecognizer? = null
    private var languageCode: String = "unknown"
    private var active = false
    private var usingOnDeviceEngine = false
    private var standardFallbackAttempted = false
    private var allowStandardRecognizer = true

    fun start(languageCode: String, requireOnDevice: Boolean = false): Boolean {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "Device speech recognition must start on the main thread."
        }
        val hasOnDeviceRecognizer = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
        if (requireOnDevice && !hasOnDeviceRecognizer) {
            listener.onError(
                "On-device speech recognition is unavailable. Install an offline speech pack or use Android 12 or newer.",
            )
            return false
        }
        if (!hasOnDeviceRecognizer && !SpeechRecognizer.isRecognitionAvailable(appContext)) {
            listener.onError("No device speech-recognition service is installed.")
            return false
        }

        destroyRecognizer()
        this.languageCode = languageCode
        completedSegments.clear()
        standardFallbackAttempted = false
        allowStandardRecognizer = !requireOnDevice

        val onDeviceRecognizer = if (
            hasOnDeviceRecognizer
        ) {
            runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext) }.getOrNull()
        } else {
            null
        }

        usingOnDeviceEngine = onDeviceRecognizer != null
        if (requireOnDevice && onDeviceRecognizer == null) {
            listener.onError("The on-device speech recognizer could not start.")
            return false
        }
        recognizer = onDeviceRecognizer ?: runCatching {
            SpeechRecognizer.createSpeechRecognizer(appContext)
        }.getOrElse {
            listener.onError(it.message ?: "Device speech recognition could not start.")
            return false
        }

        recognizer?.setRecognitionListener(this)
        active = true
        listener.onListeningStateChanged(true, usingOnDeviceEngine)
        startSession()
        return true
    }

    fun stop() {
        if (!active) return
        active = false
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { recognizer?.stopListening() }
        listener.onListeningStateChanged(false, usingOnDeviceEngine)
    }

    fun cancel() {
        active = false
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { recognizer?.cancel() }
        listener.onListeningStateChanged(false, usingOnDeviceEngine)
    }

    fun destroy() {
        active = false
        mainHandler.removeCallbacksAndMessages(null)
        destroyRecognizer()
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun startSession() {
        if (!active) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, usingOnDeviceEngine)
            if (languageCode != "unknown") {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageCode)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageCode)
            }
        }
        runCatching { recognizer?.startListening(intent) }
            .onFailure {
                active = false
                listener.onListeningStateChanged(false, usingOnDeviceEngine)
                listener.onError(it.message ?: "Device speech recognition could not start.")
            }
    }

    private fun fallbackToStandardRecognizer() {
        standardFallbackAttempted = true
        active = false
        destroyRecognizer()

        recognizer = runCatching {
            SpeechRecognizer.createSpeechRecognizer(appContext)
        }.getOrElse {
            listener.onListeningStateChanged(false, usingOnDeviceEngine)
            listener.onError(it.message ?: "The device speech-recognition service is unavailable.")
            return
        }

        usingOnDeviceEngine = false
        recognizer?.setRecognitionListener(this)
        active = true
        listener.onListeningStateChanged(true, false)
        startSession()
    }

    private fun restart(delayMillis: Long = RESTART_DELAY_MS) {
        if (!active) return
        mainHandler.postDelayed({ startSession() }, delayMillis)
    }

    override fun onReadyForSpeech(params: Bundle?) {
        listener.onReady()
    }

    override fun onBeginningOfSpeech() = Unit

    override fun onRmsChanged(rmsdB: Float) = Unit

    override fun onBufferReceived(buffer: ByteArray?) = Unit

    override fun onEndOfSpeech() = Unit

    override fun onError(error: Int) {
        if (!active) return

        if (
            usingOnDeviceEngine &&
            allowStandardRecognizer &&
            !standardFallbackAttempted &&
            error in LANGUAGE_MODEL_ERRORS &&
            SpeechRecognizer.isRecognitionAvailable(appContext)
        ) {
            fallbackToStandardRecognizer()
            return
        }

        if (error in RECOVERABLE_ERRORS) {
            restart(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) BUSY_RETRY_MS else RESTART_DELAY_MS)
            return
        }

        active = false
        listener.onListeningStateChanged(false, usingOnDeviceEngine)
        listener.onError(errorMessage(error))
    }

    override fun onResults(results: Bundle?) {
        val text = results.bestText()
        if (!text.isNullOrBlank()) {
            completedSegments += text
            listener.onTextChanged(completedSegments.joinToString(" "))
        }
        restart()
    }

    override fun onPartialResults(partialResults: Bundle?) {
        val partial = partialResults.bestText().orEmpty().trim()
        val fullText = buildList {
            addAll(completedSegments)
            if (partial.isNotEmpty()) add(partial)
        }.joinToString(" ")
        if (fullText.isNotEmpty()) listener.onTextChanged(fullText)
    }

    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    private fun Bundle?.bestText(): String? =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "The microphone could not provide audio."
        SpeechRecognizer.ERROR_CLIENT -> "Device speech recognition was interrupted."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        -> "The device recognizer needs a network connection or an offline language pack."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The device speech recognizer is busy."
        SpeechRecognizer.ERROR_SERVER -> "The device speech-recognition service is unavailable."
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
            "The device speech-recognition service disconnected."
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
            "The device speech-recognition service is receiving too many requests. Try again shortly."
        ERROR_LANGUAGE_NOT_SUPPORTED_COMPAT ->
            "The selected language is not supported by this device recognizer."
        ERROR_LANGUAGE_UNAVAILABLE_COMPAT ->
            "The selected language pack is unavailable. Install it in Android settings or choose another language."
        else -> "Device speech recognition stopped (error $error)."
    }

    companion object {
        private const val RESTART_DELAY_MS = 250L
        private const val BUSY_RETRY_MS = 750L
        // These SpeechRecognizer error codes were named in API 31 but are safe to receive on all APIs.
        private const val ERROR_LANGUAGE_NOT_SUPPORTED_COMPAT = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE_COMPAT = 13
        private val RECOVERABLE_ERRORS = setOf(
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
        )
        private val LANGUAGE_MODEL_ERRORS = setOf(
            ERROR_LANGUAGE_NOT_SUPPORTED_COMPAT,
            ERROR_LANGUAGE_UNAVAILABLE_COMPAT,
        )
    }
}
