package com.mue.core.datastore

import android.content.ContextWrapper
import com.mue.core.database.SearchHistoryDao
import com.mue.core.database.SearchHistoryEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class SearchHistoryDedupTest {

    private class FakeSearchHistoryDao : SearchHistoryDao {
        private val store = LinkedHashMap<Pair<String, String>, SearchHistoryEntity>()
        private val flow = MutableStateFlow<List<SearchHistoryEntity>>(emptyList())

        private fun typeWeight(type: String): Int = when (type) {
            "track", "album", "artist", "playlist" -> 2
            else -> 1
        }

        private fun sortedSnapshot(): List<SearchHistoryEntity> =
            store.values.sortedWith(
                compareByDescending<SearchHistoryEntity> { typeWeight(it.type) }
                    .thenByDescending { it.lastPlayedAt }
            )

        private fun emit() {
            flow.value = sortedSnapshot().take(20)
        }

        override fun observeRecent(): Flow<List<SearchHistoryEntity>> = flow

        override suspend fun upsert(item: SearchHistoryEntity) {
            store[item.type to item.id] = item
            emit()
        }

        override suspend fun remove(q: String) {
            val keys = store.entries.filter { it.value.query == q }.map { it.key }
            keys.forEach { store.remove(it) }
            emit()
        }

        override suspend fun removeByKey(type: String, id: String) {
            store.remove(type to id)
            emit()
        }

        override suspend fun deleteByTypeAndId(type: String, id: String) {
            removeByKey(type, id)
        }

        override suspend fun clear() {
            store.clear()
            emit()
        }

        override suspend fun count(): Int = store.size

        override suspend fun trimTo20() {
            val keep = sortedSnapshot().take(20).map { it.type to it.id }.toSet()
            val toDrop = store.keys.filter { it !in keep }
            toDrop.forEach { store.remove(it) }
            emit()
        }

        fun allRows(): List<SearchHistoryEntity> = sortedSnapshot()
    }

    private lateinit var dao: FakeSearchHistoryDao
    private lateinit var repo: SearchHistoryRepository

    @BeforeEach
    fun setUp() {
        dao = FakeSearchHistoryDao()
        repo = SearchHistoryRepository(ContextWrapper(null), dao)
    }

    @Test
    fun `T1 whitespace and punctuation variants of same query dedup to 1 row`() = runBlocking {
        repo.addSearch("Mu Tumara", "query", id = "mu tumara")
        repo.addSearch("mu  tumara", "query", id = "mu tumara")
        repo.addSearch("  Mu Tumara! ", "query", id = "mu tumara")

        val rows = dao.allRows()
        assertEquals(1, rows.size)
        assertEquals("query", rows.first().type)
        assertEquals("mu tumara", rows.first().id)
    }

    @Test
    fun `T2 same track inserted twice dedups to 1 row`() = runBlocking {
        repo.addSearch("Mu Tumara", "track", id = "vid1")
        repo.addSearch("Mu Tumara", "track", id = "vid1")

        val rows = dao.allRows()
        assertEquals(1, rows.size)
        assertEquals("track" to "vid1", rows.first().type to rows.first().id)
    }

    @Test
    fun `T3 composite key allows same id across different types`() = runBlocking {
        repo.addSearch("X", "album", id = "a1")
        repo.addSearch("X", "artist", id = "a1")

        val rows = dao.allRows()
        assertEquals(2, rows.size)
        assertEquals(setOf("album" to "a1", "artist" to "a1"), rows.map { it.type to it.id }.toSet())
    }

    @Test
    fun `T4 observeRecent orders entity rows before query rows`() = runBlocking {
        repo.addSearch("Entity Album", "album", id = "alb1")
        Thread.sleep(5)
        repo.addSearch("Fresh Text Query", "query", id = "fresh text query")

        val recent = repo.getRecentSearches().first()
        assertEquals(2, recent.size)
        assertEquals("album", recent[0].type)
        assertEquals("query", recent[1].type)
    }

    @Test
    fun `T5 trimTo20 drops oldest query row before any entity row`() = runBlocking {
        // Insert 1 entity row first (oldest timestamp)
        repo.addSearch("Important Artist", "artist", id = "UC1")
        Thread.sleep(5)
        // Insert 20 query rows (newer timestamps)
        for (i in 1..20) {
            repo.addSearch("query $i", "query", id = "query $i")
            Thread.sleep(2)
        }

        val rows = dao.allRows()
        assertEquals(20, rows.size)
        assertTrue(rows.any { it.type == "artist" && it.id == "UC1" })
        assertTrue(rows.none { it.type == "query" && it.id == "query 1" })
    }

    @Test
    fun `T11 removeItem deletes only matching (type, id) row`() = runBlocking {
        repo.addSearch("Mu Tumara", "query", id = "mu tumara")
        repo.addSearch("Mu Tumara", "track", id = "vid1")
        assertEquals(2, dao.allRows().size)

        repo.removeItem(type = "track", id = "vid1")
        val afterTrackRemove = dao.allRows()
        assertEquals(1, afterTrackRemove.size)
        assertEquals("query" to "mu tumara", afterTrackRemove.first().type to afterTrackRemove.first().id)

        repo.addSearch("Mu Tumara", "track", id = "vid1")
        repo.removeItem(type = "query", id = "mu tumara")
        val afterQueryRemove = dao.allRows()
        assertEquals(1, afterQueryRemove.size)
        assertEquals("track" to "vid1", afterQueryRemove.first().type to afterQueryRemove.first().id)
    }
}
