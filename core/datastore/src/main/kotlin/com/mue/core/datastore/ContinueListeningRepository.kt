package com.mue.core.datastore

import com.mue.core.database.HomeCacheDao
import com.mue.core.database.toTrack
import com.mue.core.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ContinueListeningRepository @Inject constructor(
    private val homeCacheDao: HomeCacheDao
) {
    companion object {
        private const val SEVEN_DAYS_MS = 7L * 24L * 3600L * 1000L
        private const val MAX_CONTINUE_ITEMS = 10
    }

    fun observeContinue(nowMs: Long = System.currentTimeMillis()): Flow<List<Track>> {
        val minPlayedAt = nowMs - SEVEN_DAYS_MS
        return homeCacheDao.observeContinueCandidates(minPlayedAt)
            .map { rows ->
                rows.distinctBy { it.providerTrackId }
                    .take(MAX_CONTINUE_ITEMS)
                    .map { it.toTrack() }
            }
            .flowOn(Dispatchers.IO)
    }
}
