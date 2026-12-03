package com.mue.core.player

import com.mue.core.database.SongDao
import com.mue.core.model.ProviderId
import com.mue.core.model.QueueTier
import com.mue.core.model.TieredQueue
import com.mue.core.model.Track
import com.mue.core.providers.ContentQualityFilter
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.providers.ServerYouTubeProvider
import com.mue.core.providers.TrackMatcher
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QueueRecommendationEngineTest {

    private fun track(
        id: String,
        title: String,
        artist: String = "Kuldeep Pattanaik",
        provider: ProviderId = ProviderId.YOUTUBE_MUSIC,
        language: String? = null,
        youtubeVideoId: String? = id,
        albumId: String? = null,
        year: Int? = 2024
    ): Track = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Album",
        durationMs = 210_000L,
        provider = provider,
        youtubeVideoId = youtubeVideoId,
        language = language,
        albumId = albumId,
        year = year
    )

    private fun makeEngine(
        innerTube: InnerTubeXProvider = mockk(relaxed = true),
        serverYt: ServerYouTubeProvider = mockk(relaxed = true),
        matcher: TrackMatcher = mockk(relaxed = true),
        songDao: SongDao = mockk(relaxed = true)
    ): QueueRecommendationEngine {
        coEvery { matcher.match(any()) } answers { firstArg() }
        return QueueRecommendationEngine(
            innerTubeXProvider = innerTube,
            serverYouTubeProvider = serverYt,
            trackMatcher = matcher,
            songDao = songDao
        )
    }

    @Test
    fun `T1 strict priority places Step A results before Step B without interleaving`() = runBlocking {
        val innerTube = mockk<InnerTubeXProvider>(relaxed = true)
        val seed = track(id = "seed1234567", title = "Mu Tumara", artist = "Kuldeep Pattanaik", language = "Odia")
        val stepA = (1..5).map { i -> track(id = "a_$i", title = "Radio $i", artist = "Other Artist $i") }
        val stepB = (1..4).map { i -> track(id = "b_$i", title = "Artist Song $i", artist = "Kuldeep Pattanaik") }

        coEvery { innerTube.getRadioPlaylist(any()) } returns stepA
        coEvery { innerTube.getArtist(any()) } returns stepB

        val engine = makeEngine(innerTube = innerTube)
        val result = engine.generateRadioResult(seed)

        assertEquals("RDAMVM", result.sourceStep)
        assertEquals(9, result.tracks.size)
        val firstFiveIds = result.tracks.take(5).map { it.id }
        val nextFourIds = result.tracks.drop(5).map { it.id }
        assertTrue(firstFiveIds.all { it.startsWith("a_") })
        assertTrue(nextFourIds.all { it.startsWith("b_") })
    }

    @Test
    fun `T2 early stop skips Steps B to E when Step A returns 20 unique items`() = runBlocking {
        val innerTube = mockk<InnerTubeXProvider>(relaxed = true)
        val seed = track(
            id = "seed1234567",
            title = "Kesariya",
            artist = "Arijit Singh",
            albumId = "MPREb_123",
            language = "Hindi"
        )
        val stepA = (1..20).map { i -> track(id = "ra_$i", title = "Hindi Hit $i", artist = "Artist $i") }

        coEvery { innerTube.getRadioPlaylist(any()) } returns stepA

        val engine = makeEngine(innerTube = innerTube)
        val result = engine.generateRadioResult(seed)

        assertEquals(20, result.tracks.size)
        coVerify(exactly = 0) { innerTube.getArtist(any()) }
        coVerify(exactly = 0) { innerTube.getAlbum(any()) }
        coVerify(exactly = 0) { innerTube.search(any(), any()) }
    }

    @Test
    fun `T3 clearOnSeed wipes stale autoplay and user tiers and resets context`() {
        val oldSeed = track(id = "old_1", title = "Old Song", artist = "Old Artist")
        val newSeed = track(id = "new_1", title = "Mu Tumara", artist = "Kuldeep Pattanaik")
        val cleared = QueueMutationHelper.clearOnSeed(newSeed, "Search")

        assertEquals(listOf(newSeed), cleared.context.items)
        assertTrue(cleared.autoplay.items.isEmpty())
        assertTrue(cleared.user.items.isEmpty())
        assertEquals(TieredQueue.Tier.CONTEXT, cleared.currentTier)
        assertEquals(0, cleared.currentIndex)
        assertFalse(cleared.toFlatList().any { it.id == oldSeed.id })
    }

    @Test
    fun `T4 top-up triggers at remainingCount less than 5 and appends to context`() {
        val cTracks = (1..4).map { i -> track(id = "c_$i", title = "Context $i") }
        val tq = TieredQueue(
            context = QueueTier.Context(items = cTracks, origin = "Search"),
            currentTier = TieredQueue.Tier.CONTEXT,
            currentIndex = 0
        )
        assertTrue(QueueMutationHelper.shouldTriggerTopUp(tq, "c_1"))

        val topUpBatch = (5..9).map { i -> track(id = "c_$i", title = "Context $i") }
        val updated = QueueMutationHelper.appendRadioTopUp(tq, topUpBatch)

        assertEquals(9, updated.context.items.size)
        assertTrue(updated.autoplay.items.isEmpty())
        assertFalse(QueueMutationHelper.shouldTriggerTopUp(updated, "c_1"))
    }

    @Test
    fun `T5 dedup across top-ups prevents re-appending earlier track by id or dedupeKey`() {
        val existing1 = track(id = "c_1", title = "Mu Tumara", artist = "Kuldeep Pattanaik")
        val existing2 = track(id = "c_2", title = "Sathire", artist = "Kuldeep Pattanaik")
        val tq = TieredQueue(context = QueueTier.Context(items = listOf(existing1, existing2), origin = "Search"))

        val dupById = track(id = "c_1", title = "Mu Tumara", artist = "Kuldeep Pattanaik")
        val dupByKey = track(id = "yt_dup", title = "Sathire (Official Video)", artist = "Kuldeep Pattanaik")
        val fresh = track(id = "c_3", title = "Nua Sakala", artist = "Kuldeep Pattanaik")

        val updated = QueueMutationHelper.appendRadioTopUp(tq, listOf(dupById, dupByKey, fresh))
        assertEquals(listOf(existing1, existing2, fresh), updated.context.items)
    }

    @Test
    fun `T6 relaxed filter accepts RDAMVM candidate with null language when seed is regional`() {
        val seed = track(
            id = "jio_mutumara",
            title = "Mu Tumara",
            artist = "Kuldeep Pattanaik & Geetishree Jena",
            provider = ProviderId.JIOSAAVN,
            language = "Odia",
            youtubeVideoId = null
        )
        val rdamvmCandidate = track(
            id = "yt_odia_1",
            title = "To Prema Mo Jibana",
            artist = "Regional Singer",
            provider = ProviderId.YOUTUBE_MUSIC,
            language = null
        )

        assertTrue(ContentQualityFilter.isAcceptableForSeed(rdamvmCandidate, seed))
    }

    @Test
    fun `T7 junk filter blocks CJK podcast and karaoke markers`() {
        val seed = track(id = "s_1", title = "Kesariya", artist = "Arijit Singh", language = "Hindi")
        val cjkTrack = track(id = "j_1", title = "マルディグラ インディアン", artist = "Bo Gumbos")
        val podcastTrack = track(id = "j_2", title = "Crime Patrol Podcast", artist = "Prince Sam Philips")
        val karaokeTrack = track(id = "j_3", title = "Kesariya Karaoke Instrumental", artist = "Band")

        assertFalse(ContentQualityFilter.isAcceptableForSeed(cjkTrack, seed))
        assertFalse(ContentQualityFilter.isAcceptableForSeed(podcastTrack, seed))
        assertTrue(ContentQualityFilter.shouldReject(karaokeTrack))
    }

    @Test
    fun `T8 user override tier is preserved when radio top-up appends to context`() {
        val c1 = track(id = "c_1", title = "Seed")
        val u1 = track(id = "u_1", title = "Play Next Song", artist = "User Pick")
        val tq = TieredQueue(
            context = QueueTier.Context(items = listOf(c1), origin = "Search"),
            user = QueueTier.User(items = listOf(u1))
        )
        val topUp = listOf(track(id = "c_2", title = "Radio Next"))
        val updated = QueueMutationHelper.appendRadioTopUp(tq, topUp)

        assertEquals(listOf(c1, topUp.first()), updated.context.items)
        assertEquals(listOf(u1), updated.user.items)
    }
}
