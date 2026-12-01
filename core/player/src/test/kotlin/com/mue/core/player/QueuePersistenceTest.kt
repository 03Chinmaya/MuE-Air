package com.mue.core.player

import com.mue.core.model.MAX_QUEUE_SIZE
import com.mue.core.model.ProviderId
import com.mue.core.model.QueueTier
import com.mue.core.model.TieredQueue
import com.mue.core.model.TieredQueueSnapshot
import com.mue.core.model.Track
import com.mue.core.model.toSnapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QueuePersistenceTest {

    private fun sampleTrack(idx: Int, provider: ProviderId = ProviderId.JIOSAAVN): Track = Track(
        id = "track_$idx",
        title = "Title $idx",
        artist = "Artist $idx",
        album = "Album $idx",
        durationMs = 200_000L + idx * 1000L,
        provider = provider
    )

    @Test
    fun `toSnapshot caps each tier at MAX_QUEUE_SIZE and preserves tier index and origin`() {
        val context = (0 until 150).map { sampleTrack(it) }
        val user = (200 until 320).map { sampleTrack(it) }
        val autoplay = (400 until 530).map { sampleTrack(it) }
        val tiered = TieredQueue(
            context = QueueTier.Context(items = context, origin = "Top Charts"),
            user = QueueTier.User(items = user),
            autoplay = QueueTier.Autoplay(items = autoplay),
            currentTier = TieredQueue.Tier.CONTEXT,
            currentIndex = 3
        )

        val now = 1_700_000_000_000L
        val snapshot = tiered.toSnapshot(savedAt = now)
        val encoded = TieredQueueSnapshot.encode(snapshot)
        val restored = QueuePersistenceHelper.validateAndRestoreTieredSnapshot(encoded, nowMs = now + 5_000L)

        assertTrue(restored is TieredRestoreResult.Valid)
        val valid = restored as TieredRestoreResult.Valid
        assertEquals(MAX_QUEUE_SIZE, valid.tieredQueue.context.items.size)
        assertEquals(MAX_QUEUE_SIZE, valid.tieredQueue.user.items.size)
        assertEquals(MAX_QUEUE_SIZE, valid.tieredQueue.autoplay.items.size)
        assertEquals(TieredQueue.Tier.CONTEXT, valid.tieredQueue.currentTier)
        assertEquals(3, valid.tieredQueue.currentIndex)
        assertEquals("Top Charts", valid.tieredQueue.context.origin)
        assertEquals("track_3", valid.currentTrack.id)
        assertEquals(0L, valid.ageDays)
    }

    @Test
    fun `restore supports USER and AUTOPLAY tiers accurately`() {
        val now = 1_700_000_000_000L
        val tiered = TieredQueue(
            context = QueueTier.Context(items = listOf(sampleTrack(1)), origin = "Search"),
            user = QueueTier.User(items = listOf(sampleTrack(10), sampleTrack(11))),
            autoplay = QueueTier.Autoplay(items = listOf(sampleTrack(20), sampleTrack(21), sampleTrack(22))),
            currentTier = TieredQueue.Tier.AUTOPLAY,
            currentIndex = 2
        )
        val encoded = TieredQueueSnapshot.encode(tiered.toSnapshot(savedAt = now))
        val restored = QueuePersistenceHelper.validateAndRestoreTieredSnapshot(encoded, nowMs = now + 10_000L)

        assertTrue(restored is TieredRestoreResult.Valid)
        val valid = restored as TieredRestoreResult.Valid
        assertEquals(TieredQueue.Tier.AUTOPLAY, valid.tieredQueue.currentTier)
        assertEquals(2, valid.tieredQueue.currentIndex)
        assertEquals("track_22", valid.currentTrack.id)
        assertEquals(listOf("track_10", "track_11"), valid.tieredQueue.user.items.map { it.id })
    }

    @Test
    fun `restore rejects snapshot older than 7 days`() {
        val now = 1_700_000_000_000L
        val staleSavedAt = now - (8L * 24L * 60L * 60L * 1000L)
        val tiered = TieredQueue(
            context = QueueTier.Context(items = listOf(sampleTrack(1)), origin = "Home"),
            currentTier = TieredQueue.Tier.CONTEXT,
            currentIndex = 0
        )
        val encoded = TieredQueueSnapshot.encode(tiered.toSnapshot(savedAt = staleSavedAt))
        val restored = QueuePersistenceHelper.validateAndRestoreTieredSnapshot(encoded, nowMs = now)

        assertTrue(restored is TieredRestoreResult.Invalid)
        assertEquals("expired", (restored as TieredRestoreResult.Invalid).reason)
    }

    @Test
    fun `restore rejects invalid tier and out of bounds index`() {
        val now = 1_700_000_000_000L
        val badTier = TieredQueueSnapshot(
            contextItems = listOf(sampleTrack(1)),
            userItems = emptyList(),
            autoplayItems = emptyList(),
            currentTier = "BOGUS",
            currentIndex = 0,
            savedAt = now
        )
        val badTierResult = QueuePersistenceHelper.validateAndRestoreTieredSnapshot(
            TieredQueueSnapshot.encode(badTier),
            nowMs = now
        )
        assertTrue(badTierResult is TieredRestoreResult.Invalid)
        assertEquals("invalid_tier", (badTierResult as TieredRestoreResult.Invalid).reason)

        // General fromSnapshot falls back safely to CONTEXT per spec 1.4
        assertEquals(TieredQueue.Tier.CONTEXT, TieredQueueSnapshot.fromSnapshot(badTier).currentTier)

        val badIndex = TieredQueueSnapshot(
            contextItems = listOf(sampleTrack(1)),
            userItems = emptyList(),
            autoplayItems = emptyList(),
            currentTier = "CONTEXT",
            currentIndex = 5,
            savedAt = now
        )
        val badIndexResult = QueuePersistenceHelper.validateAndRestoreTieredSnapshot(
            TieredQueueSnapshot.encode(badIndex),
            nowMs = now
        )
        assertTrue(badIndexResult is TieredRestoreResult.Invalid)
        assertEquals("index_out_of_bounds", (badIndexResult as TieredRestoreResult.Invalid).reason)
    }

    @Test
    fun `restore handles missing or corrupt json and enforces 200-track legacy threshold`() {
        assertEquals(
            "missing",
            (QueuePersistenceHelper.validateAndRestoreTieredSnapshot(null) as TieredRestoreResult.Invalid).reason
        )
        assertEquals(
            "corrupt_json",
            (QueuePersistenceHelper.validateAndRestoreTieredSnapshot("{bad json") as TieredRestoreResult.Invalid).reason
        )
        assertTrue(QueuePersistenceHelper.shouldAcceptLegacyQueueCount(100))
        assertTrue(QueuePersistenceHelper.shouldAcceptLegacyQueueCount(200))
        assertFalse(QueuePersistenceHelper.shouldAcceptLegacyQueueCount(201))
    }
}
