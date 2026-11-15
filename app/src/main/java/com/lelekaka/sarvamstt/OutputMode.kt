package com.lelekaka.sarvamstt

data class OutputMode(
    val label: String,
    val apiValue: String,
) {
    override fun toString(): String = label

    companion object {
        val supported = listOf(
            OutputMode("Transcribe in the spoken language", "transcribe"),
            OutputMode("Translate to English", "translate"),
            OutputMode("Transliterate to Latin script", "translit"),
            OutputMode("Code-mixed text", "codemix"),
            OutputMode("Verbatim transcription", "verbatim"),
        )
    }
}
