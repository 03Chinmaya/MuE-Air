package com.mue.core.providers

import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LanguageDetectorTest {

    private fun track(
        title: String = "",
        artist: String = "",
        language: String? = null
    ) = Track(
        id = "id1",
        title = title,
        artist = artist,
        provider = ProviderId.YOUTUBE_MUSIC,
        language = language
    )

    @Test
    fun `explicit JioSaavn language takes priority over script`() {
        val t = track(title = "Apsara Aali", artist = "Ajay-Atul", language = "marathi")
        assertEquals(LanguageTag.MARATHI, LanguageDetector.detect(t))

        val hindi = track(title = "Kesariya", artist = "Arijit Singh", language = "hindi")
        assertEquals(LanguageTag.HINDI, LanguageDetector.detect(hindi))
    }

    @Test
    fun `blank language with Devanagari title detects HINDI`() {
        val t = track(title = "केसरिया", artist = "अरिजीत सिंह", language = null)
        assertEquals(LanguageTag.HINDI, LanguageDetector.detect(t))
    }

    @Test
    fun `blank language with Gurmukhi title detects PUNJABI`() {
        val t = track(title = "ਲਵ ਯੂ", artist = "Diljit Dosanjh", language = "")
        assertEquals(LanguageTag.PUNJABI, LanguageDetector.detect(t))
    }

    @Test
    fun `blank language with ASCII title detects ENGLISH`() {
        val t = track(title = "Shape of You", artist = "Ed Sheeran", language = null)
        assertEquals(LanguageTag.ENGLISH, LanguageDetector.detect(t))
    }

    @Test
    fun `Hangul title detects KOREAN`() {
        val t = track(title = "강남스타일", artist = "PSY", language = null)
        assertEquals(LanguageTag.KOREAN, LanguageDetector.detect(t))
    }

    @Test
    fun `empty track detects UNKNOWN`() {
        val t = track(title = "", artist = "", language = null)
        assertEquals(LanguageTag.UNKNOWN, LanguageDetector.detect(t))
    }

    @Test
    fun `matchesFilter Any excludes UNKNOWN and allows detected languages`() {
        assertFalse(LanguageDetector.matchesFilter(LanguageTag.UNKNOWN, LanguageFilter.Any))
        assertTrue(LanguageDetector.matchesFilter(LanguageTag.HINDI, LanguageFilter.Any))
        assertTrue(LanguageDetector.matchesFilter(LanguageTag.ENGLISH, LanguageFilter.Any))
    }

    @Test
    fun `matchesFilter Specific HINDI rejects ENGLISH and UNKNOWN`() {
        val filter = LanguageFilter.Specific(LanguageTag.HINDI)
        assertTrue(LanguageDetector.matchesFilter(LanguageTag.HINDI, filter))
        assertFalse(LanguageDetector.matchesFilter(LanguageTag.ENGLISH, filter))
        assertFalse(LanguageDetector.matchesFilter(LanguageTag.UNKNOWN, filter))
    }

    @Test
    fun `matchesFilter None always returns true`() {
        assertTrue(LanguageDetector.matchesFilter(LanguageTag.UNKNOWN, LanguageFilter.None))
        assertTrue(LanguageDetector.matchesFilter(LanguageTag.HINDI, LanguageFilter.None))
    }
}
