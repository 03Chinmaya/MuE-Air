package com.mue.core.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DownloadManager as Media3DownloadManager
import com.mue.core.database.AudioCacheDao
import com.mue.core.database.AudioCacheEntity
import com.mue.core.database.SongDao
import com.mue.core.datastore.SettingsDataStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CachePolicyRegistry @Inject constructor() {
    private val forceCacheKeys = ConcurrentHashMap<String, Boolean>()
    private val playCounts = ConcurrentHashMap<String, Int>()

    fun markForceCache(songId: String) {
        if (songId.isNotBlank()) {
            forceCacheKeys[songId] = true
        }
    }

    fun setPlayCount(songId: String, count: Int) {
        if (songId.isNotBlank()) {
            playCounts[songId] = count
        }
    }

    fun shouldCache(songId: String?): Boolean {
        if (songId.isNullOrBlank()) return false
        if (forceCacheKeys[songId] == true) return true
        return (playCounts[songId] ?: 0) >= 2
    }

    fun clear() {
        forceCacheKeys.clear()
        playCounts.clear()
    }
}

@OptIn(UnstableApi::class)
@Module
@InstallIn(SingletonComponent::class)
object MediaCacheModule {

    const val DEFAULT_CACHE_SIZE_BYTES = 200 * 1024 * 1024L // 200 MB

    @Provides
    @Singleton
    fun provideDatabaseProvider(
        @ApplicationContext context: Context
    ): DatabaseProvider {
        return StandaloneDatabaseProvider(context)
    }

    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Provides
    @Singleton
    fun provideDynamicLruCacheEvictor(): DynamicLruCacheEvictor {
        return DynamicLruCacheEvictor()
    }

    @Provides
    @Singleton
    fun provideSimpleCache(
        @ApplicationContext context: Context,
        databaseProvider: DatabaseProvider,
        evictor: DynamicLruCacheEvictor,
        settingsDataStore: SettingsDataStore,
        audioCacheDao: AudioCacheDao
    ): SimpleCache {
        val cacheDir = File(context.cacheDir, "media_cache").apply { mkdirs() }
        evictor.onResourceEvicted = { songId ->
            cacheScope.launch {
                runCatching { audioCacheDao.deleteBySongId(songId) }
            }
        }
        evictor.onResourceTouched = { songId ->
            cacheScope.launch {
                runCatching { audioCacheDao.touch(songId) }
            }
        }
        evictor.onResourceCached = { songId, cachedBytes ->
            cacheScope.launch {
                runCatching {
                    audioCacheDao.insert(
                        AudioCacheEntity(
                            songId = songId,
                            filePath = cacheDir.absolutePath,
                            fileSize = cachedBytes,
                            lastAccessedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }
        val simpleCache = SimpleCache(cacheDir, evictor, databaseProvider)
        cacheScope.launch {
            settingsDataStore.cacheLimitMbFlow.collect { mb ->
                evictor.updateMaxBytes(mb * 1024L * 1024L, simpleCache)
            }
        }
        return simpleCache
    }

    @Provides
    @Singleton
    fun provideUpstreamDataSourceFactory(
        @ApplicationContext context: Context
    ): DataSource.Factory {
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)
        return DefaultDataSource.Factory(context, httpDataSourceFactory)
    }

    @Provides
    @Singleton
    fun provideCacheDataSourceFactory(
        @ApplicationContext context: Context,
        simpleCache: SimpleCache,
        upstreamFactory: DataSource.Factory,
        songDao: SongDao,
        audioCacheDao: AudioCacheDao,
        cachePolicyRegistry: CachePolicyRegistry
    ): CacheDataSource.Factory {
        val cacheDirPath = File(context.cacheDir, "media_cache").absolutePath
        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setCacheWriteDataSinkFactory(
                ConditionalCacheDataSinkFactory(
                    cache = simpleCache,
                    songDao = songDao,
                    audioCacheDao = audioCacheDao,
                    cachePolicyRegistry = cachePolicyRegistry,
                    cacheDirPath = cacheDirPath,
                    cacheScope = cacheScope
                )
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    private class ConditionalCacheDataSinkFactory(
        private val cache: Cache,
        private val songDao: SongDao,
        private val audioCacheDao: AudioCacheDao,
        private val cachePolicyRegistry: CachePolicyRegistry,
        private val cacheDirPath: String,
        private val cacheScope: CoroutineScope
    ) : DataSink.Factory {

        init {
            cacheScope.launch {
                runCatching {
                    songDao.getTop21MostPlayed().collect { songs ->
                        for (song in songs) {
                            cachePolicyRegistry.setPlayCount(song.id, song.playCount)
                        }
                    }
                }
            }
        }

        override fun createDataSink(): DataSink {
            return object : DataSink {
                private val delegate = CacheDataSink(cache, CacheDataSink.DEFAULT_FRAGMENT_SIZE)
                private var shouldCache = false
                private var currentKey: String? = null

                override fun open(dataSpec: DataSpec) {
                    val key = dataSpec.key
                    currentKey = key
                    shouldCache = cachePolicyRegistry.shouldCache(key)
                    if (!shouldCache && !key.isNullOrBlank()) {
                        cacheScope.launch {
                            runCatching { songDao.getPlayCount(key) }.getOrNull()?.let { count ->
                                cachePolicyRegistry.setPlayCount(key, count)
                            }
                        }
                    }
                    if (shouldCache) {
                        delegate.open(dataSpec)
                    }
                }

                override fun write(buffer: ByteArray, offset: Int, length: Int) {
                    if (shouldCache) {
                        delegate.write(buffer, offset, length)
                    }
                }

                override fun close() {
                    if (shouldCache) {
                        delegate.close()
                        val key = currentKey
                        if (!key.isNullOrBlank()) {
                            cacheScope.launch {
                                runCatching {
                                    val cachedBytes = cache.getCachedSpans(key).sumOf { it.length }
                                    if (cachedBytes > 0L) {
                                        audioCacheDao.insert(
                                            AudioCacheEntity(
                                                songId = key,
                                                filePath = cacheDirPath,
                                                fileSize = cachedBytes,
                                                lastAccessedAt = System.currentTimeMillis()
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    currentKey = null
                }
            }
        }
    }

    @Provides
    @Singleton
    fun provideMedia3DownloadManager(
        @ApplicationContext context: Context,
        databaseProvider: DatabaseProvider,
        simpleCache: SimpleCache,
        upstreamFactory: DataSource.Factory
    ): Media3DownloadManager {
        val executor = Executors.newFixedThreadPool(2)
        return Media3DownloadManager(
            context,
            databaseProvider,
            simpleCache,
            upstreamFactory,
            executor
        ).apply {
            maxParallelDownloads = 3
        }
    }
}

