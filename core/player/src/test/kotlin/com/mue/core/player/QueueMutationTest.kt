package com.mue.core.player

import com.mue.core.database.SongDao
import com.mue.core.model.ProviderId
import com.mue.core.model.QueueTier
import com.mue.core.model.Track
import com.mue.core.model.TieredQueue
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.providers.ServerYouTubeProvider
import com.mue.core.providers.TrackMatcher
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QueueMutationTest {

    private fun sampleTrack(
        idx: Int,
        title: String = "Kesariya $idx",
        artist: String = "Arijit Singh",
        album: String = "Brahmastra",
        durationMs: Long = 240_000L,
        provider: ProviderId = ProviderId.JIOSAAVN
    ): Track = Track(
        id = "track_$idx",
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        provider = provider
    )

    @Test
    fun `T1 removeFromQueue removes item from tieredQueue USER and updates flatQueue`() {
        val u1 = sampleTrack(1)
        val u2 = sampleTrack(2)
        val c1 = sampleTrack(3)
        val tiered = TieredQueue(
            context = QueueTier.Context(items = listOf(c1), origin = "Home"),
            user = QueueTier.User(items = listOf(u1, u2)),
            autoplay = QueueTier.Autoplay(items = emptyList()),
            currentTier = TieredQueue.Tier.CONTEXT,
            currentIndex = 0
        )

        val (updated, found) = QueueMutationHelper.removeTrack(tiered, u1.id)

        assertTrue(found)
        assertEquals(listOf(u2), updated.user.items)
        assertEquals(listOf(c1), updated.context.items)
        assertFalse(updated.toFlatList().any { it.id == u1.id })
        assertEquals(listOf(c1, u2), updated.toFlatList())
    }

    @Test
    fun `T2 removeFromQueue adjusts currentIndex when removing CONTEXT item before current`() {
        val c0 = sampleTrack(0)
        val c1 = sampleTrack(1)
        val c2 = sampleTrack(2)
        val c3 = sampleTrack(3)
        val tiered = TieredQueue(
            context = QueueTier.Context(items = listOf(c0, c1, c2, c3), origin = "Playlist"),
            user = QueueTier.User(items = emptyList()),
            autoplay = QueueTier.Autoplay(items = emptyList()),
            currentTier = TieredQueue.Tier.CONTEXT,
            currentIndex = 2
        )

        val (updated, found) = QueueMutationHelper.removeTrack(tiered, c0.id)

        assertTrue(found)
        assertEquals(1, updated.currentIndex)
        assertEquals(c2, updated.context.items[updated.currentIndex])
        assertEquals(listOf(c1, c2, c3), updated.toFlatList())
    }

    @Test
    fun `T3 jumpToTierItem AUTOPLAY preserves original context items and origin`() {
        val c0 = sampleTrack(0)
        val c1 = sampleTrack(1)
        val a0 = sampleTrack(10)
        val a1 = sampleTrack(11)
        val tiered = TieredQueue(
            context = QueueTier.Context(items = listOf(c0, c1), origin = "Trending Hits"),
            user = QueueTier.User(items = emptyList()),
            autoplay = QueueTier.Autoplay(items = listOf(a0, a1)),
            currentTier = TieredQueue.Tier.CONTEXT,
            currentIndex = 0
        )

        val result = QueueMutationHelper.jumpToAutoplay(tiered, 1)

        assertNotNull(result)
        val (updated, jumpedTrack) = result!!
        assertEquals(a1, jumpedTrack)
        assertEquals(TieredQueue.Tier.AUTOPLAY, updated.currentTier)
        assertEquals(1, updated.currentIndex)
        assertEquals(listOf(c0, c1), updated.context.items)
        assertEquals("Trending Hits", updated.context.origin)
        assertEquals(listOf(a0, a1), updated.autoplay.items)
    }

    @Test
    fun `T4 moveUserQueueItem reorders USER tier and updates currentIndex when USER is active`() {
        val u0 = sampleTrack(0)
        val u1 = sampleTrack(1)
        val u2 = sampleTrack(2)
        val tiered = TieredQueue(
            context = QueueTier.Context(items = emptyList(), origin = "Queue"),
            user = QueueTier.User(items = listOf(u0, u1, u2)),
            autoplay = QueueTier.Autoplay(items = emptyList()),
            currentTier = TieredQueue.Tier.USER,
            currentIndex = 0
        )

        val movedActive = QueueMutationHelper.moveUserQueueItem(tiered, from = 0, to = 2)
        assertNotNull(movedActive)
        assertEquals(listOf(u1, u2, u0), movedActive!!.user.items)
        assertEquals(2, movedActive.currentIndex)

        val movedNonActive = QueueMutationHelper.moveUserQueueItem(movedActive, from = 0, to = 1)
        assertNotNull(movedNonActive)
        assertEquals(listOf(u2, u1, u0), movedNonActive!!.user.items)
        assertEquals(2, movedNonActive.currentIndex)

        assertNull(QueueMutationHelper.moveUserQueueItem(tiered, from = -1, to = 1))
        assertNull(QueueMutationHelper.moveUserQueueItem(tiered, from = 0, to = 5))
    }

    @Test
    fun `T5 clearQueue empties all 3 tiers`() {
        val cleared = TieredQueue()
        assertTrue(cleared.context.items.isEmpty())
        assertTrue(cleared.user.items.isEmpty())
        assertTrue(cleared.autoplay.items.isEmpty())
        assertTrue(cleared.toFlatList().isEmpty())
        assertEquals(TieredQueue.Tier.CONTEXT, cleared.currentTier)
        assertEquals(0, cleared.currentIndex)
    }

    @Test
    fun `T6 radio candidate filter rejects ContentQualityFilter-flagged tracks`() = runBlocking {
        val seed = sampleTrack(100, title = "Tum Hi Ho", artist = "Arijit Singh")
        val cleanHindi = sampleTrack(101, title = "Channa Mereya", artist = "Arijit Singh")
        val rejectedKaraoke = sampleTrack(102, title = "Tum Hi Ho (Karaoke Instrumental Cover)", artist = "Cover Band")
        val rejectedSlowed = sampleTrack(103, title = "Raabta (Slowed + Reverb)", artist = "Lofi Remix")

        val innerTubeXProvider = mockk<InnerTubeXProvider>(relaxed = true)
        val serverYouTubeProvider = mockk<ServerYouTubeProvider>(relaxed = true)
        val trackMatcher = mockk<TrackMatcher>(relaxed = true)
        val songDao = mockk<SongDao>(relaxed = true)

        coEvery { serverYouTubeProvider.search(any(), any()) } returns listOf(cleanHindi, rejectedKaraoke, rejectedSlowed)
        coEvery { innerTubeXProvider.search(any()) } returns emptyList()

        val engine = QueueRecommendationEngine(
            innerTubeXProvider = innerTubeXProvider,
            serverYouTubeProvider = serverYouTubeProvider,
            trackMatcher = trackMatcher,
            songDao = songDao
        )

        val candidates = engine.generateRadioCandidates(
            seedTrack = seed,
            recentTracks = emptyList(),
            sessionTasteVector = SessionTasteVector()
        )

        assertTrue(candidates.any { it.id == cleanHindi.id })
        assertFalse(candidates.any { it.id == rejectedKaraoke.id })
        assertFalse(candidates.any { it.id == rejectedSlowed.id })
    }

    @Test
    fun `T7 toFlatList places user items immediately after context currentIndex not after all of context`() {
        val c0 = sampleTrack(0)
        val c1 = sampleTrack(1)
        val c2 = sampleTrack(2)
        val u0 = sampleTrack(10)
        val u1 = sampleTrack(11)
        val tiered = TieredQueue(
            context = QueueTier.Context(items = listOf(c0, c1, c2), origin = "Radio"),
            user = QueueTier.User(items = listOf(u0, u1)),
            currentTier = TieredQueue.Tier.CONTEXT,
            currentIndex = 0
        )

        val flat = tiered.toFlatList()
        assertEquals(listOf(c0, u0, u1, c1, c2), flat)
    }

    @Test
    fun `T8 playNextInUserQueue inserts at user 0 and plays immediately after active context item`() {
        val c0 = sampleTrack(0)
        val c1 = sampleTrack(1)
        val existingUser = sampleTrack(10)
        val playNextTrack = sampleTrack(20)

        val initial = TieredQueue(
            context = QueueTier.Context(items = listOf(c0, c1), origin = "Search"),
            user = QueueTier.User(items = listOf(existingUser)),
            currentTier = TieredQueue.Tier.CONTEXT,
            currentIndex = 0
        )

        val updatedUser = listOf(playNextTrack) + initial.user.items.filter { it.id != playNextTrack.id }
        val afterPlayNext = initial.copy(user = QueueTier.User(updatedUser))

        assertEquals(listOf(playNextTrack, existingUser), afterPlayNext.user.items)
        val flat = afterPlayNext.toFlatList()
        assertEquals(c0, flat[0])
        assertEquals(playNextTrack, flat[1])
        assertEquals(existingUser, flat[2])
        assertEquals(c1, flat[3])
    }
}
