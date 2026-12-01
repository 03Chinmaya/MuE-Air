package com.mue.core.providers

import java.util.concurrent.atomic.AtomicReference

enum class Kind {
    MOOD,
    GENRE
}

data class MoodGenreItem(
    val label: String,
    val params: String,
    val kind: Kind
)

data class MoodGenreCatalog(
    val moods: List<MoodGenreItem>,
    val genres: List<MoodGenreItem>,
    val fetchedAt: Long
)

object MoodGenreCache {
    private val cache = AtomicReference<MoodGenreCatalog?>(null)
    private const val TTL_MS = 24 * 60 * 60 * 1000L

    fun get(nowMs: Long = System.currentTimeMillis()): MoodGenreCatalog? {
        val current = cache.get() ?: return null
        if (current.moods.isEmpty() && current.genres.isEmpty()) return null
        if (nowMs - current.fetchedAt > TTL_MS) return null
        return current
    }

    fun getStale(): MoodGenreCatalog? {
        val current = cache.get() ?: return null
        if (current.moods.isEmpty() && current.genres.isEmpty()) return null
        return current
    }

    fun put(catalog: MoodGenreCatalog) {
        if (catalog.moods.isNotEmpty() || catalog.genres.isNotEmpty()) {
            cache.set(catalog)
        }
    }

    fun clear() {
        cache.set(null)
    }
}
