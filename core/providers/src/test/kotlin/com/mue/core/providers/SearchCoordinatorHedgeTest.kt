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

class SearchCoordinatorHedgeTest {

    private val songDao: SongDao = mockk {
        every { searchSongs(any()) } returns flowOf(emptyList())
        coEvery { insertAll(any()) } returns Unit
    }
    private val innerTubeX: InnerTubeXProvider = mockk(relaxed = true)
    private val serverYt: ServerYouTubeProvider = mockk(relaxed = true)
    private val jioSaavn: JioSaavnProvider = mockk(relaxed = true)
    private val jamendo: JamendoProvider = mockk(relaxed = true)

    private val coordinator = SearchCoordinator(
        songDao = songDao,
        innerTubeXProvider = innerTubeX,
        serverYouTubeProvider = serverYt,
        jioSaavnProvider = jioSaavn,
        jamendoProvider = jamendo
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
    fun `fast InnerTubeX primary skips server fallback and emits primary tracks`() = runTest {
        val itxTrack = track("yt_1", "Kesariya")
        coEvery { innerTubeX.search("kesariya", "songs") } coAnswers {
            delay(100)
            listOf(itxTrack)
        }

        val emissions = coordinator.search("kesariya", filter = "songs").toList()
        assertTrue(emissions.isNotEmpty())
        assertEquals(listOf(itxTrack), emissions.last())
        coVerify(exactly = 0) { serverYt.search(any(), any(), any()) }
    }

    @Test
    fun `empty InnerTubeX triggers server fallback and emits server tracks`() = runTest {
        val srvTrack = track("srv_1", "Kesariya")
        coEvery { innerTubeX.search("kesariya", "songs") } coAnswers {
            delay(50)
            emptyList()
        }
        coEvery { serverYt.search("kesariya", "songs", "youtubei") } coAnswers {
            delay(100)
            listOf(srvTrack)
        }

        val emissions = coordinator.search("kesariya", filter = "songs").toList()
        assertTrue(emissions.isNotEmpty())
        assertEquals(listOf(srvTrack), emissions.last())
    }
}
