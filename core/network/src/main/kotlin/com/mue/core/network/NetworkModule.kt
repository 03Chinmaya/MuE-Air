package com.mue.core.network

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    @Named("default")
    fun provideDefaultHttpClient(factory: HttpClientFactory): HttpClient = factory.createDefault()

    @Provides
    @Singleton
    @Named("fast")
    fun provideFastHttpClient(factory: HttpClientFactory): HttpClient = factory.createFast()

    @Provides
    @Singleton
    fun provideHttpClient(@Named("default") defaultClient: HttpClient): HttpClient = defaultClient

    @Provides
    @Singleton
    fun provideListenApiClient(httpClient: HttpClient): ListenApiClient = ListenApiClient(httpClient)
}

