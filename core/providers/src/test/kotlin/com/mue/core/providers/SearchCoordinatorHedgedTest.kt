package com.mue.core.providers

import com.mue.core.database.SongDao
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SearchCoordinatorHedgedTest {

    private val songDao: SongDao = mockk {
        every { searchSongs(any()) } returns flowOf(emptyList())
        coEvery { insertAll(any()) } returns Unit
    }
    private val innerTubeX: InnerTubeXProvider = mockk(relaxed = true)
    private val serverYt: ServerYouTubeProvider = mockk(relaxed = true)
    private val jioSaavn: JioSaavnProvider = mockk(relaxed = true)
    private val jamendo: JamendoProvider = mockk(relaxed = true)
    private val piped: PipedProvider = mockk(relaxed = true)
    private val invidious: InvidiousProvider = mockk(relaxed = true)

    private val coordinator = SearchCoordinator(
        songDao = songDao,
        innerTubeXProvider = innerTubeX,
        serverYouTubeProvider = serverYt,
        jioSaavnProvider = jioSaavn,
        jamendoProvider = jamendo,
        pipedProvider = piped,
        invidiousProvider = invidious
    )

    private fun track(id: String, title: String, provider: ProviderId = ProviderId.YOUTUBE_MUSIC) = Track(
        id = id,
        title = title,
        artist = "Arijit Singh",
        album = "Brahmastra",
        durationMs = 240_000L,
        provider = provider,
        youtubeVideoId = id,
        videoType = "ATV"
    )

    @Test
    fun `fast primary in 100ms cancels extras and emits primary only`() = runTest {
        val itxTrack = track("yt_fast_1", "Kesariya")
        coEvery { innerTubeX.search("kesariya", "songs") } coAnswers {
            delay(100)
            listOf(itxTrack)
        }
        coEvery { piped.search("kesariya", "songs") } coAnswers {
            delay(5000)
            listOf(track("piped_slow", "Slow Piped"))
        }

        val emissions = coordinator.search("kesariya", filter = "songs").toList()
        assertEquals(listOf(itxTrack), emissions.last())
        coVerify(exactly = 0) { serverYt.search(any(), any(), any()) }
    }

    @Test
    fun `primary empty + piped returns first non-empty emits piped tracks`() = runTest {
        val pipedTrack = track("piped_1", "Kesariya")
        coEvery { innerTubeX.search("kesariya", "songs") } coAnswers {
            delay(300)
            emptyList()
        }
        coEvery { serverYt.search(any(), any(), any()) } coAnswers {
            delay(1500)
            listOf(track("srv_1", "Kesariya Server"))
        }
        coEvery { piped.search("kesariya", "songs") } coAnswers {
            delay(600)
            listOf(pipedTrack)
        }
        coEvery { invidious.search("kesariya", "songs") } coAnswers {
            delay(900)
            emptyList()
        }

        val emissions = coordinator.search("kesariya", filter = "songs").toList()
        assertTrue(emissions.last().any { it.id == "piped_1" })
    }

    @Test
    fun `primary late non-empty merges with fast extra keeping inner first`() = runTest {
        val itxTrack = track("yt_late", "Kesariya")
        val pipedTrack = track("piped_early", "Deva Deva")
        coEvery { innerTubeX.search("kesariya", "songs") } coAnswers {
            delay(1500)
            listOf(itxTrack)
        }
        coEvery { piped.search("kesariya", "songs") } coAnswers {
            delay(300)
            listOf(pipedTrack)
        }
        coEvery { invidious.search("kesariya", "songs") } returns emptyList()

        val emissions = coordinator.search("kesariya", filter = "songs").toList()
        val finalIds = emissions.last().map { it.id }
        assertTrue(finalIds.contains("yt_late"))
        assertTrue(finalIds.contains("piped_early"))
        assertTrue(finalIds.indexOf("yt_late") < finalIds.indexOf("piped_early"))
    }

    @Test
    fun `all sources empty emits empty`() = runTest {
        coEvery { innerTubeX.search(any(), any()) } returns emptyList()
        coEvery { serverYt.search(any(), any(), any()) } returns emptyList()
        coEvery { piped.search(any(), any()) } returns emptyList()
        coEvery { invidious.search(any(), any()) } returns emptyList()

        val emissions = coordinator.search("unknownquery", filter = "songs").toList()
        assertTrue(emissions.last().isEmpty())
    }

    @Test
    fun `invidious throwing does not block pipeline`() = runTest {
        val itxTrack = track("yt_ok", "Kesariya")
        coEvery { invidious.search(any(), any()) } throws RuntimeException("Invidious down")
        coEvery { innerTubeX.search("kesariya", "songs") } coAnswers {
            delay(1400)
            listOf(itxTrack)
        }
        coEvery { piped.search("kesariya", "songs") } returns emptyList()
        coEvery { serverYt.search(any(), any(), any()) } returns emptyList()

        val emissions = coordinator.search("kesariya", filter = "songs").toList()
        assertEquals(listOf(itxTrack), emissions.last())
    }
}
