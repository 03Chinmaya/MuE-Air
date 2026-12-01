package com.mue.core.providers

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object InnerTubeXParser {

    fun parseTwoRowItem(renderer: JsonObject): TwoRowItem? {
        val node = renderer["musicTwoRowItemRenderer"] as? JsonObject ?: renderer
        val title = node["title"].simpleTextOrRuns()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val subtitle = node["subtitle"]
            .runsText(separator = "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val thumbContainer = (node["thumbnailRenderer"] as? JsonObject)
            ?: (node["thumbnail"] as? JsonObject)
        val thumbnailUrl = pickThumbnail(thumbContainer)

        val nav = node["navigationEndpoint"] as? JsonObject
        val browseEndpoint = nav?.get("browseEndpoint") as? JsonObject
        val browseId = browseEndpoint?.get("browseId")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val videoId = (nav?.get("watchEndpoint") as? JsonObject)
            ?.get("videoId")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        val rawPageType = browseEndpoint?.get("pageType")?.jsonPrimitive?.contentOrNull
            ?: ((browseEndpoint?.get("browseEndpointContextSupportedConfigs") as? JsonObject)
                ?.get("browseEndpointContextMusicConfig") as? JsonObject)
                ?.get("pageType")?.jsonPrimitive?.contentOrNull

        val pageType = normalizePageType(rawPageType, browseId)
        val id = browseId ?: videoId ?: return null

        return TwoRowItem(
            id = id,
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnailUrl,
            browseId = browseId,
            pageType = pageType
        )
    }

    fun parseCardShelfHeader(renderer: JsonObject): CardShelfHeader? {
        val card = renderer["musicCardShelfRenderer"] as? JsonObject ?: renderer
        val header = (card["header"] as? JsonObject)
            ?.get("musicCardShelfHeaderBasicRenderer") as? JsonObject

        val titleEl = card["title"] ?: header?.get("title")
        val title = titleEl.simpleTextOrRuns()?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        val subtitleEl = card["subtitle"] ?: header?.get("subtitle")
        val subtitle = subtitleEl.runsText(separator = "")?.trim()?.takeIf { it.isNotEmpty() }

        val thumbContainer = (card["thumbnail"] as? JsonObject)
            ?: (header?.get("thumbnail") as? JsonObject)
        val thumbnailUrl = pickThumbnail(thumbContainer)

        val firstTitleRunNav = (((titleEl as? JsonObject)?.get("runs"))?.jsonArray?.firstOrNull() as? JsonObject)
            ?.get("navigationEndpoint") as? JsonObject
        val cardNav = card["onTap"] as? JsonObject ?: firstTitleRunNav
        val browseEndpoint = cardNav?.get("browseEndpoint") as? JsonObject
        val browseId = browseEndpoint?.get("browseId")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        val playButton = ((card["playButton"] ?: header?.get("playButton")) as? JsonObject)
            ?.let { (it["buttonRenderer"] as? JsonObject) ?: it }
        val playNav = (playButton?.get("playNavigationEndpoint") as? JsonObject)
            ?: (playButton?.get("navigationEndpoint") as? JsonObject)
        val videoId = (playNav?.get("watchEndpoint") as? JsonObject)
            ?.get("videoId")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: (cardNav?.get("watchEndpoint") as? JsonObject)
                ?.get("videoId")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        val rawPageType = browseEndpoint?.get("pageType")?.jsonPrimitive?.contentOrNull
            ?: ((browseEndpoint?.get("browseEndpointContextSupportedConfigs") as? JsonObject)
                ?.get("browseEndpointContextMusicConfig") as? JsonObject)
                ?.get("pageType")?.jsonPrimitive?.contentOrNull

        val kind = when {
            videoId != null -> "video"
            else -> normalizePageType(rawPageType, browseId)
        }

        return CardShelfHeader(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnailUrl,
            browseId = browseId,
            videoId = videoId,
            kind = kind
        )
    }

    fun parseDidYouMean(renderer: JsonObject): DidYouMean? {
        val dym = renderer["didYouMeanRenderer"] as? JsonObject ?: renderer
        val endpointQuery = ((dym["correctedQueryEndpoint"] as? JsonObject)
            ?.get("searchEndpoint") as? JsonObject)
            ?.get("query")?.jsonPrimitive?.contentOrNull?.trim()
        val runsQuery = dym["correctedQuery"].simpleTextOrRuns()?.trim()
        val corrected = endpointQuery?.takeIf { it.isNotEmpty() }
            ?: runsQuery?.takeIf { it.isNotEmpty() }
            ?: return null

        val original = dym["originalQuery"].simpleTextOrRuns()?.trim()?.takeIf { it.isNotEmpty() }
        return DidYouMean(correctedQuery = corrected, originalQuery = original)
    }

    fun parseShowingResultsFor(renderer: JsonObject): ShowingResultsFor? {
        val srf = renderer["showingResultsForRenderer"] as? JsonObject ?: renderer
        val corrected = srf["correctedQuery"].simpleTextOrRuns()?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val original = srf["originalQuery"].simpleTextOrRuns()?.trim()?.takeIf { it.isNotEmpty() }
        return ShowingResultsFor(correctedQuery = corrected, originalQuery = original)
    }

    fun parseChipCloud(renderer: JsonObject): List<Chip> {
        val cloud = renderer["chipCloudRenderer"] as? JsonObject ?: renderer
        val chipsArray = cloud["chips"]?.jsonArray ?: return emptyList()
        val result = ArrayList<Chip>(chipsArray.size)
        for (element in chipsArray) {
            val chipRenderer = (element as? JsonObject)?.get("chipCloudChipRenderer") as? JsonObject ?: continue
            val text = chipRenderer["text"].simpleTextOrRuns()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val params = ((chipRenderer["navigationEndpoint"] as? JsonObject)
                ?.get("searchEndpoint") as? JsonObject)
                ?.get("params")?.jsonPrimitive?.contentOrNull?.trim()
                ?: continue
            if (params.isEmpty()) continue
            val selected = chipRenderer["isSelected"]?.jsonPrimitive?.booleanOrNull == true
            result.add(Chip(text = text, params = params, selected = selected))
        }
        return result
    }

    fun buildSearchParams(filter: String?): String? {
        return when (filter?.trim()?.lowercase()) {
            null, "", "all" -> null
            "songs", "song" -> "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
            "videos", "video" -> "EgWKAQIQAWoKEAkQChAFEAMQBA%3D%3D"
            "albums", "album" -> "EgWKAQIYAWoKEAkQChAFEAMQBA%3D%3D"
            "artists", "artist" -> "EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D"
            "playlists", "playlist" -> "EgeKAQQoADgBagwQDhAKEAMQBBAJEAU%3D"
            else -> null
        }
    }

    private fun normalizePageType(rawPageType: String?, browseId: String?): String? {
        if (rawPageType != null) {
            return when {
                rawPageType.contains("ALBUM", ignoreCase = true) -> "album"
                rawPageType.contains("PLAYLIST", ignoreCase = true) -> "playlist"
                rawPageType.contains("ARTIST", ignoreCase = true) -> "artist"
                else -> null
            }
        }
        if (browseId != null) {
            return when {
                browseId.startsWith("MPREb_") -> "album"
                browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK") -> "playlist"
                browseId.startsWith("UC") -> "artist"
                else -> null
            }
        }
        return null
    }

    private fun JsonElement?.runsText(separator: String = ""): String? {
        val runs = (this as? JsonObject)?.get("runs")?.jsonArray ?: return null
        val joined = runs.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
            .joinToString(separator)
        return joined.takeIf { it.isNotBlank() }
    }

    private fun JsonElement?.simpleTextOrRuns(): String? {
        val obj = this as? JsonObject ?: return null
        return obj.runsText()
            ?: obj["simpleText"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    private fun pickThumbnail(thumbRenderer: JsonObject?): String? {
        if (thumbRenderer == null) return null
        val musicThumb = (thumbRenderer["musicThumbnailRenderer"] as? JsonObject) ?: thumbRenderer
        val thumbnails = (musicThumb["thumbnail"] as? JsonObject)?.get("thumbnails")?.jsonArray
            ?: return null
        val best = thumbnails.maxByOrNull {
            (it as? JsonObject)?.get("width")?.jsonPrimitive?.intOrNull ?: 0
        } ?: thumbnails.lastOrNull()
        return (best as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
