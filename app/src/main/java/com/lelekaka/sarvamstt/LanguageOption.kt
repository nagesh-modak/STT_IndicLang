package com.lelekaka.sarvamstt

data class LanguageOption(
    val label: String,
    val code: String,
) {
    override fun toString(): String = label

    val deviceCode: String
        get() = if (code == "od-IN") "or-IN" else code

    val streamingCode: String
        get() = when (code) {
            "unknown" -> "auto"
            "od-IN" -> "or-IN"
            else -> code
        }

    companion object {
        val supported = listOf(
            LanguageOption("Automatic detection", "unknown"),
            LanguageOption("Hindi", "hi-IN"),
            LanguageOption("English", "en-IN"),
            LanguageOption("Marathi", "mr-IN"),
            LanguageOption("Bengali", "bn-IN"),
            LanguageOption("Tamil", "ta-IN"),
            LanguageOption("Telugu", "te-IN"),
            LanguageOption("Kannada", "kn-IN"),
            LanguageOption("Malayalam", "ml-IN"),
            LanguageOption("Gujarati", "gu-IN"),
            LanguageOption("Punjabi", "pa-IN"),
            LanguageOption("Odia", "od-IN"),
            LanguageOption("Assamese", "as-IN"),
            LanguageOption("Urdu", "ur-IN"),
            LanguageOption("Nepali", "ne-IN"),
            LanguageOption("Konkani", "kok-IN"),
            LanguageOption("Kashmiri", "ks-IN"),
            LanguageOption("Sindhi", "sd-IN"),
            LanguageOption("Sanskrit", "sa-IN"),
            LanguageOption("Santali", "sat-IN"),
            LanguageOption("Manipuri", "mni-IN"),
            LanguageOption("Bodo", "brx-IN"),
            LanguageOption("Maithili", "mai-IN"),
            LanguageOption("Dogri", "doi-IN"),
        )
    }
}
