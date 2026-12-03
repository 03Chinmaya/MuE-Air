package com.mue.core.player

import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CachePolicyRegistryTest {

    @Test
    fun `search track is cached immediately on first play`() {
        val registry = CachePolicyRegistry()
        registry.setPlayCount("track_search", 1)
        registry.markForceCache("track_search")

        assertTrue(registry.shouldCache("track_search"))
    }

    @Test
    fun `home track is not cached on first play and cached on second play`() {
        val registry = CachePolicyRegistry()
        registry.setPlayCount("track_home", 1)
        assertFalse(registry.shouldCache("track_home"))

        registry.setPlayCount("track_home", 2)
        assertTrue(registry.shouldCache("track_home"))
    }

    @Test
    fun `blank or null track id is never cached`() {
        val registry = CachePolicyRegistry()
        assertFalse(registry.shouldCache(null))
        assertFalse(registry.shouldCache(""))
        assertFalse(registry.shouldCache("   "))
    }

    @Test
    fun `lru evictor removes oldest span when limit exceeded and notifies when resource empty`() {
        val evictor = DynamicLruCacheEvictor()
        evictor.setInitialMaxBytes(100L)
        val evictedKeys = mutableListOf<String>()
        evictor.onResourceEvicted = { evictedKeys.add(it) }

        val spanOld = CacheSpan("old_song", 0L, 60L, 1000L, null)
        val spanNew = CacheSpan("new_song", 0L, 60L, 2000L, null)

        val cache = mockk<Cache>(relaxed = true)
        every { cache.getCachedSpans("old_song") } returns java.util.TreeSet()
        every { cache.removeSpan(spanOld) } answers {
            evictor.onSpanRemoved(cache, spanOld)
        }

        evictor.onSpanAdded(cache, spanOld)
        evictor.onSpanAdded(cache, spanNew)

        verify { cache.removeSpan(spanOld) }
        assertTrue(evictedKeys.contains("old_song"))
    }
}
