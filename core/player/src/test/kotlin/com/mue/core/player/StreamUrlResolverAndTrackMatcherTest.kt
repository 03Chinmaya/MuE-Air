package com.mue.core.player

import android.content.Context
import com.mue.core.common.storage.AudioCacheManager
import com.mue.core.datastore.SettingsDataStore
import com.mue.core.model.PlaybackSource
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.providers.JamendoProvider
import com.mue.core.providers.JioSaavnProvider
import com.mue.core.providers.ServerYouTubeProvider
import com.mue.core.providers.TrackMatcher as JioSaavnTrackMatcher
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StreamUrlResolverAndTrackMatcherTest {

    private fun makeResolver(
        downloadManager: DownloadManager = mockk(relaxed = true),
        audioCacheManager: AudioCacheManager = mockk(relaxed = true),
        settingsDataStore: SettingsDataStore = mockk(relaxed = true),
        jamendoProvider: JamendoProvider = mockk(relaxed = true),
        jioMatcher: JioSaavnTrackMatcher = mockk(relaxed = true),
        jioSaavnProvider: JioSaavnProvider = mockk(relaxed = true),
        innerTubeXProvider: InnerTubeXProvider = mockk(relaxed = true),
        serverYouTubeProvider: ServerYouTubeProvider = mockk(relaxed = true)
    ): StreamUrlResolver {
        val context = mockk<Context>(relaxed = true)
        coEvery { downloadManager.getDownloadedPath(any()) } returns null
        coEvery { audioCacheManager.getCachedPath(any()) } returns null
        every { settingsDataStore.streamingQualityFlow } returns flowOf("Auto")
        every { settingsDataStore.losslessAudioFlow } returns flowOf(false)
        return StreamUrlResolver(
            context = context,
            downloadManager = downloadManager,
            audioCacheManager = audioCacheManager,
            settingsDataStore = settingsDataStore,
            jamendoProvider = jamendoProvider,
            trackMatcher = jioMatcher,
            jioSaavnProvider = jioSaavnProvider,
            innerTubeXProvider = innerTubeXProvider,
            serverYouTubeProvider = serverYouTubeProvider
        )
    }

    @Test
    fun `jiosaavn track resolves directly without touching jamendo or youtube`() = runBlocking {
        val jamendoProvider = mockk<JamendoProvider>(relaxed = true)
        val jioSaavnProvider = mockk<JioSaavnProvider>(relaxed = true)
        val serverYouTubeProvider = mockk<ServerYouTubeProvider>(relaxed = true)

        val track = Track(
            id = "KGfDrbWe",
            title = "Kesariya",
            artist = "Pritam, Arijit Singh",
            album = "Brahmastra",
            durationMs = 268000L,
            provider = ProviderId.JIOSAAVN,
            youtubeVideoId = null
        )

        coEvery { jioSaavnProvider.getPlaybackSource(track, "Auto") } returns PlaybackSource(
            streamUrl = "https://aac.saavncdn.com/423/kesariya_320.mp4",
            format = "AAC",
            provider = ProviderId.JIOSAAVN
        )

        val resolver = makeResolver(
            jamendoProvider = jamendoProvider,
            jioSaavnProvider = jioSaavnProvider,
            serverYouTubeProvider = serverYouTubeProvider
        )
        val url = resolver.resolve(track)
        assertEquals("https://aac.saavncdn.com/423/kesariya_320.mp4", url)
        coVerify(exactly = 0) { jamendoProvider.search(any()) }
        coVerify(exactly = 0) { jamendoProvider.getPlaybackSource(any()) }
        coVerify(exactly = 0) { serverYouTubeProvider.getPlaybackSource(any(), any()) }
    }

    @Test
    fun `when jiosaavn and youtube fail, jamendo runs strictly last and applies ContentQualityFilter`() = runBlocking {
        val jamendoProvider = mockk<JamendoProvider>(relaxed = true)
        val jioSaavnProvider = mockk<JioSaavnProvider>(relaxed = true)
        val innerTubeXProvider = mockk<InnerTubeXProvider>(relaxed = true)
        val serverYouTubeProvider = mockk<ServerYouTubeProvider>(relaxed = true)

        val track = Track(
            id = "yt_12345678",
            title = "Sunrise Echo",
            artist = "Nova",
            album = "Horizon",
            durationMs = 200000L,
            provider = ProviderId.YOUTUBE_MUSIC,
            youtubeVideoId = "abcdefghijk"
        )

        // Simulate JioSaavn 404/empty + YouTube failures
        coEvery { jioSaavnProvider.getPlaybackSource(any(), any()) } returns null
        coEvery { jioSaavnProvider.queryTracks(any()) } returns emptyList()
        coEvery { innerTubeXProvider.streamUrl(any()) } returns null
        coEvery { serverYouTubeProvider.getPlaybackSource(any(), any()) } returns null

        // Return a karaoke/cover Jamendo track that must be rejected, followed by clean exact match
        val rejectedCover = Track(
            id = "jam_cover",
            title = "Sunrise Echo (Karaoke Cover)",
            artist = "Nova",
            album = "Covers",
            durationMs = 200000L,
            provider = ProviderId.JAMENDO
        )
        val cleanExact = Track(
            id = "jam_clean",
            title = "Sunrise Echo",
            artist = "Nova",
            album = "Horizon",
            durationMs = 200000L,
            provider = ProviderId.JAMENDO
        )
        coEvery { jamendoProvider.search(any()) } returns listOf(rejectedCover, cleanExact)
        coEvery { jamendoProvider.getPlaybackSource(cleanExact) } returns PlaybackSource(
            streamUrl = "https://mp3d.jamendo.com/download/track/jam_clean/mp32",
            format = "FLAC",
            provider = ProviderId.JAMENDO
        )

        val resolver = makeResolver(
            jamendoProvider = jamendoProvider,
            jioSaavnProvider = jioSaavnProvider,
            innerTubeXProvider = innerTubeXProvider,
            serverYouTubeProvider = serverYouTubeProvider
        )
        val resolvedUrl = resolver.resolve(track)
        assertEquals("https://mp3d.jamendo.com/download/track/jam_clean/mp32", resolvedUrl)

        coVerifyOrder {
            jioSaavnProvider.getPlaybackSource(any(), any())
            innerTubeXProvider.streamUrl("abcdefghijk")
            serverYouTubeProvider.getPlaybackSource(any(), any())
            jamendoProvider.search(any())
            jamendoProvider.getPlaybackSource(cleanExact)
        }
        coVerify(exactly = 0) { jamendoProvider.getPlaybackSource(rejectedCover) }
    }

    @Test
    fun `jamendo strict similarity rejects wrong cover when title or artist diverges`() = runBlocking {
        val jamendoProvider = mockk<JamendoProvider>(relaxed = true)
        val wrongCover = Track(
            id = "jam_wrong",
            title = "Kesariya Lofi Instrumental Tribute",
            artist = "Random Producer",
            album = "Beats",
            durationMs = 150000L,
            provider = ProviderId.JAMENDO
        )
        coEvery { jamendoProvider.search(any()) } returns listOf(wrongCover)
        val target = Track(
            id = "KGfDrbWe",
            title = "Kesariya",
            artist = "Pritam, Arijit Singh",
            album = "Brahmastra",
            durationMs = 268000L,
            provider = ProviderId.JIOSAAVN
        )
        val resolver = makeResolver(jamendoProvider = jamendoProvider)
        val url = resolver.resolve(target)
        assertNull(url)
        coVerify(exactly = 0) { jamendoProvider.getPlaybackSource(wrongCover) }
    }

    @Test
    fun `trackMatcher resolves videoId with duration tolerance and caches in LRU`() = runBlocking {
        val innerTubeXProvider = mockk<InnerTubeXProvider>(relaxed = true)
        val serverYouTubeProvider = mockk<ServerYouTubeProvider>(relaxed = true)
        val matcher = TrackMatcher(innerTubeXProvider, serverYouTubeProvider)

        val target = Track(
            id = "jio_k1",
            title = "Kesariya",
            artist = "Pritam, Arijit Singh",
            album = "Brahmastra",
            durationMs = 268000L,
            provider = ProviderId.JIOSAAVN,
            youtubeVideoId = null
        )
        val badDuration = Track(
            id = "yt_wrong_dur",
            title = "Kesariya",
            artist = "Pritam",
            durationMs = 310000L,
            provider = ProviderId.YOUTUBE_MUSIC,
            youtubeVideoId = "BddP6PYo2gs_bad",
            videoType = "OMV"
        )
        val bestMatch = Track(
            id = "yt_exact",
            title = "Kesariya",
            artist = "Pritam, Arijit Singh",
            durationMs = 269000L,
            provider = ProviderId.YOUTUBE_MUSIC,
            youtubeVideoId = "BddP6PYo2gs",
            videoType = "ATV"
        )
        coEvery { innerTubeXProvider.search(any()) } returns listOf(badDuration, bestMatch)

        val first = matcher.resolveVideoId(target)
        val second = matcher.resolveVideoId(target)
        assertEquals("BddP6PYo2gs", first)
        assertEquals("BddP6PYo2gs", second)
        coVerify(exactly = 1) { innerTubeXProvider.search(any()) }
    }
}
