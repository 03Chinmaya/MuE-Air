package com.mue.core.network

import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Low-latency JioSaavn suggestion client talking to Hono `/api/jiosaavn/autocomplete`
 * and `/api/jiosaavn/search` using the fast OkHttp-backed Ktor client.
 */
@Singleton
class JioSaavnApiClient @Inject constructor(
    @Named("fast") private val httpClient: HttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun autocomplete(query: String): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()

        runCatching {
            val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())
            NetworkConfig.executeWithFallback("/api/jiosaavn/autocomplete?q=$encoded") { fullUrl ->
                val response = httpClient.get(fullUrl)
                if (!response.status.isSuccess()) return@executeWithFallback emptyList()
                val root = json.parseToJsonElement(response.bodyAsText()).jsonObject
                val array = root["suggestions"]?.jsonArray ?: return@executeWithFallback emptyList()
                array.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                    .filter { it.isNotBlank() }
                    .take(5)
            }
        }.getOrDefault(emptyList())
    }

    suspend fun suggestTracks(query: String, limit: Int = 5): List<Track> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2 || limit <= 0) return@withContext emptyList()

        runCatching {
            val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())
            NetworkConfig.executeWithFallback("/api/jiosaavn/search?q=$encoded&limit=$limit") { fullUrl ->
                val response = httpClient.get(fullUrl)
                if (!response.status.isSuccess()) return@executeWithFallback emptyList()
                val root = json.parseToJsonElement(response.bodyAsText()).jsonObject
                val array = root["tracks"]?.jsonArray ?: return@executeWithFallback emptyList()
                array.mapNotNull { element ->
                    val obj = element.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (id.isBlank() || title.isBlank()) return@mapNotNull null

                    val artists = obj["artists"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                        ?.filter { it.isNotBlank() }
                        ?.joinToString(", ")
                        .orEmpty()
                        .ifBlank { "Unknown Artist" }

                    val artworkUrl = obj["artworkUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    val durationMs = obj["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L

                    Track(
                        id = id,
                        title = title,
                        artist = artists,
                        artworkUrl = artworkUrl,
                        durationMs = durationMs,
                        provider = ProviderId.JIOSAAVN,
                        youtubeVideoId = null
                    )
                }.take(limit)
            }
        }.getOrDefault(emptyList())
    }
}
