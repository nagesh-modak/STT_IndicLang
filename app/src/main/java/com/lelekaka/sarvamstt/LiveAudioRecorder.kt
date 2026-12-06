package com.lelekaka.sarvamstt

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/** Captures 16 kHz mono PCM chunks for a realtime speech-to-text connection. */
class LiveAudioRecorder {
    private val recording = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun capture(onAudio: (ByteArray, Float) -> Unit) {
        check(recording.compareAndSet(false, true)) { "A recording is already in progress." }

        val minimumBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minimumBuffer > 0) { "This device could not create an audio buffer." }
        val bufferSize = max(minimumBuffer, CHUNK_BYTES)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            "The microphone could not be initialized."
        }

        audioRecord = recorder
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "The microphone did not start recording."
            }

            val buffer = ByteArray(CHUNK_BYTES)
            while (recording.get()) {
                when (val count = recorder.read(buffer, 0, buffer.size)) {
                    in 1..buffer.size -> {
                        val audio = buffer.copyOf(count)
                        onAudio(audio, audioLevel(audio))
                    }
                    AudioRecord.ERROR_INVALID_OPERATION -> error("Invalid microphone operation.")
                    AudioRecord.ERROR_BAD_VALUE -> error("Invalid microphone buffer.")
                    AudioRecord.ERROR_DEAD_OBJECT -> error("The microphone connection was lost.")
                }
            }
        } finally {
            recording.set(false)
            audioRecord = null
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                runCatching { recorder.stop() }
            }
            recorder.release()
        }
    }

    fun stop() {
        recording.set(false)
    }

    private fun audioLevel(audio: ByteArray): Float {
        var total = 0.0
        var sampleCount = 0
        var index = 0
        while (index + 1 < audio.size) {
            val sample = ((audio[index + 1].toInt() shl 8) or (audio[index].toInt() and 0xff))
            total += sample.toDouble() * sample
            sampleCount++
            index += 2
        }
        return if (sampleCount == 0) 0f else
            (kotlin.math.sqrt(total / sampleCount) / Short.MAX_VALUE).toFloat()
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHUNK_BYTES = 3_200 // 100 ms of 16-bit mono audio.
    }
}
