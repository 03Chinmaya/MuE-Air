package com.mue.core.providers

import com.mue.core.model.Track

enum class LanguageTag(val displayName: String, val key: String) {
    HINDI("Hindi", "hindi"),
    ENGLISH("English", "english"),
    PUNJABI("Punjabi", "punjabi"),
    TAMIL("Tamil", "tamil"),
    TELUGU("Telugu", "telugu"),
    KANNADA("Kannada", "kannada"),
    MALAYALAM("Malayalam", "malayalam"),
    BENGALI("Bengali", "bengali"),
    MARATHI("Marathi", "marathi"),
    GUJARATI("Gujarati", "gujarati"),
    URDU("Urdu", "urdu"),
    SPANISH("Spanish", "spanish"),
    KOREAN("Korean", "korean"),
    JAPANESE("Japanese", "japanese"),
    OTHER("Other", "other"),
    UNKNOWN("Unknown", "unknown");

    companion object {
        val selectableTags: List<LanguageTag> = listOf(
            HINDI, ENGLISH, PUNJABI, TAMIL, TELUGU, KANNADA, MALAYALAM,
            BENGALI, MARATHI, GUJARATI, URDU, SPANISH, KOREAN, JAPANESE
        )

        fun fromKey(raw: String?): LanguageTag? {
            val clean = raw?.trim()?.lowercase().orEmpty()
            if (clean.isEmpty()) return null
            return selectableTags.firstOrNull { it.key == clean }
        }
    }
}

sealed class LanguageFilter {
    object None : LanguageFilter()
    object Any : LanguageFilter()
    data class Specific(val tag: LanguageTag) : LanguageFilter()

    fun toStorageKey(): String = when (this) {
        None -> ""
        Any -> "any"
        is Specific -> tag.key
    }

    fun displayName(): String = when (this) {
        None -> "Off"
        Any -> "Any"
        is Specific -> tag.displayName
    }

    companion object {
        fun fromStorageKey(raw: String?): LanguageFilter {
            val clean = raw?.trim()?.lowercase().orEmpty()
            if (clean.isEmpty()) return None
            if (clean == "any") return Any
            return LanguageTag.fromKey(clean)?.let { Specific(it) } ?: None
        }
    }
}

/**
 * Pure JVM language detector for tracks using explicit JioSaavn metadata first,
 * then Unicode script ranges on title + artist, then ASCII-only English fallback.
 */
object LanguageDetector {

    private val DEVANAGARI_REGEX = Regex("[\\u0900-\\u097F]")
    private val GURMUKHI_REGEX = Regex("[\\u0A00-\\u0A7F]")
    private val TAMIL_REGEX = Regex("[\\u0B80-\\u0BFF]")
    private val TELUGU_REGEX = Regex("[\\u0C00-\\u0C7F]")
    private val KANNADA_REGEX = Regex("[\\u0C80-\\u0CFF]")
    private val MALAYALAM_REGEX = Regex("[\\u0D00-\\u0D7F]")
    private val BENGALI_REGEX = Regex("[\\u0980-\\u09FF]")
    private val GUJARATI_REGEX = Regex("[\\u0A80-\\u0AFF]")
    private val ARABIC_REGEX = Regex("[\\u0600-\\u06FF]")
    private val HANGUL_REGEX = Regex("[\\uAC00-\\uD7AF]")
    private val JAPANESE_REGEX = Regex("[\\u3040-\\u30FF]")
    private val ASCII_LETTER_REGEX = Regex("[A-Za-z]")

    fun detect(track: Track): LanguageTag {
        LanguageTag.fromKey(track.language)?.let { return it }

        val text = "${track.title} ${track.artist}".trim()
        if (text.isEmpty()) return LanguageTag.UNKNOWN

        when {
            DEVANAGARI_REGEX.containsMatchIn(text) -> return LanguageTag.HINDI
            GURMUKHI_REGEX.containsMatchIn(text) -> return LanguageTag.PUNJABI
            TAMIL_REGEX.containsMatchIn(text) -> return LanguageTag.TAMIL
            TELUGU_REGEX.containsMatchIn(text) -> return LanguageTag.TELUGU
            KANNADA_REGEX.containsMatchIn(text) -> return LanguageTag.KANNADA
            MALAYALAM_REGEX.containsMatchIn(text) -> return LanguageTag.MALAYALAM
            BENGALI_REGEX.containsMatchIn(text) -> return LanguageTag.BENGALI
            GUJARATI_REGEX.containsMatchIn(text) -> return LanguageTag.GUJARATI
            ARABIC_REGEX.containsMatchIn(text) -> return LanguageTag.URDU
            HANGUL_REGEX.containsMatchIn(text) -> return LanguageTag.KOREAN
            JAPANESE_REGEX.containsMatchIn(text) -> return LanguageTag.JAPANESE
        }

        if (track.language.isNullOrBlank() &&
            text.all { it.code <= 0x7F } &&
            ASCII_LETTER_REGEX.containsMatchIn(text)
        ) {
            return LanguageTag.ENGLISH
        }

        return LanguageTag.UNKNOWN
    }

    fun matchesFilter(tag: LanguageTag, filter: LanguageFilter): Boolean = when (filter) {
        LanguageFilter.None -> true
        LanguageFilter.Any -> tag != LanguageTag.UNKNOWN
        is LanguageFilter.Specific -> tag == filter.tag
    }
}
