package com.mue.core.player

import com.mue.core.database.SongDao
import com.mue.core.model.PlaybackRepeatMode
import com.mue.core.model.ProviderId
import com.mue.core.model.QueueTier
import com.mue.core.model.TieredQueue
import com.mue.core.model.TieredQueueSnapshot
import com.mue.core.model.Track
import com.mue.core.model.toSnapshot
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.providers.ServerYouTubeProvider
import com.mue.core.providers.TrackMatcher
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QueueEndBehaviorTest {

    private fun track(
        id: String,
        title: String,
        artist: String = "Artist",
        provider: ProviderId = ProviderId.YOUTUBE_MUSIC
    ): Track = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Album",
        durationMs = 200_000L,
        provider = provider,
        youtubeVideoId = id
    )

    @Test
    fun `T1 top-up retry schedules backoff and resets attempt on subsequent success`() = runBlocking {
        assertEquals(2_000L, TopUpRetryHelper.nextRetryDelayMs(0))
        assertEquals(5_000L, TopUpRetryHelper.nextRetryDelayMs(1))
        assertEquals(12_000L, TopUpRetryHelper.nextRetryDelayMs(2))

        val innerTube = mockk<InnerTubeXProvider>(relaxed = true)
        val serverYt = mockk<ServerYouTubeProvider>(relaxed = true)
        val matcher = mockk<TrackMatcher>(relaxed = true)
        val songDao = mockk<SongDao>(relaxed = true)
        coEvery { matcher.match(any()) } answers { firstArg() }

        var calls = 0
        coEvery { innerTube.getRadioPlaylist(any()) } answers {
            calls++
            if (calls == 1) throw RuntimeException("Transient network error")
            listOf(track("rec_1", "Next Song", "Arijit Singh"))
        }

        val engine = QueueRecommendationEngine(innerTube, serverYt, matcher, songDao)
        val seed = track("seed_1", "Kesariya", "Arijit Singh")

        val firstAttempt = engine.generateRadioCandidates(seed)
        assertTrue(firstAttempt.isEmpty())

        val secondAttempt = engine.generateRadioCandidates(seed)
        assertEquals(1, secondAttempt.size)
        assertEquals("rec_1", secondAttempt.first().id)
    }

    @Test
    fun `T2 retry exhaustion stops scheduling after MAX_TOPUP_RETRY failed attempts`() {
        for (attempt in 0 until TopUpRetryHelper.MAX_TOPUP_RETRY) {
            assertTrue(TopUpRetryHelper.nextRetryDelayMs(attempt) != null)
        }
        assertNull(TopUpRetryHelper.nextRetryDelayMs(TopUpRetryHelper.MAX_TOPUP_RETRY))
        assertNull(TopUpRetryHelper.nextRetryDelayMs(TopUpRetryHelper.MAX_TOPUP_RETRY + 1))
    }

    @Test
    fun `T3 true exhaustion with empty radio and repeat OFF resolves to PAUSE_AND_REWIND`() {
        val action = TopUpRetryHelper.resolveEndOfQueueAction(
            repeatMode = PlaybackRepeatMode.OFF,
            queueSize = 1,
            currentIndex = 0,
            hasNextMediaItem = false
        )
        assertEquals(EndOfQueueAction.PAUSE_AND_REWIND, action)

        val nextAction = TopUpRetryHelper.resolveEndOfQueueAction(
            repeatMode = PlaybackRepeatMode.OFF,
            queueSize = 3,
            currentIndex = 0,
            hasNextMediaItem = false
        )
        assertEquals(EndOfQueueAction.SKIP_TO_NEXT, nextAction)
    }

    @Test
    fun `T4 like boost increases likedArtists and ranks liked artist higher in next batch`() = runBlocking {
        val taste = SessionTasteVector().like("Kuldeep Pattanaik")
        assertEquals(1, taste.likedArtists["kuldeep pattanaik"])

        val innerTube = mockk<InnerTubeXProvider>(relaxed = true)
        val serverYt = mockk<ServerYouTubeProvider>(relaxed = true)
        val matcher = mockk<TrackMatcher>(relaxed = true)
        val songDao = mockk<SongDao>(relaxed = true)
        coEvery { matcher.match(any()) } answers { firstArg() }

        val other = track("o_1", "Other Track", "Other Singer")
        val liked = track("k_1", "Odia Track", "Kuldeep Pattanaik")
        coEvery { innerTube.getRadioPlaylist(any()) } returns listOf(other, liked)

        val engine = QueueRecommendationEngine(innerTube, serverYt, matcher, songDao)
        val seed = track("s_1", "Seed Song", "Different Singer")
        val results = engine.generateRadioCandidates(seed, sessionTasteVector = taste)

        assertEquals(listOf("k_1", "o_1"), results.map { it.id })
    }

    @Test
    fun `T5 appendRadioTopUp updates context immediately for synchronous snapshot persist`() {
        val seed = track("s_1", "Mu Tumara", "Kuldeep Pattanaik")
        val initial = QueueMutationHelper.clearOnSeed(seed, "Search")
        val batch = listOf(track("r_1", "Kala Megha", "Kuldeep Pattanaik"))

        val updated = QueueMutationHelper.appendRadioTopUp(initial, batch)
        val encoded = TieredQueueSnapshot.encode(updated.toSnapshot())
        val restored = QueuePersistenceHelper.validateAndRestoreTieredSnapshot(encoded)

        assertTrue(restored is TieredRestoreResult.Valid)
        val valid = restored as TieredRestoreResult.Valid
        assertEquals(listOf("s_1", "r_1"), valid.tieredQueue.context.items.map { it.id })
        assertTrue(valid.tieredQueue.autoplay.items.isEmpty())
    }
}
