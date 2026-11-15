package com.lelekaka.sarvamstt

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

class WavRecorder {
    private val recording = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null

    val isRecording: Boolean
        get() = recording.get()

    @SuppressLint("MissingPermission")
    fun record(outputFile: File) {
        check(recording.compareAndSet(false, true)) { "A recording is already in progress." }

        val minimumBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minimumBuffer > 0) { "This device could not create an audio buffer." }
        val bufferSize = max(minimumBuffer, SAMPLE_RATE)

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
            RandomAccessFile(outputFile, "rw").use { wavFile ->
                wavFile.setLength(0)
                writeWaveHeader(wavFile, 0)

                recorder.startRecording()
                check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "The microphone did not start recording."
                }

                val buffer = ByteArray(bufferSize)
                var audioBytes = 0L
                while (recording.get()) {
                    val count = recorder.read(buffer, 0, buffer.size)
                    when {
                        count > 0 -> {
                            wavFile.write(buffer, 0, count)
                            audioBytes += count
                        }
                        count == AudioRecord.ERROR_INVALID_OPERATION -> error("Invalid microphone operation.")
                        count == AudioRecord.ERROR_BAD_VALUE -> error("Invalid microphone buffer.")
                        count == AudioRecord.ERROR_DEAD_OBJECT -> error("The microphone connection was lost.")
                    }
                }

                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.stop()
                }
                check(audioBytes > 0) { "No audio was captured." }
                wavFile.seek(0)
                writeWaveHeader(wavFile, audioBytes)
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

    private fun writeWaveHeader(file: RandomAccessFile, audioBytes: Long) {
        val byteRate = SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8
        val totalDataLength = audioBytes + 36

        file.writeBytes("RIFF")
        file.writeIntLE(totalDataLength.toInt())
        file.writeBytes("WAVE")
        file.writeBytes("fmt ")
        file.writeIntLE(16)
        file.writeShortLE(1)
        file.writeShortLE(CHANNELS)
        file.writeIntLE(SAMPLE_RATE)
        file.writeIntLE(byteRate)
        file.writeShortLE(CHANNELS * BITS_PER_SAMPLE / 8)
        file.writeShortLE(BITS_PER_SAMPLE)
        file.writeBytes("data")
        file.writeIntLE(audioBytes.toInt())
    }

    private fun RandomAccessFile.writeIntLE(value: Int) {
        write(value and 0xFF)
        write(value shr 8 and 0xFF)
        write(value shr 16 and 0xFF)
        write(value shr 24 and 0xFF)
    }

    private fun RandomAccessFile.writeShortLE(value: Int) {
        write(value and 0xFF)
        write(value shr 8 and 0xFF)
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHANNELS = 1
        private const val BITS_PER_SAMPLE = 16
    }
}
