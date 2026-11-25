package com.lelekaka.sarvamstt

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.lelekaka.sarvamstt.databinding.ActivityMainBinding
import okhttp3.Call
import okhttp3.WebSocket
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val recorder = WavRecorder()
    private val apiClient = SarvamApiClient()
    private val voipApiClient = VoipApiClient()
    private val liveSarvamApiClient = LiveSarvamApiClient()
    private val liveAudioRecorder = LiveAudioRecorder()
    private val recordingExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hasSarvamKey: Boolean
        get() = liveSarvamApiClient.isConfigured

    private val deviceSpeechRecognizerDelegate = lazy {
        DeviceSpeechRecognizer(this, object : DeviceSpeechRecognizer.Listener {
            override fun onListeningStateChanged(listening: Boolean, onDevice: Boolean) {
                isDeviceListening = listening
                freeRecognizerIsOnDevice = onDevice
                binding.progressBar.isIndeterminate = listening || isVoipConnecting
                if (!listening && !isVoipBusy()) binding.progressBar.progress = 0
                updateControls()
            }

            override fun onReady() {
                binding.statusText.setText(
                    when (deviceCaptureMode) {
                        DeviceCaptureMode.SPEAKERPHONE ->
                            R.string.listening_speakerphone_on_device
                        DeviceCaptureMode.VOIP_FALLBACK ->
                            R.string.listening_call_fallback_on_device
                        DeviceCaptureMode.LOCAL -> if (freeRecognizerIsOnDevice) {
                            R.string.listening_free_on_device
                        } else {
                            R.string.listening_free_device_service
                        }
                        DeviceCaptureMode.NONE -> R.string.ready
                    },
                )
            }

            override fun onTextChanged(text: String) {
                when (deviceCaptureMode) {
                    DeviceCaptureMode.LOCAL -> binding.transcriptText.text = text
                    DeviceCaptureMode.SPEAKERPHONE,
                    DeviceCaptureMode.VOIP_FALLBACK,
                    -> renderDeviceCallerCaption(text)
                    DeviceCaptureMode.NONE -> Unit
                }
                updateControls()
            }

            override fun onError(message: String) {
                val failedMode = deviceCaptureMode
                deviceCaptureMode = DeviceCaptureMode.NONE
                isDeviceListening = false
                binding.progressBar.isIndeterminate = isVoipConnecting
                binding.statusText.text = getString(
                    if (failedMode == DeviceCaptureMode.LOCAL) {
                        R.string.free_transcription_failed
                    } else {
                        R.string.device_call_fallback_failed
                    },
                    message,
                )
                updateControls()
            }
        })
    }
    private val deviceSpeechRecognizer by deviceSpeechRecognizerDelegate

    private val twilioCallManager by lazy {
        TwilioCallManager(this, object : TwilioCallManager.Listener {
            override fun onRinging() = onMain {
                binding.statusText.setText(R.string.call_ringing)
            }

            override fun onConnected() = onMain {
                isVoipConnecting = false
                isVoipActive = true
                binding.progressBar.isIndeterminate = false
                binding.statusText.setText(R.string.call_connected)
                if (pendingVoipDeviceFallback) {
                    startVoipDeviceFallback()
                } else {
                    updateControls()
                }
            }

            override fun onReconnecting() = onMain {
                binding.statusText.setText(R.string.call_reconnecting)
            }

            override fun onReconnected() = onMain {
                binding.statusText.setText(R.string.call_connected)
            }

            override fun onDisconnected(message: String?) = onMain {
                val endedByUser = callEndedByUser
                clearVoipResources(disconnectCall = false)
                binding.statusText.text = if (endedByUser || message.isNullOrBlank()) {
                    getString(R.string.call_ended)
                } else {
                    getString(R.string.call_failed, message)
                }
                callEndedByUser = false
                updateControls()
            }

            override fun onFailure(message: String) = onMain {
                clearVoipResources(disconnectCall = false)
                binding.statusText.text = getString(R.string.call_failed, message)
                updateControls()
            }
        })
    }

    private var currentRecording: File? = null
    private var activeApiCall: Call? = null
    private var activeVoipRequest: Call? = null
    private var captionSocket: WebSocket? = null
    private var liveSarvamSocket: WebSocket? = null
    private var isSarvamRecording = false
    private var isDeviceListening = false
    private var freeRecognizerIsOnDevice = false
    private var deviceCaptureMode = DeviceCaptureMode.NONE
    private var deviceCaptionPrefix = ""
    private var pendingVoipDeviceFallback = false
    private var pendingVoipFallbackReason = ""
    private var isUploading = false
    private var isVoipConnecting = false
    private var isVoipActive = false
    private var callEndedByUser = false
    private var isActivityDestroyed = false
    private var transcribeAfterStop = false
    private var recordingStartedAt = 0L
    private var pendingMicrophoneAction = PendingMicrophoneAction.NONE
    private var selectedLocalEngine = LocalTranscriptionEngine.DEVICE
    private var isResettingEngineSelection = false
    private val finalizedCaptionLines = mutableListOf<String>()
    private val partialCaptions = linkedMapOf<String, String>()
    private val liveSarvamFinalizedLines = mutableListOf<String>()
    private var liveSarvamPartial = ""

    private val microphonePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingMicrophoneAction
        pendingMicrophoneAction = PendingMicrophoneAction.NONE
        if (granted) {
            when (action) {
                PendingMicrophoneAction.CALL -> startCaptionedCall()
                PendingMicrophoneAction.TRANSCRIPTION -> startTranscription()
                PendingMicrophoneAction.SPEAKERPHONE -> startSpeakerphoneTranscription()
                PendingMicrophoneAction.NONE -> Unit
            }
        } else {
            binding.statusText.setText(R.string.permission_denied)
            Toast.makeText(this, R.string.microphone_permission_required, Toast.LENGTH_LONG).show()
        }
    }

    private val recordingTimer = object : Runnable {
        override fun run() {
            if (!isSarvamRecording) return
            val elapsedSeconds = ((System.currentTimeMillis() - recordingStartedAt) / 1_000L)
                .toInt()
                .coerceAtMost(MAX_RECORDING_SECONDS)
            binding.statusText.text = getString(R.string.recording_time, elapsedSeconds)
            binding.progressBar.progress = elapsedSeconds

            if (elapsedSeconds >= MAX_RECORDING_SECONDS) {
                stopSarvamRecording(andTranscribe = true)
            } else {
                mainHandler.postDelayed(this, TIMER_INTERVAL_MS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        configureSpinners()
        configureActions()
        configureEngineStatus()
        updateControls()
    }

    private fun configureSpinners() {
        binding.languageSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            LanguageOption.supported,
        )
        binding.transcriptionEngineSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            LocalTranscriptionEngine.entries,
        )
        binding.transcriptionEngineSpinner.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>,
                    view: View?,
                    position: Int,
                    id: Long,
                ) {
                    if (isResettingEngineSelection) return
                    val engine = LocalTranscriptionEngine.entries[position]
                    if (engine.usesSarvamApi && !hasSarvamKey) {
                        binding.statusText.setText(R.string.sarvam_engine_not_configured)
                        Toast.makeText(
                            this@MainActivity,
                            R.string.sarvam_engine_not_configured,
                            Toast.LENGTH_LONG,
                        ).show()
                        isResettingEngineSelection = true
                        binding.transcriptionEngineSpinner.setSelection(
                            LocalTranscriptionEngine.DEVICE.ordinal,
                        )
                        isResettingEngineSelection = false
                        return
                    }
                    selectedLocalEngine = engine
                    configureEngineStatus()
                    updateControls()
                }

                override fun onNothingSelected(parent: AdapterView<*>) = Unit
            }
        binding.modeSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            OutputMode.supported,
        )
    }

    private fun configureActions() {
        binding.recordButton.setOnClickListener {
            when {
                isUploading || isVoipConnecting || isVoipActive -> Unit
                isSarvamRecording -> stopSarvamRecording(andTranscribe = true)
                isDeviceListening -> stopDeviceTranscription()
                hasMicrophonePermission() -> startTranscription()
                else -> requestMicrophone(PendingMicrophoneAction.TRANSCRIPTION)
            }
        }
        binding.cancelButton.setOnClickListener {
            when {
                isDeviceListening -> cancelDeviceTranscription()
                isSarvamRecording -> stopSarvamRecording(andTranscribe = false)
            }
        }
        binding.callButton.setOnClickListener {
            when {
                isVoipConnecting || isVoipActive -> endCaptionedCall()
                hasMicrophonePermission() -> startCaptionedCall()
                else -> requestMicrophone(PendingMicrophoneAction.CALL)
            }
        }
        binding.speakerphoneButton.setOnClickListener {
            when (deviceCaptureMode) {
                DeviceCaptureMode.SPEAKERPHONE,
                DeviceCaptureMode.VOIP_FALLBACK,
                -> stopDeviceTranscription()
                else -> when {
                    isUploading || isSarvamRecording || isDeviceListening || isVoipBusy() -> Unit
                    hasMicrophonePermission() -> startSpeakerphoneTranscription()
                    else -> requestMicrophone(PendingMicrophoneAction.SPEAKERPHONE)
                }
            }
        }
        binding.copyButton.setOnClickListener { copyTranscript() }
        binding.shareButton.setOnClickListener { shareTranscript() }
        binding.clearButton.setOnClickListener {
            finalizedCaptionLines.clear()
            partialCaptions.clear()
            binding.transcriptText.setText(R.string.transcript_hint)
            binding.statusText.setText(R.string.ready)
            updateControls()
        }
    }

    private fun requestMicrophone(action: PendingMicrophoneAction) {
        pendingMicrophoneAction = action
        microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun configureEngineStatus() {
        val isSarvamSelected = selectedLocalEngine.usesSarvamApi
        binding.engineStatusText.setText(
            when {
                voipApiClient.isConfigured && isSarvamSelected -> R.string.engine_sarvam_and_voip
                voipApiClient.isConfigured -> R.string.engine_voip_sarvam
                isSarvamSelected -> R.string.engine_sarvam
                else -> R.string.engine_free
            },
        )
        binding.freeModeNote.isVisible = true
        binding.freeModeNote.setText(
            when {
                isSarvamSelected -> R.string.sarvam_engine_note
                !hasSarvamKey && voipApiClient.isConfigured -> R.string.free_mode_with_voip_note
                !hasSarvamKey -> R.string.free_mode_note
                else -> R.string.device_engine_note
            },
        )
        if (!hasSarvamKey) binding.modeSpinner.setSelection(0)
    }

    private fun startTranscription() {
        when (selectedLocalEngine) {
            LocalTranscriptionEngine.DEVICE -> startDeviceTranscription()
            LocalTranscriptionEngine.SARVAM -> {
                if (hasSarvamKey) {
                    startSarvamRecording()
                } else {
                    binding.statusText.setText(R.string.sarvam_engine_not_configured)
                }
            }
        }
    }

    private fun startDeviceTranscription() {
        if (isDeviceListening || isSarvamRecording || isUploading || isVoipBusy()) return
        val language = binding.languageSpinner.selectedItem as LanguageOption
        deviceCaptureMode = DeviceCaptureMode.LOCAL
        deviceCaptionPrefix = ""
        binding.transcriptText.text = ""
        binding.statusText.setText(R.string.starting_free_transcription)
        if (!deviceSpeechRecognizer.start(language.deviceCode)) {
            deviceCaptureMode = DeviceCaptureMode.NONE
            binding.transcriptText.setText(R.string.transcript_hint)
            updateControls()
        }
    }

    private fun startSpeakerphoneTranscription() {
        if (isDeviceListening || isSarvamRecording || isUploading || isVoipBusy()) return
        val language = binding.languageSpinner.selectedItem as LanguageOption
        deviceCaptureMode = DeviceCaptureMode.SPEAKERPHONE
        deviceCaptionPrefix = ""
        binding.transcriptText.text = ""
        binding.statusText.setText(R.string.starting_speakerphone_captions)
        if (!deviceSpeechRecognizer.start(language.deviceCode, requireOnDevice = true)) {
            deviceCaptureMode = DeviceCaptureMode.NONE
            updateControls()
        }
    }

    private fun startVoipDeviceFallback(reason: String = pendingVoipFallbackReason) {
        if (!isVoipActive || isDeviceListening) return
        pendingVoipDeviceFallback = false
        pendingVoipFallbackReason = ""
        val language = binding.languageSpinner.selectedItem as LanguageOption
        deviceCaptureMode = DeviceCaptureMode.VOIP_FALLBACK
        deviceCaptionPrefix = transcriptOrNull().orEmpty()
        binding.statusText.text = getString(R.string.starting_call_device_fallback, reason)
        Toast.makeText(this, R.string.call_fallback_speakerphone_instruction, Toast.LENGTH_LONG).show()
        if (!deviceSpeechRecognizer.start(language.deviceCode, requireOnDevice = true)) {
            deviceCaptureMode = DeviceCaptureMode.NONE
            updateControls()
        }
    }

    private fun renderDeviceCallerCaption(text: String) {
        val deviceLine = getString(R.string.caller_device_caption, text)
        binding.transcriptText.text = listOf(deviceCaptionPrefix, deviceLine)
            .filter(String::isNotBlank)
            .joinToString("\n")
    }

    private fun stopDeviceTranscription() {
        if (!isDeviceListening) return
        val stoppedMode = deviceCaptureMode
        deviceSpeechRecognizer.stop()
        deviceCaptureMode = DeviceCaptureMode.NONE
        binding.statusText.setText(
            when (stoppedMode) {
                DeviceCaptureMode.SPEAKERPHONE -> R.string.speakerphone_captions_stopped
                DeviceCaptureMode.VOIP_FALLBACK -> R.string.call_device_fallback_stopped
                else -> if (transcriptOrNull() == null) {
                    R.string.no_speech_detected
                } else {
                    R.string.free_transcription_complete
                }
            },
        )
        updateControls()
    }

    private fun cancelDeviceTranscription() {
        deviceSpeechRecognizer.cancel()
        deviceCaptureMode = DeviceCaptureMode.NONE
        binding.statusText.setText(R.string.transcription_cancelled)
        updateControls()
    }

    private fun startSarvamRecording() {
        if (isSarvamRecording || isDeviceListening || isUploading || isVoipBusy()) return

        val language = binding.languageSpinner.selectedItem as LanguageOption
        val mode = binding.modeSpinner.selectedItem as OutputMode
        liveSarvamFinalizedLines.clear()
        liveSarvamPartial = ""
        binding.transcriptText.text = ""
        isSarvamRecording = true
        binding.progressBar.isIndeterminate = true
        binding.statusText.setText(R.string.starting_sarvam_live_transcription)
        updateControls()

        liveSarvamSocket = liveSarvamApiClient.open(
            languageCode = language.code,
            mode = mode.apiValue,
            listener = object : LiveSarvamApiClient.Listener {
                override fun onReady() = onMain {
                    if (!isSarvamRecording) return@onMain
                    binding.statusText.setText(R.string.listening_sarvam_live)
                    recordingExecutor.execute {
                        val result = runCatching {
                            liveAudioRecorder.capture { audio ->
                                liveSarvamSocket?.let { socket ->
                                    liveSarvamApiClient.sendAudio(socket, audio)
                                }
                            }
                        }
                        onMain {
                            if (result.isFailure && isSarvamRecording) {
                                stopSarvamLiveWithError(
                                    result.exceptionOrNull()?.message
                                        ?: "The microphone connection was lost.",
                                )
                            }
                        }
                    }
                }

                override fun onTranscript(text: String, isFinal: Boolean) = onMain {
                    if (!isSarvamRecording) return@onMain
                    if (isFinal) {
                        liveSarvamFinalizedLines += text
                        liveSarvamPartial = ""
                    } else {
                        liveSarvamPartial = text
                    }
                    binding.transcriptText.text = (liveSarvamFinalizedLines + liveSarvamPartial)
                        .filter(String::isNotBlank)
                        .joinToString("\n")
                    updateControls()
                }

                override fun onFailure(message: String) = onMain {
                    if (isSarvamRecording) stopSarvamLiveWithError(message)
                }

                override fun onClosed() = onMain {
                    if (!isSarvamRecording) return@onMain
                    isSarvamRecording = false
                    liveAudioRecorder.stop()
                    liveSarvamSocket = null
                    binding.progressBar.isIndeterminate = false
                    binding.statusText.setText(R.string.sarvam_live_transcription_complete)
                    updateControls()
                }
            },
        )
    }

    private fun stopSarvamRecording(andTranscribe: Boolean) {
        if (!isSarvamRecording) return
        isSarvamRecording = false
        liveAudioRecorder.stop()
        liveSarvamSocket?.close(1000, "Local transcription stopped")
        liveSarvamSocket = null
        binding.progressBar.isIndeterminate = false
        binding.statusText.setText(
            if (andTranscribe) {
                R.string.sarvam_live_transcription_stopped
            } else {
                R.string.transcription_cancelled
            },
        )
        updateControls()
    }

    private fun stopSarvamLiveWithError(message: String) {
        isSarvamRecording = false
        liveAudioRecorder.stop()
        liveSarvamSocket?.cancel()
        liveSarvamSocket = null
        binding.progressBar.isIndeterminate = false
        binding.statusText.text = getString(R.string.transcription_failed, message)
        updateControls()
    }

    private fun uploadRecording(audioFile: File) {
        isUploading = true
        binding.statusText.setText(R.string.processing)
        binding.progressBar.isIndeterminate = true
        updateControls()

        val language = binding.languageSpinner.selectedItem as LanguageOption
        val mode = binding.modeSpinner.selectedItem as OutputMode
        activeApiCall = apiClient.transcribe(
            audioFile = audioFile,
            languageCode = language.code,
            mode = mode.apiValue,
        ) { result ->
            mainHandler.post {
                if (isActivityDestroyed) {
                    audioFile.delete()
                    return@post
                }
                activeApiCall = null
                isUploading = false
                binding.progressBar.isIndeterminate = false
                binding.progressBar.progress = 0
                audioFile.delete()

                when (result) {
                    is SarvamApiClient.Result.Success -> {
                        binding.transcriptText.text = result.transcription.text
                        val detectedLanguage = result.transcription.detectedLanguageCode
                        binding.statusText.text = if (detectedLanguage == null) {
                            getString(R.string.transcription_complete_no_language)
                        } else {
                            getString(R.string.transcription_complete, detectedLanguage)
                        }
                    }
                    is SarvamApiClient.Result.Failure -> {
                        binding.statusText.text = getString(
                            R.string.transcription_failed,
                            result.message,
                        )
                    }
                }
                updateControls()
            }
        }
    }

    private fun startCaptionedCall() {
        if (isVoipBusy() || isSarvamRecording || isDeviceListening || isUploading) return

        val phoneNumber = normalizedPhoneNumber()
        if (phoneNumber == null) {
            binding.phoneNumberLayout.error = getString(R.string.invalid_phone_number)
            return
        }
        binding.phoneNumberLayout.error = null

        if (!voipApiClient.isConfigured) {
            binding.statusText.setText(R.string.captioned_call_not_configured)
            Toast.makeText(this, R.string.captioned_call_not_configured, Toast.LENGTH_LONG).show()
            return
        }

        val language = binding.languageSpinner.selectedItem as LanguageOption
        val mode = binding.modeSpinner.selectedItem as OutputMode
        isVoipConnecting = true
        callEndedByUser = false
        finalizedCaptionLines.clear()
        partialCaptions.clear()
        binding.transcriptText.text = ""
        binding.statusText.setText(R.string.preparing_captioned_call)
        binding.progressBar.isIndeterminate = true
        updateControls()

        activeVoipRequest = voipApiClient.createSession(
            identity = twilioIdentity(),
            languageCode = language.streamingCode,
            mode = mode.apiValue,
        ) { result ->
            onMain {
                if (!isVoipConnecting || isActivityDestroyed) return@onMain
                activeVoipRequest = null
                when (result) {
                    is VoipApiClient.SessionResult.Success -> connectVoipSession(
                        session = result.session,
                        phoneNumber = phoneNumber,
                    )
                    is VoipApiClient.SessionResult.Failure -> {
                        clearVoipResources(disconnectCall = false)
                        binding.statusText.text = getString(R.string.call_failed, result.message)
                        updateControls()
                    }
                }
            }
        }
    }

    private fun connectVoipSession(
        session: VoipApiClient.Session,
        phoneNumber: String,
    ) {
        binding.statusText.setText(R.string.connecting_caption_stream)
        captionSocket = voipApiClient.openCaptionSocket(
            session,
            object : VoipApiClient.CaptionListener {
                override fun onOpen() = onMain {
                    if (isVoipConnecting) {
                        binding.statusText.text = getString(R.string.calling_number, phoneNumber)
                    }
                }

                override fun onCaption(caption: VoipApiClient.Caption) = onMain {
                    applyCaption(caption)
                }

                override fun onFailure(message: String) = onMain {
                    if (isVoipBusy() && deviceCaptureMode != DeviceCaptureMode.VOIP_FALLBACK) {
                        pendingVoipDeviceFallback = true
                        pendingVoipFallbackReason = message
                        if (isVoipActive) {
                            startVoipDeviceFallback(message)
                        } else {
                            binding.statusText.text =
                                getString(R.string.caption_stream_failed_fallback_pending, message)
                        }
                    }
                }

                override fun onClosed() = Unit
            },
        )

        runCatching {
            twilioCallManager.connect(
                accessToken = session.accessToken,
                params = mapOf(
                    "To" to phoneNumber,
                    "LanguageCode" to
                        (binding.languageSpinner.selectedItem as LanguageOption).streamingCode,
                    "Mode" to (binding.modeSpinner.selectedItem as OutputMode).apiValue,
                    "CaptionSessionId" to session.sessionId,
                ),
            )
        }.onFailure { error ->
            clearVoipResources(disconnectCall = false)
            binding.statusText.text = getString(
                R.string.call_failed,
                error.message ?: getString(R.string.unknown_call_error),
            )
            updateControls()
        }
    }

    private fun endCaptionedCall() {
        if (!isVoipBusy()) return
        callEndedByUser = true
        clearVoipResources(disconnectCall = true)
        binding.statusText.setText(R.string.call_ended)
        updateControls()
    }

    private fun clearVoipResources(disconnectCall: Boolean) {
        activeVoipRequest?.cancel()
        activeVoipRequest = null
        captionSocket?.close(1000, "Call ended")
        captionSocket = null
        pendingVoipDeviceFallback = false
        pendingVoipFallbackReason = ""
        if (deviceCaptureMode == DeviceCaptureMode.VOIP_FALLBACK) {
            deviceCaptureMode = DeviceCaptureMode.NONE
            if (isDeviceListening) deviceSpeechRecognizer.cancel()
        }
        if (disconnectCall && twilioCallManager.isActive) {
            twilioCallManager.disconnect()
        }
        isVoipConnecting = false
        isVoipActive = false
        binding.progressBar.isIndeterminate = false
        binding.progressBar.progress = 0
    }

    private fun applyCaption(caption: VoipApiClient.Caption) {
        val speaker = when (caption.speaker.lowercase()) {
            "you", "inbound" -> getString(R.string.you_speaker)
            else -> getString(R.string.caller_speaker)
        }
        val line = "$speaker: ${caption.text}"
        if (caption.isFinal) {
            partialCaptions.remove(speaker)
            finalizedCaptionLines += line
            if (finalizedCaptionLines.size > MAX_CAPTION_LINES) {
                finalizedCaptionLines.removeAt(0)
            }
        } else {
            partialCaptions[speaker] = line
        }
        val visibleLines = finalizedCaptionLines + partialCaptions.values
        binding.transcriptText.text = visibleLines.joinToString("\n")
        updateControls()
    }

    private fun normalizedPhoneNumber(): String? {
        val normalized = binding.phoneNumberInput.text
            ?.toString()
            ?.replace(Regex("[\\s()-]"), "")
            ?.trim()
            .orEmpty()
        return normalized.takeIf { E164_PHONE.matches(it) }
    }

    private fun twilioIdentity(): String {
        val deviceId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
            .orEmpty()
            .filter(Char::isLetterOrDigit)
            .take(32)
            .ifEmpty { "device" }
        return "android_$deviceId"
    }

    private fun isVoipBusy(): Boolean = isVoipConnecting || isVoipActive

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!isActivityDestroyed) action()
        } else {
            mainHandler.post {
                if (!isActivityDestroyed) action()
            }
        }
    }

    private fun transcriptOrNull(): String? {
        val text = binding.transcriptText.text.toString().trim()
        return text.takeIf { it.isNotEmpty() && it != getString(R.string.transcript_hint) }
    }

    private fun copyTranscript() {
        val transcript = transcriptOrNull()
        if (transcript == null) {
            Toast.makeText(this, R.string.nothing_to_share, Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.transcript_label), transcript))
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun shareTranscript() {
        val transcript = transcriptOrNull()
        if (transcript == null) {
            Toast.makeText(this, R.string.nothing_to_share, Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, transcript)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share_with)))
    }

    private fun updateControls(stopping: Boolean = false) {
        val isCapturing = isSarvamRecording || isDeviceListening
        val voipBusy = isVoipBusy()
        binding.recordButton.isEnabled = !isUploading && !stopping && !voipBusy
        binding.recordButton.setText(
            when {
                isSarvamRecording -> R.string.stop_live_transcription
                isDeviceListening -> R.string.stop_live_transcription
                selectedLocalEngine.usesSarvamApi -> R.string.record
                else -> R.string.start_live_transcription
            },
        )
        binding.cancelButton.isVisible = isCapturing
        binding.cancelButton.isEnabled = !stopping
        binding.languageSpinner.isEnabled = !isCapturing && !isUploading && !voipBusy
        binding.transcriptionEngineSpinner.isEnabled = !isCapturing && !isUploading && !voipBusy
        binding.modeSpinner.isEnabled =
            (selectedLocalEngine.usesSarvamApi || voipApiClient.isConfigured) &&
                !isCapturing &&
                !isUploading &&
                !voipBusy
        binding.progressBar.isVisible = isCapturing || isUploading || voipBusy
        binding.callButton.isEnabled = !isUploading && (voipBusy || !isCapturing)
        binding.callButton.setText(
            when {
                isVoipActive -> R.string.end_captioned_call
                isVoipConnecting -> R.string.cancel_captioned_call
                else -> R.string.start_captioned_call
            },
        )
        binding.speakerphoneButton.isEnabled =
            !isUploading &&
                !isSarvamRecording &&
                (!voipBusy || deviceCaptureMode == DeviceCaptureMode.VOIP_FALLBACK) &&
                deviceCaptureMode != DeviceCaptureMode.LOCAL
        binding.speakerphoneButton.setText(
            when (deviceCaptureMode) {
                DeviceCaptureMode.SPEAKERPHONE -> R.string.stop_speakerphone_captions
                DeviceCaptureMode.VOIP_FALLBACK -> R.string.stop_call_device_fallback
                else -> R.string.start_speakerphone_captions
            },
        )
        binding.phoneNumberInput.isEnabled = !isCapturing && !isUploading && !voipBusy

        val hasTranscript = transcriptOrNull() != null
        binding.copyButton.isEnabled = hasTranscript
        binding.shareButton.isEnabled = hasTranscript
        binding.clearButton.isEnabled = hasTranscript && !isCapturing && !isUploading && !voipBusy
    }

    override fun onDestroy() {
        isActivityDestroyed = true
        mainHandler.removeCallbacks(recordingTimer)
        recorder.stop()
        liveAudioRecorder.stop()
        liveSarvamSocket?.cancel()
        if (deviceSpeechRecognizerDelegate.isInitialized()) deviceSpeechRecognizer.destroy()
        activeApiCall?.cancel()
        activeVoipRequest?.cancel()
        captionSocket?.close(1000, "Activity destroyed")
        if (twilioCallManager.isActive) twilioCallManager.disconnect()
        recordingExecutor.shutdownNow()
        currentRecording?.delete()
        super.onDestroy()
    }

    private enum class PendingMicrophoneAction {
        NONE,
        CALL,
        TRANSCRIPTION,
        SPEAKERPHONE,
    }

    private enum class DeviceCaptureMode {
        NONE,
        LOCAL,
        SPEAKERPHONE,
        VOIP_FALLBACK,
    }

    companion object {
        private val E164_PHONE = Regex("^\\+[1-9]\\d{7,14}$")
        private const val MAX_RECORDING_SECONDS = 30
        private const val MAX_CAPTION_LINES = 100
        private const val TIMER_INTERVAL_MS = 250L
    }
}
