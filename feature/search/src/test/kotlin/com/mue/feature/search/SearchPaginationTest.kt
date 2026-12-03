package com.mue.feature.search

import android.content.Context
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
import com.mue.core.providers.PagedResult
import com.mue.core.providers.SearchCoordinator
import com.mue.core.providers.SearchSuggestionEngine
import com.mue.core.providers.ServerYouTubeProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchPaginationTest {

    private lateinit var searchCoordinator: SearchCoordinator
    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var viewModel: SearchViewModel

    private fun track(id: String, provider: ProviderId = ProviderId.YOUTUBE_MUSIC) = Track(
        id = id,
        title = "Title $id",
        artist = "Artist $id",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000L,
        provider = provider,
        youtubeVideoId = id
    )

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkStatic(android.os.SystemClock::class)
        every { android.os.SystemClock.elapsedRealtime() } returns 0L
        mockkStatic(android.util.Log::class)
        every { android.util.Log.d(any(), any()) } returns 0
        mockkConstructor(android.util.LruCache::class)
        every { anyConstructed<android.util.LruCache<Any, Any>>().get(any()) } returns null
        every { anyConstructed<android.util.LruCache<Any, Any>>().put(any(), any()) } returns null
        every { anyConstructed<android.util.LruCache<Any, Any>>().remove(any()) } returns null

        searchCoordinator = mockk(relaxed = true)
        networkMonitor = mockk(relaxed = true)
        every { networkMonitor.isOnline() } returns true

        val playerController = mockk<PlayerController>(relaxed = true)
        every { playerController.state } returns MutableStateFlow(PlaybackState())

        val searchHistoryRepository = mockk<SearchHistoryRepository>(relaxed = true)
        every { searchHistoryRepository.getRecentSearches() } returns flowOf(emptyList())

        val settingsDataStore = mockk<SettingsDataStore>(relaxed = true)
        every { settingsDataStore.searchMoodGenreFilterFlow } returns flowOf("")
        every { settingsDataStore.searchLanguageFilterFlow } returns flowOf("")
        every { settingsDataStore.searchAutoCorrectFlow } returns flowOf(false)
        every { settingsDataStore.searchBlockLowRelevanceFlow } returns flowOf(false)

        val artistApiClient = mockk<ArtistApiClient>(relaxed = true)
        coEvery { artistApiClient.searchArtists(any()) } returns Result.success(emptyList())

        viewModel = SearchViewModel(
            searchCoordinator = searchCoordinator,
            searchSuggestionEngine = mockk<SearchSuggestionEngine>(relaxed = true),
            innerTubeXProvider = mockk<InnerTubeXProvider>(relaxed = true),
            serverYouTubeProvider = mockk<ServerYouTubeProvider>(relaxed = true),
            playerController = playerController,
            trackLinkResolver = mockk<TrackLinkResolver>(relaxed = true),
            searchHistoryRepository = searchHistoryRepository,
            artistApiClient = artistApiClient,
            secureStore = mockk<SecureStore>(relaxed = true),
            settingsDataStore = settingsDataStore,
            networkMonitor = networkMonitor,
            context = mockk<Context>(relaxed = true)
        )
    }

    @AfterEach
    fun tearDown() {
        unmockkConstructor(android.util.LruCache::class)
        unmockkStatic(android.os.SystemClock::class)
        unmockkStatic(android.util.Log::class)
        Dispatchers.resetMain()
    }

    private fun kotlinx.coroutines.test.TestScope.seedSongsPage1(
        token: String? = "tok_page_2",
        winner: String = "innertubex"
    ) {
        val page1 = listOf(track("s1"), track("s2"))
        val paged = PagedResult(page1, winner, if (token != null) mapOf("songs" to token) else emptyMap())
        every { searchCoordinator.searchPaged("arijit", null) } returns flowOf(paged)
        every { searchCoordinator.searchPaged("arijit", "songs") } returns flowOf(paged)
        viewModel.onQueryChange("arijit")
        advanceUntilIdle()
        viewModel.onCategorySelect(SearchCategory.SONGS)
        advanceUntilIdle()
    }

    @Test
    fun `T1 loadMore appends deduplicated items`() = runTest {
        seedSongsPage1()
        coEvery {
            searchCoordinator.loadMore("arijit", "songs", "innertubex", "tok_page_2")
        } returns PagedResult(
            items = listOf(track("s2"), track("s3")),
            winnerProvider = "innertubex",
            continuations = mapOf("songs" to "tok_page_3")
        )

        viewModel.loadMore(SearchCategory.SONGS)
        advanceUntilIdle()

        val songs = viewModel.uiState.value.songs
        assertEquals(listOf("s1", "s2", "s3"), songs.map { it.id })
        val page = viewModel.uiState.value.pages[SearchCategory.SONGS]!!
        assertEquals("tok_page_3", page.continuation)
        assertTrue(page.hasMore)
    }

    @Test
    fun `T2 isLoadingMore guard prevents double-fire while request is in-flight`() = runTest {
        seedSongsPage1()
        val gate = CompletableDeferred<PagedResult>()
        coEvery {
            searchCoordinator.loadMore("arijit", "songs", "innertubex", "tok_page_2")
        } coAnswers { gate.await() }

        viewModel.loadMore(SearchCategory.SONGS)
        assertTrue(viewModel.uiState.value.pages[SearchCategory.SONGS]!!.isLoadingMore)
        viewModel.loadMore(SearchCategory.SONGS)

        gate.complete(PagedResult(listOf(track("s3")), "innertubex", mapOf("songs" to null)))
        advanceUntilIdle()

        coVerify(exactly = 1) {
            searchCoordinator.loadMore("arijit", "songs", "innertubex", "tok_page_2")
        }
        assertFalse(viewModel.uiState.value.pages[SearchCategory.SONGS]!!.isLoadingMore)
    }

    @Test
    fun `T3 hasMore=false stops further loadMore calls`() = runTest {
        seedSongsPage1(token = null)

        viewModel.loadMore(SearchCategory.SONGS)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.pages[SearchCategory.SONGS]!!.hasMore)
        coVerify(exactly = 0) { searchCoordinator.loadMore(any(), any(), any(), any()) }
    }

    @Test
    fun `T4 winnerProvider is preserved across loadMore calls`() = runTest {
        seedSongsPage1(token = "srv_tok_2", winner = "server-youtubei")
        coEvery {
            searchCoordinator.loadMore("arijit", "songs", "server-youtubei", "srv_tok_2")
        } returns PagedResult(
            items = listOf(track("s3")),
            winnerProvider = "server-youtubei",
            continuations = mapOf("songs" to "srv_tok_3")
        )
        coEvery {
            searchCoordinator.loadMore("arijit", "songs", "server-youtubei", "srv_tok_3")
        } returns PagedResult(
            items = listOf(track("s4")),
            winnerProvider = "server-youtubei",
            continuations = emptyMap()
        )

        viewModel.loadMore(SearchCategory.SONGS)
        advanceUntilIdle()
        viewModel.loadMore(SearchCategory.SONGS)
        advanceUntilIdle()

        assertEquals("server-youtubei", viewModel.uiState.value.pages[SearchCategory.SONGS]!!.winnerProvider)
        coVerify(exactly = 0) { searchCoordinator.loadMore(any(), any(), "innertubex", any()) }
    }

    @Test
    fun `T5 query change resets all CategoryPages`() = runTest {
        seedSongsPage1()
        assertTrue(viewModel.uiState.value.pages.isNotEmpty())

        viewModel.onQueryChange("")
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.pages.isEmpty())
    }

    @Test
    fun `T6 artists hasMore is false in this phase`() = runTest {
        viewModel.onQueryChange("arijit")
        viewModel.onCategorySelect(SearchCategory.ARTISTS)
        advanceUntilIdle()

        val artistsPage = viewModel.uiState.value.pages[SearchCategory.ARTISTS]!!
        assertFalse(artistsPage.hasMore)
        assertEquals(null, artistsPage.continuation)
        coVerify(exactly = 0) { searchCoordinator.loadMore(any(), "artists", any(), any()) }
    }
}
