package com.lelekaka.sarvamstt

/**
 * Selects how the app transcribes speech captured by the main transcription control.
 *
 * Call captions have their own pipeline and deliberately do not use this setting.
 */
enum class LocalTranscriptionEngine(
    val label: String,
    val usesSarvamApi: Boolean,
) {
    DEVICE(
        label = "Google / device speech recognition (live)",
        usesSarvamApi = false,
    ),
    SARVAM(
        label = "Sarvam AI (live captions)",
        usesSarvamApi = true,
    );

    override fun toString(): String = label
}
