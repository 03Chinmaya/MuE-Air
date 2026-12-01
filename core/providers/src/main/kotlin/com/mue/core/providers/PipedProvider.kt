package com.mue.core.providers

import android.util.Log
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

object PipedConfig {
    var instances: List<String> = listOf("https://pipedapi.kavin.rocks")
}

@Singleton
class PipedProvider @Inject constructor(
    @Named("fast") private val httpClient: HttpClient
) {
    companion object {
        private const val TAG = "Piped"
        private const val CALL_TIMEOUT_MS = 2500L
    }

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun search(query: String, filter: String? = null): List<Track> {
        val pipedFilter = when (filter?.lowercase()) {
            null, "all", "songs" -> "music_songs"
            "videos" -> "videos"
            else -> return emptyList()
        }
        val baseUrl = PipedConfig.instances.firstOrNull() ?: return emptyList()

        return try {
            val tracks = withTimeout(CALL_TIMEOUT_MS) {
                val response = httpClient.get("$baseUrl/search") {
                    parameter("q", query)
                    parameter("filter", pipedFilter)
                }
                if (!response.status.isSuccess()) return@withTimeout emptyList()
                parseItems(response.bodyAsText())
            }
            runCatching { Log.d(TAG, "n=${tracks.size}") }
            tracks
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun parseItems(rawJson: String): List<Track> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val items = root["items"]?.jsonArray ?: return emptyList()
        return items.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val type = obj["type"]?.jsonPrimitive?.contentOrNull
            if (type != "stream") return@mapNotNull null

            val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val videoId = extractVideoId(url) ?: return@mapNotNull null
            val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = obj["uploaderName"]?.jsonPrimitive?.contentOrNull ?: "YouTube"
            val thumbnail = obj["thumbnail"]?.jsonPrimitive?.contentOrNull
            val durationSec = obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L

            Track(
                id = "piped:$videoId",
                title = title,
                artist = artist,
                album = "",
                artworkUrl = thumbnail,
                durationMs = (durationSec.coerceAtLeast(0L)) * 1000L,
                provider = ProviderId.YOUTUBE_MUSIC,
                youtubeVideoId = videoId
            )
        }
    }

    private fun extractVideoId(url: String): String? {
        val queryId = url.substringAfter("v=", "").substringBefore("&").trim()
        if (queryId.length == 11) return queryId
        val tail = url.substringAfterLast("/").substringBefore("?").trim()
        return tail.takeIf { it.isNotBlank() }?.takeLast(11)
    }
}
