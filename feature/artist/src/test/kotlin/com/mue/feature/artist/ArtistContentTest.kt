package com.mue.feature.artist

import androidx.lifecycle.SavedStateHandle
import com.mue.core.artist.ArtistService
import com.mue.core.network.ArtistAlbumDto
import com.mue.core.network.ArtistApiClient
import com.mue.core.network.ArtistDetailDto
import com.mue.core.network.ArtistPlaylistDto
import com.mue.core.network.ArtistTrackDto
import com.mue.core.player.PlayerController
import com.mue.core.providers.InnerTubeXProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArtistContentTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `T1 partitionAlbums separates album and null into full while ep and single go to singlesEps`() {
        val input = listOf(
            ArtistAlbumDto(id = "a1", title = "Full Album", type = "album"),
            ArtistAlbumDto(id = "e1", title = "Mini EP", type = "ep"),
            ArtistAlbumDto(id = "s1", title = "Hit Single", type = "single"),
            ArtistAlbumDto(id = "a2", title = "Untyped Album", type = null)
        )
        val (full, singlesEps) = ArtistResolutionHelper.partitionAlbums(input)
        assertEquals(listOf("a1", "a2"), full.map { it.id })
        assertEquals(listOf("e1", "s1"), singlesEps.map { it.id })
    }

    @Test
    fun `T2 partitionAlbums empty input returns both empty`() {
        val (full, singlesEps) = ArtistResolutionHelper.partitionAlbums(emptyList())
        assertTrue(full.isEmpty())
        assertTrue(singlesEps.isEmpty())
    }

    @Test
    fun `T3 partitionAlbums mixed preserves order`() {
        val input = listOf(
            ArtistAlbumDto(id = "s1", title = "S1", type = "SINGLE"),
            ArtistAlbumDto(id = "a1", title = "A1", type = "Album"),
            ArtistAlbumDto(id = "e1", title = "E1", type = "EP"),
            ArtistAlbumDto(id = "a2", title = "A2", type = "album"),
            ArtistAlbumDto(id = "s2", title = "S2", type = "single")
        )
        val (full, singlesEps) = ArtistResolutionHelper.partitionAlbums(input)
        assertEquals(listOf("a1", "a2"), full.map { it.id })
        assertEquals(listOf("s1", "e1", "s2"), singlesEps.map { it.id })
    }

    @Test
    fun `T4 getArtistPlaylists returns Result failure on network error`() = runTest {
        val apiClient = mockk<ArtistApiClient>()
        coEvery { apiClient.getArtistPlaylists("UC123") } returns Result.failure(RuntimeException("timeout"))
        val service = ArtistService(apiClient, mockk(relaxed = true))

        val result = service.getArtistPlaylists("UC123")
        assertTrue(result.isFailure)
        assertEquals("timeout", result.exceptionOrNull()?.message)
    }

    @Test
    fun `T5 ViewModel resets playlists to empty on new loadArtist call`() = runTest {
        val artistService = mockk<ArtistService>(relaxed = true)
        every { artistService.isFollowing("UC123") } returns flowOf(false)
        val sampleTracks = List(3) { i ->
            ArtistTrackDto(id = "t$i", videoId = "v$i", title = "Song $i", artist = "Artist")
        }
        coEvery { artistService.getArtistDetails("UC123") } returnsMany listOf(
            Result.success(ArtistDetailDto(id = "UC123", name = "Artist", topTracks = sampleTracks)),
            Result.success(ArtistDetailDto(id = "UC123", name = "Artist", topTracks = sampleTracks))
        )
        coEvery { artistService.getArtistVideos("UC123") } returns Result.success(emptyList())
        coEvery { artistService.getArtistPlaylists("UC123") } returnsMany listOf(
            Result.success(listOf(ArtistPlaylistDto(id = "PL1", title = "Best Of"))),
            Result.failure(RuntimeException("network down"))
        )

        val playerController = mockk<PlayerController>(relaxed = true)
        every { playerController.state } returns MutableStateFlow(mockk(relaxed = true))
        val innerTubeX = mockk<InnerTubeXProvider>(relaxed = true)
        coEvery { innerTubeX.getArtist(any()) } returns emptyList()

        val vm = ArtistViewModel(
            savedStateHandle = SavedStateHandle(mapOf("artistId" to "UC123")),
            artistService = artistService,
            artistApiClient = mockk(relaxed = true),
            playerController = playerController,
            innerTubeXProvider = innerTubeX
        )

        assertEquals(listOf("PL1"), vm.playlists.value.map { it.id })

        vm.loadArtist()
        assertTrue(vm.playlists.value.isEmpty())
    }
}
