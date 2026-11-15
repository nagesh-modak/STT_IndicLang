package com.lelekaka.sarvamstt

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.lelekaka.sarvamstt.databinding.ActivityMainBinding
import okhttp3.Call
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val recorder = WavRecorder()
    private val apiClient = SarvamApiClient()
    private val recordingExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hasSarvamKey: Boolean
        get() = BuildConfig.SARVAM_API_KEY.isNotBlank() &&
            !BuildConfig.SARVAM_API_KEY.contains("PASTE_YOUR")

    private val deviceSpeechRecognizerDelegate = lazy {
        DeviceSpeechRecognizer(this, object : DeviceSpeechRecognizer.Listener {
            override fun onListeningStateChanged(listening: Boolean, onDevice: Boolean) {
                isDeviceListening = listening
                freeRecognizerIsOnDevice = onDevice
                binding.progressBar.isIndeterminate = listening
                if (!listening) binding.progressBar.progress = 0
                updateControls()
            }

            override fun onReady() {
                binding.statusText.setText(
                    if (freeRecognizerIsOnDevice) {
                        R.string.listening_free_on_device
                    } else {
                        R.string.listening_free_device_service
                    },
                )
            }

            override fun onTextChanged(text: String) {
                binding.transcriptText.text = text
                updateControls()
            }

            override fun onError(message: String) {
                isDeviceListening = false
                binding.progressBar.isIndeterminate = false
                binding.statusText.text = getString(R.string.free_transcription_failed, message)
                updateControls()
            }
        })
    }
    private val deviceSpeechRecognizer by deviceSpeechRecognizerDelegate

    private var currentRecording: File? = null
    private var activeApiCall: Call? = null
    private var isSarvamRecording = false
    private var isDeviceListening = false
    private var freeRecognizerIsOnDevice = false
    private var isUploading = false
    private var isActivityDestroyed = false
    private var transcribeAfterStop = false
    private var recordingStartedAt = 0L

    private val microphonePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startTranscription()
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
        binding.modeSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            OutputMode.supported,
        )
    }

    private fun configureActions() {
        binding.recordButton.setOnClickListener {
            when {
                isUploading -> Unit
                isSarvamRecording -> stopSarvamRecording(andTranscribe = true)
                isDeviceListening -> stopDeviceTranscription()
                hasMicrophonePermission() -> startTranscription()
                else -> microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        binding.cancelButton.setOnClickListener {
            when {
                isDeviceListening -> cancelDeviceTranscription()
                isSarvamRecording -> stopSarvamRecording(andTranscribe = false)
            }
        }
        binding.callButton.setOnClickListener { openSystemDialer() }
        binding.copyButton.setOnClickListener { copyTranscript() }
        binding.shareButton.setOnClickListener { shareTranscript() }
        binding.clearButton.setOnClickListener {
            binding.transcriptText.setText(R.string.transcript_hint)
            binding.statusText.setText(R.string.ready)
            updateControls()
        }
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun configureEngineStatus() {
        binding.engineStatusText.setText(
            if (hasSarvamKey) R.string.engine_sarvam else R.string.engine_free,
        )
        binding.freeModeNote.isVisible = !hasSarvamKey
        if (!hasSarvamKey) {
            binding.modeSpinner.setSelection(0)
        }
    }

    private fun startTranscription() {
        if (hasSarvamKey) startSarvamRecording() else startDeviceTranscription()
    }

    private fun startDeviceTranscription() {
        if (isDeviceListening || isSarvamRecording || isUploading) return
        val language = binding.languageSpinner.selectedItem as LanguageOption
        binding.transcriptText.text = ""
        binding.statusText.setText(R.string.starting_free_transcription)
        if (!deviceSpeechRecognizer.start(language.deviceCode)) {
            binding.transcriptText.setText(R.string.transcript_hint)
            updateControls()
        }
    }

    private fun stopDeviceTranscription() {
        if (!isDeviceListening) return
        deviceSpeechRecognizer.stop()
        binding.statusText.setText(
            if (transcriptOrNull() == null) R.string.no_speech_detected else R.string.free_transcription_complete,
        )
        updateControls()
    }

    private fun cancelDeviceTranscription() {
        deviceSpeechRecognizer.cancel()
        binding.statusText.setText(R.string.transcription_cancelled)
        updateControls()
    }

    private fun startSarvamRecording() {
        if (isSarvamRecording || isDeviceListening || isUploading) return

        val recordingFile = File(cacheDir, "sarvam-recording-${System.currentTimeMillis()}.wav")
        currentRecording = recordingFile
        transcribeAfterStop = false
        isSarvamRecording = true
        recordingStartedAt = System.currentTimeMillis()
        binding.progressBar.progress = 0
        mainHandler.post(recordingTimer)
        updateControls()

        recordingExecutor.execute {
            val result = runCatching { recorder.record(recordingFile) }
            mainHandler.post {
                if (isActivityDestroyed) {
                    recordingFile.delete()
                    return@post
                }
                isSarvamRecording = false
                mainHandler.removeCallbacks(recordingTimer)
                if (result.isFailure) {
                    recordingFile.delete()
                    binding.statusText.text = getString(
                        R.string.recording_failed,
                        result.exceptionOrNull()?.message ?: "Unknown error",
                    )
                    updateControls()
                } else if (transcribeAfterStop) {
                    uploadRecording(recordingFile)
                } else {
                    recordingFile.delete()
                    binding.statusText.setText(R.string.recording_cancelled)
                    updateControls()
                }
            }
        }
    }

    private fun stopSarvamRecording(andTranscribe: Boolean) {
        if (!isSarvamRecording) return
        transcribeAfterStop = andTranscribe
        recorder.stop()
        binding.statusText.setText(
            if (andTranscribe) R.string.processing else R.string.recording_cancelled,
        )
        updateControls(stopping = true)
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

    private fun openSystemDialer() {
        val phoneNumber = binding.phoneNumberInput.text?.toString()?.trim().orEmpty()
        if (phoneNumber.isEmpty()) {
            binding.phoneNumberLayout.error = getString(R.string.enter_phone_number)
            return
        }
        binding.phoneNumberLayout.error = null
        val dialIntent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phoneNumber, null))
        runCatching { startActivity(dialIntent) }
            .onFailure {
                Toast.makeText(this, R.string.no_dialer_available, Toast.LENGTH_LONG).show()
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
        binding.recordButton.isEnabled = !isUploading && !stopping
        binding.recordButton.setText(
            when {
                isSarvamRecording -> R.string.stop_and_transcribe
                isDeviceListening -> R.string.stop_live_transcription
                hasSarvamKey -> R.string.record
                else -> R.string.start_live_transcription
            },
        )
        binding.cancelButton.isVisible = isCapturing
        binding.cancelButton.isEnabled = !stopping
        binding.languageSpinner.isEnabled = !isCapturing && !isUploading
        binding.modeSpinner.isEnabled = hasSarvamKey && !isCapturing && !isUploading
        binding.progressBar.isVisible = isCapturing || isUploading
        binding.callButton.isEnabled = !isCapturing && !isUploading
        binding.phoneNumberInput.isEnabled = !isCapturing && !isUploading

        val hasTranscript = transcriptOrNull() != null
        binding.copyButton.isEnabled = hasTranscript
        binding.shareButton.isEnabled = hasTranscript
        binding.clearButton.isEnabled = hasTranscript && !isCapturing && !isUploading
    }

    override fun onDestroy() {
        isActivityDestroyed = true
        mainHandler.removeCallbacks(recordingTimer)
        recorder.stop()
        if (deviceSpeechRecognizerDelegate.isInitialized()) deviceSpeechRecognizer.destroy()
        activeApiCall?.cancel()
        recordingExecutor.shutdownNow()
        currentRecording?.delete()
        super.onDestroy()
    }

    companion object {
        private const val MAX_RECORDING_SECONDS = 30
        private const val TIMER_INTERVAL_MS = 250L
    }
}
