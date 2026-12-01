package com.mue.core.providers

data class TwoRowItem(
    val id: String,
    val title: String,
    val subtitle: String?,
    val thumbnailUrl: String?,
    val browseId: String?,
    val pageType: String? // "album" | "playlist" | "artist" | null
)

data class CardShelfHeader(
    val title: String,
    val subtitle: String?,
    val thumbnailUrl: String?,
    val browseId: String?,
    val videoId: String?,
    val kind: String? // "song" | "video" | "album" | "artist" | "playlist"
)

data class DidYouMean(
    val correctedQuery: String,
    val originalQuery: String?
)

data class ShowingResultsFor(
    val correctedQuery: String,
    val originalQuery: String?
)

data class Chip(
    val text: String,
    val params: String,
    val selected: Boolean = false
)
