package com.mue.core.providers

import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SearchRelevanceScorerTest {

    private fun sampleTrack(
        id: String = "t1",
        title: String = "Kesariya",
        artist: String = "Pritam, Arijit Singh",
        album: String? = "Brahmastra",
        year: Int? = 2022,
        durationMs: Long = 268_000L,
        type: String? = "song",
        videoType: String? = "ATV",
        artistChannelId: String? = null,
        albumId: String? = null
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        provider = ProviderId.YOUTUBE_MUSIC,
        year = year,
        type = type,
        videoType = videoType,
        artistChannelId = artistChannelId,
        albumId = albumId
    )

    @Test
    fun `exact title match returns Allow with score at least 0_7`() {
        val track = sampleTrack()
        val s = SearchRelevanceScorer.score(track, "kesariya", SearchIntentKind.GENERIC)
        assertTrue(s >= 0.7f, "Expected score >= 0.7 but was $s")
        val decision = SearchRelevanceScorer.shouldBlock(
            track = track,
            query = "kesariya",
            intent = SearchIntentKind.GENERIC,
            didYouMeanPresent = false
        )
        assertEquals(SearchRelevanceScorer.Decision.Allow, decision)
    }

    @Test
    fun `typo title with didYouMean present and low score returns Block`() {
        val unrelated = sampleTrack(title = "Completely Different Song", artist = "Other Artist")
        val decision = SearchRelevanceScorer.shouldBlock(
            track = unrelated,
            query = "kesarryia",
            intent = SearchIntentKind.GENERIC,
            didYouMeanPresent = true
        )
        assertTrue(decision is SearchRelevanceScorer.Decision.Block, "Expected Block but was $decision")
    }

    @Test
    fun `typo title without didYouMean and low score returns Warn`() {
        val unrelated = sampleTrack(title = "Completely Different Song", artist = "Other Artist")
        val decision = SearchRelevanceScorer.shouldBlock(
            track = unrelated,
            query = "kesarryia",
            intent = SearchIntentKind.GENERIC,
            didYouMeanPresent = false
        )
        assertTrue(decision is SearchRelevanceScorer.Decision.Warn, "Expected Warn but was $decision")
    }

    @Test
    fun `nonsense query token against unrelated track returns Block when didYouMean present`() {
        val track = sampleTrack(title = "Random Track", artist = "Nobody")
        val decision = SearchRelevanceScorer.shouldBlock(
            track = track,
            query = "asdfghjkl",
            intent = SearchIntentKind.GENERIC,
            didYouMeanPresent = true
        )
        assertTrue(decision is SearchRelevanceScorer.Decision.Block, "Expected Block but was $decision")
    }

    @Test
    fun `artist-only match returns Allow with score at least 0_35`() {
        val track = sampleTrack(title = "Tum Hi Ho", artist = "Arijit Singh", album = "Aashiqui 2")
        val s = SearchRelevanceScorer.score(track, "Arijit Singh", SearchIntentKind.GENERIC)
        assertTrue(s >= 0.35f, "Expected score >= 0.35 but was $s")
        val decision = SearchRelevanceScorer.shouldBlock(
            track = track,
            query = "Arijit Singh",
            intent = SearchIntentKind.GENERIC,
            didYouMeanPresent = true
        )
        assertEquals(SearchRelevanceScorer.Decision.Allow, decision)
    }

    @Test
    fun `unrelated track returns Warn when didYouMean false and Block when true`() {
        val track = sampleTrack(title = "Ocean Waves", artist = "Nature Sounds")
        val warnDecision = SearchRelevanceScorer.shouldBlock(
            track = track,
            query = "chaleya",
            intent = SearchIntentKind.SONG,
            didYouMeanPresent = false
        )
        val blockDecision = SearchRelevanceScorer.shouldBlock(
            track = track,
            query = "chaleya",
            intent = SearchIntentKind.SONG,
            didYouMeanPresent = true
        )
        assertTrue(warnDecision is SearchRelevanceScorer.Decision.Warn)
        assertTrue(blockDecision is SearchRelevanceScorer.Decision.Block)
    }

    @Test
    fun `intent ALBUM vs track type song yields lower score than SONG intent`() {
        val songTrack = sampleTrack(title = "Brahmastra", type = "song", videoType = "ATV")
        val songScore = SearchRelevanceScorer.score(songTrack, "Brahmastra", SearchIntentKind.SONG)
        val albumScore = SearchRelevanceScorer.score(songTrack, "Brahmastra", SearchIntentKind.ALBUM)
        assertTrue(albumScore < songScore, "Expected ALBUM score ($albumScore) < SONG score ($songScore)")
    }

    @Test
    fun `empty or single-char query returns Block regardless of didYouMean`() {
        val track = sampleTrack()
        val emptyDecision = SearchRelevanceScorer.shouldBlock(
            track = track,
            query = "",
            intent = SearchIntentKind.GENERIC,
            didYouMeanPresent = false
        )
        val singleCharDecision = SearchRelevanceScorer.shouldBlock(
            track = track,
            query = "a",
            intent = SearchIntentKind.GENERIC,
            didYouMeanPresent = false
        )
        assertTrue(emptyDecision is SearchRelevanceScorer.Decision.Block)
        assertTrue(singleCharDecision is SearchRelevanceScorer.Decision.Block)
    }

    @Test
    fun `diacritics are ignored when matching title tokens`() {
        val track = sampleTrack(title = "Café Del Mar", artist = "Energy 52")
        val decision = SearchRelevanceScorer.shouldBlock(
            track = track,
            query = "cafe del mar",
            intent = SearchIntentKind.SONG,
            didYouMeanPresent = true
        )
        assertEquals(SearchRelevanceScorer.Decision.Allow, decision)
    }
}
