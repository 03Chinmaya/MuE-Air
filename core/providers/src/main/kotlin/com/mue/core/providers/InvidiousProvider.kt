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

@Singleton
class InvidiousProvider @Inject constructor(
    @Named("fast") private val httpClient: HttpClient
) {
    companion object {
        private const val TAG = "Invidious"
        private const val BASE_URL = "https://inv.nadeko.net/api/v1/search"
        private const val CALL_TIMEOUT_MS = 1500L
    }

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun search(query: String, filter: String? = null): List<Track> {
        when (filter?.lowercase()) {
            null, "all", "songs", "videos" -> Unit
            else -> return emptyList()
        }

        return try {
            val tracks = withTimeout(CALL_TIMEOUT_MS) {
                val response = httpClient.get(BASE_URL) {
                    parameter("q", query)
                    parameter("type", "video")
                    parameter("sort_by", "relevance")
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
        val items = runCatching { json.parseToJsonElement(rawJson).jsonArray }.getOrNull() ?: return emptyList()
        return items.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val videoId = obj["videoId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = obj["author"]?.jsonPrimitive?.contentOrNull ?: "YouTube"
            val thumbnail = obj["videoThumbnails"]?.jsonArray
                ?.firstOrNull()?.jsonObject
                ?.get("url")?.jsonPrimitive?.contentOrNull
            val lengthSeconds = obj["lengthSeconds"]?.jsonPrimitive?.longOrNull ?: 0L

            Track(
                id = "invidious:$videoId",
                title = title,
                artist = artist,
                album = "",
                artworkUrl = thumbnail,
                durationMs = (lengthSeconds.coerceAtLeast(0L)) * 1000L,
                provider = ProviderId.YOUTUBE_MUSIC,
                youtubeVideoId = videoId
            )
        }
    }
}
