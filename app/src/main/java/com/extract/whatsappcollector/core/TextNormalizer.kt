package com.extract.whatsappcollector.core

object TextNormalizer {
    private val CONTROL_CHARS_REGEX = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]")
    private val MULTI_WHITESPACE_REGEX = Regex("\\s+")

    /**
     * Produces a normalized representation for downstream candidate detection and search
     * without ever overwriting the original captured message text.
     */
    fun normalize(rawText: String): String {
        if (rawText.isBlank()) return ""
        return rawText
            .replace(CONTROL_CHARS_REGEX, "")
            .replace(MULTI_WHITESPACE_REGEX, " ")
            .trim()
    }
}
