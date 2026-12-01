package com.mue.core.providers

import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.network.JioSaavnApiClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SearchSuggestionEngineTest {

    private val innerTube: InnerTubeXProvider = mockk()
    private val jioClient: JioSaavnApiClient = mockk()
    private val engine = SearchSuggestionEngine(innerTube, jioClient)

    private val jioTrack = Track(
        id = "js_1",
        title = "Kesariya",
        artist = "Arijit Singh",
        artworkUrl = "https://example.com/500x500.jpg",
        durationMs = 268_000L,
        provider = ProviderId.JIOSAAVN
    )

    @Test
    fun `queries shorter than 2 chars return empty without calling providers`() = runTest {
        val result = engine.getSuggestions("k", localCandidates = listOf("kesariya"))
        assertTrue(result.isEmpty)
        coVerify(exactly = 0) { innerTube.getSearchSuggestions(any()) }
        coVerify(exactly = 0) { jioClient.autocomplete(any()) }
        coVerify(exactly = 0) { jioClient.suggestTracks(any(), any()) }
    }

    @Test
    fun `merges local, innertube, jiosaavn autocomplete and jiosaavn tracks in parallel`() = runTest {
        coEvery { innerTube.getSearchSuggestions("kesar") } coAnswers {
            delay(40)
            listOf("kesariya", "kesariya tera ishq hai piya")
        }
        coEvery { jioClient.autocomplete("kesar") } coAnswers {
            delay(40)
            listOf("kesariya", "kesar audio")
        }
        coEvery { jioClient.suggestTracks("kesar", 5) } coAnswers {
            delay(40)
            listOf(jioTrack)
        }

        val result = engine.getSuggestions("kesar", localCandidates = listOf("kesariy"))
        assertEquals(listOf("kesariy", "kesariya", "kesariya tera ishq hai piya", "kesar audio"), result.queries.map { it.text })
        assertTrue(result.queries.first().isLocal)
        assertFalse(result.queries[1].isLocal)
        assertEquals(listOf(jioTrack), result.tracks)
        coVerify(exactly = 0) { innerTube.search(any()) }
    }

    @Test
    fun `typo query emits Did you mean without duplicating matched candidate`() = runTest {
        coEvery { innerTube.getSearchSuggestions("kesarya") } returns listOf("kesariya", "kesariya lofi")
        coEvery { jioClient.autocomplete("kesarya") } returns listOf("kesariya", "kesariya ringtone")
        coEvery { jioClient.suggestTracks("kesarya", 5) } returns listOf(jioTrack)

        val result = engine.getSuggestions("kesarya", localCandidates = listOf("kesariya"))
        assertEquals("Did you mean: kesariya", result.queries.first().text)
        assertEquals(1, result.queries.count { it.text.lowercase().contains("kesariya") && !it.text.contains("lofi") && !it.text.contains("ringtone") })
    }

    @Test
    fun `innertube failure keeps jiosaavn autocomplete and tracks`() = runTest {
        coEvery { innerTube.getSearchSuggestions("kesar") } throws RuntimeException("InnerTube 403")
        coEvery { jioClient.autocomplete("kesar") } returns listOf("kesariya", "kesariya dance mix")
        coEvery { jioClient.suggestTracks("kesar", 5) } returns listOf(jioTrack)

        val result = engine.getSuggestions("kesar")
        assertEquals(listOf("kesariya", "kesariya dance mix"), result.queries.map { it.text })
        assertEquals(listOf(jioTrack), result.tracks)
    }

    @Test
    fun `jiosaavn failure keeps innertube suggestions and falls back to innertube songs`() = runTest {
        val ytFallbackTrack = jioTrack.copy(id = "yt_1", provider = ProviderId.YOUTUBE_MUSIC, youtubeVideoId = "yt_1")
        coEvery { innerTube.getSearchSuggestions("kesar") } returns listOf("kesariya")
        coEvery { jioClient.autocomplete("kesar") } returns emptyList()
        coEvery { jioClient.suggestTracks("kesar", 5) } returns emptyList()
        coEvery { innerTube.search("kesar") } returns listOf(ytFallbackTrack)

        val result = engine.getSuggestions("kesar")
        assertEquals(listOf("kesariya"), result.queries.map { it.text })
        assertEquals(listOf(ytFallbackTrack), result.tracks)
    }

    @Test
    fun `localSuggestions immediately returns typo correction without remote call`() {
        val result = engine.localSuggestions(
            query = "kesarya",
            localCandidates = listOf("kesariya", "arijit"),
            localTracks = listOf(jioTrack)
        )
        assertEquals("Did you mean: kesariya", result.queries.first().text)
        assertEquals(listOf(jioTrack), result.tracks)
    }
}
