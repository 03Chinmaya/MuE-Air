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
import javax.inject.Singleton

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
        settingsDataStore: SettingsDataStore
    ): SimpleCache {
        val cacheDir = File(context.cacheDir, "media_cache").apply { mkdirs() }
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
        simpleCache: SimpleCache,
        upstreamFactory: DataSource.Factory,
        songDao: SongDao
    ): CacheDataSource.Factory {
        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setCacheWriteDataSinkFactory(ConditionalCacheDataSinkFactory(simpleCache, songDao, cacheScope))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    private class ConditionalCacheDataSinkFactory(
        private val cache: Cache,
        private val songDao: SongDao,
        private val cacheScope: CoroutineScope
    ) : DataSink.Factory {
        private val playCounts = ConcurrentHashMap<String, Int>()

        init {
            cacheScope.launch {
                runCatching {
                    songDao.getTop21MostPlayed().collect { songs ->
                        for (song in songs) {
                            playCounts[song.id] = song.playCount
                        }
                    }
                }
            }
        }

        override fun createDataSink(): DataSink {
            return object : DataSink {
                private val delegate = CacheDataSink(cache, CacheDataSink.DEFAULT_FRAGMENT_SIZE)
                private var shouldCache = false

                override fun open(dataSpec: DataSpec) {
                    val key = dataSpec.key
                    val playCount = if (!key.isNullOrBlank()) {
                        playCounts[key] ?: 0.also {
                            cacheScope.launch {
                                runCatching { songDao.getPlayCount(key) }.getOrNull()?.let { count ->
                                    playCounts[key] = count
                                }
                            }
                        }
                    } else 0
                    shouldCache = playCount >= 2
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
                    }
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

