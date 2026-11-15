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

    private var currentRecording: File? = null
    private var activeApiCall: Call? = null
    private var isRecording = false
    private var isUploading = false
    private var isActivityDestroyed = false
    private var transcribeAfterStop = false
    private var recordingStartedAt = 0L

    private val microphonePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startRecording()
        } else {
            binding.statusText.setText(R.string.permission_denied)
            Toast.makeText(this, R.string.microphone_permission_required, Toast.LENGTH_LONG).show()
        }
    }

    private val recordingTimer = object : Runnable {
        override fun run() {
            if (!isRecording) return
            val elapsedSeconds = ((System.currentTimeMillis() - recordingStartedAt) / 1_000L)
                .toInt()
                .coerceAtMost(MAX_RECORDING_SECONDS)
            binding.statusText.text = getString(R.string.recording_time, elapsedSeconds)
            binding.progressBar.progress = elapsedSeconds

            if (elapsedSeconds >= MAX_RECORDING_SECONDS) {
                stopRecording(andTranscribe = true)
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
                isRecording -> stopRecording(andTranscribe = true)
                hasMicrophonePermission() -> startRecording()
                else -> microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        binding.cancelButton.setOnClickListener {
            stopRecording(andTranscribe = false)
        }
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

    private fun startRecording() {
        if (isRecording || isUploading) return
        if (BuildConfig.SARVAM_API_KEY.contains("PASTE_YOUR")) {
            Toast.makeText(this, R.string.api_key_missing, Toast.LENGTH_LONG).show()
        }

        val recordingFile = File(cacheDir, "sarvam-recording-${System.currentTimeMillis()}.wav")
        currentRecording = recordingFile
        transcribeAfterStop = false
        isRecording = true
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
                isRecording = false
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

    private fun stopRecording(andTranscribe: Boolean) {
        if (!isRecording) return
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
        binding.recordButton.isEnabled = !isUploading && !stopping
        binding.recordButton.setText(
            if (isRecording) R.string.stop_and_transcribe else R.string.record,
        )
        binding.cancelButton.isVisible = isRecording
        binding.cancelButton.isEnabled = !stopping
        binding.languageSpinner.isEnabled = !isRecording && !isUploading
        binding.modeSpinner.isEnabled = !isRecording && !isUploading
        binding.progressBar.isVisible = isRecording || isUploading

        val hasTranscript = transcriptOrNull() != null
        binding.copyButton.isEnabled = hasTranscript
        binding.shareButton.isEnabled = hasTranscript
        binding.clearButton.isEnabled = hasTranscript && !isRecording && !isUploading
    }

    override fun onDestroy() {
        isActivityDestroyed = true
        mainHandler.removeCallbacks(recordingTimer)
        recorder.stop()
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
