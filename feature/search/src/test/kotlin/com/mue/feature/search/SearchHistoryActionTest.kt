package com.mue.feature.search

import android.content.Context
import com.mue.core.datastore.SearchHistoryItem
import com.mue.core.datastore.SearchHistoryRepository
import com.mue.core.datastore.SecureStore
import com.mue.core.datastore.SettingsDataStore
import com.mue.core.model.PlaybackState
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.network.ArtistApiClient
import com.mue.core.network.NetworkMonitor
import com.mue.core.player.PlayerController
import com.mue.core.player.TrackLinkResolver
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.providers.SearchCoordinator
import com.mue.core.providers.SearchSuggestionEngine
import com.mue.core.providers.ServerYouTubeProvider
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import io.mockk.verify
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchHistoryActionTest {

    private lateinit var playerController: PlayerController
    private lateinit var searchHistoryRepository: SearchHistoryRepository
    private lateinit var viewModel: SearchViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkStatic(android.os.SystemClock::class)
        every { android.os.SystemClock.elapsedRealtime() } returns 0L
        mockkStatic(android.util.Log::class)
        every { android.util.Log.d(any(), any()) } returns 0
        mockkConstructor(android.util.LruCache::class)
        every { anyConstructed<android.util.LruCache<Any, Any>>().get(any()) } returns null
        playerController = mockk(relaxed = true)
        every { playerController.state } returns MutableStateFlow(PlaybackState())

        searchHistoryRepository = mockk(relaxed = true)
        every { searchHistoryRepository.getRecentSearches() } returns flowOf(emptyList())

        val settingsDataStore = mockk<SettingsDataStore>(relaxed = true)
        every { settingsDataStore.searchMoodGenreFilterFlow } returns flowOf("")
        every { settingsDataStore.searchLanguageFilterFlow } returns flowOf("")
        every { settingsDataStore.searchAutoCorrectFlow } returns flowOf(false)
        every { settingsDataStore.searchBlockLowRelevanceFlow } returns flowOf(false)

        val networkMonitor = mockk<NetworkMonitor>(relaxed = true)
        every { networkMonitor.isOnline() } returns false

        val context = mockk<Context>(relaxed = true)
        viewModel = SearchViewModel(
            searchCoordinator = mockk<SearchCoordinator>(relaxed = true),
            searchSuggestionEngine = mockk<SearchSuggestionEngine>(relaxed = true),
            innerTubeXProvider = mockk<InnerTubeXProvider>(relaxed = true),
            serverYouTubeProvider = mockk<ServerYouTubeProvider>(relaxed = true),
            playerController = playerController,
            trackLinkResolver = mockk<TrackLinkResolver>(relaxed = true),
            searchHistoryRepository = searchHistoryRepository,
            artistApiClient = mockk<ArtistApiClient>(relaxed = true),
            secureStore = mockk<SecureStore>(relaxed = true),
            settingsDataStore = settingsDataStore,
            networkMonitor = networkMonitor,
            context = context
        )
    }

    @AfterEach
    fun tearDown() {
        unmockkConstructor(android.util.LruCache::class)
        unmockkStatic(android.os.SystemClock::class)
        unmockkStatic(android.util.Log::class)
        Dispatchers.resetMain()
    }

    @Test
    fun `T6 onHistoryItemClick track plays via playerController and emits no navEvent`() = runTest {
        val track = Track(
            id = "vid1",
            title = "Mu Tumara",
            artist = "Kuldeep Pattanaik",
            album = "",
            artworkUrl = null,
            durationMs = 180000L,
            provider = ProviderId.YOUTUBE_MUSIC,
            youtubeVideoId = "vid1"
        )
        val item = SearchHistoryItem(
            query = "vid1",
            type = "track",
            title = track.title,
            subtitle = track.artist,
            id = "vid1",
            track = track
        )

        viewModel.onHistoryItemClick(item)

        assertNull(viewModel.navEvents.value)
        verify { playerController.playTrack(track) }
    }

    @Test
    fun `T7 onHistoryItemClick album emits ALBUM SearchNavEvent`() = runTest {
        val item = SearchHistoryItem(
            query = "album a1",
            type = "album",
            title = "Album A1",
            subtitle = "Album",
            id = "A1"
        )

        viewModel.onHistoryItemClick(item)

        assertEquals(SearchNavEvent(SearchNavEvent.Kind.ALBUM, "A1"), viewModel.navEvents.value)
    }

    @Test
    fun `T8 onHistoryItemClick artist emits ARTIST SearchNavEvent`() = runTest {
        val item = SearchHistoryItem(
            query = "arijit singh",
            type = "artist",
            title = "Arijit Singh",
            subtitle = "Artist",
            id = "UC123"
        )

        viewModel.onHistoryItemClick(item)

        assertEquals(SearchNavEvent(SearchNavEvent.Kind.ARTIST, "UC123"), viewModel.navEvents.value)
    }

    @Test
    fun `T9 onHistoryItemClick playlist emits PLAYLIST SearchNavEvent`() = runTest {
        val item = SearchHistoryItem(
            query = "best of",
            type = "playlist",
            title = "Best Of",
            subtitle = "Playlist",
            id = "PL99"
        )

        viewModel.onHistoryItemClick(item)

        assertEquals(SearchNavEvent(SearchNavEvent.Kind.PLAYLIST, "PL99"), viewModel.navEvents.value)
    }

    @Test
    fun `T10 onHistoryItemClick query falls back to submitSearch`() = runTest {
        val item = SearchHistoryItem(
            query = "mu tumara",
            type = "query",
            title = "Mu Tumara",
            subtitle = "Search",
            id = "mu tumara"
        )

        viewModel.onHistoryItemClick(item)

        assertNull(viewModel.navEvents.value)
        assertEquals("Mu Tumara", viewModel.query.value)
        coVerify {
            searchHistoryRepository.addSearch(
                query = "Mu Tumara",
                type = "query",
                artworkUrl = null,
                title = "Mu Tumara",
                subtitle = "Search",
                id = "mu tumara"
            )
        }
    }

    @Test
    fun `T12 removeHistoryItem calls repository removeItem with type and id`() = runTest {
        val item = SearchHistoryItem(
            query = "mu tumara",
            type = "track",
            title = "Mu Tumara",
            subtitle = "Kuldeep Pattanaik",
            id = "vid1"
        )

        viewModel.removeHistoryItem(item)

        coVerify(exactly = 1) {
            searchHistoryRepository.removeItem("track", "vid1")
        }
    }
}
