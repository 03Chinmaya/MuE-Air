package com.mue.feature.search

import com.mue.core.providers.Chip

sealed class SearchIntent {
    data object SONG : SearchIntent()
    data object ALBUM : SearchIntent()
    data object ARTIST : SearchIntent()
    data object PLAYLIST : SearchIntent()
    data object VIDEO : SearchIntent()
    data object GENERIC : SearchIntent()

    companion object {
        fun inferIntent(query: String, chips: List<Chip>): SearchIntent {
            val firstChip = chips.firstOrNull { it.selected } ?: chips.firstOrNull()
            if (firstChip != null) {
                mapChipTextToIntent(firstChip.text)?.let { return it }
            }

            val q = query.trim().lowercase()
            if (q.isEmpty()) return GENERIC

            return when {
                q.contains("full album") || Regex("\\balbum\\b").containsMatchIn(q) -> ALBUM
                Regex("\\b(playlist|mix)\\b").containsMatchIn(q) -> PLAYLIST
                Regex("\\b(artist|singer|band)\\b").containsMatchIn(q) -> ARTIST
                q.contains("official video") || q.contains("song video") || Regex("\\bvideo\\b").containsMatchIn(q) -> VIDEO
                q.split(Regex("\\s+")).size >= 2 && Regex("\\b(song|songs|track)\\b").containsMatchIn(q) -> SONG
                else -> GENERIC
            }
        }

        private fun mapChipTextToIntent(text: String): SearchIntent? {
            return when (text.trim().lowercase()) {
                "songs", "song" -> SONG
                "albums", "album" -> ALBUM
                "artists", "artist" -> ARTIST
                "playlists", "community playlists", "featured playlists", "playlist" -> PLAYLIST
                "videos", "video" -> VIDEO
                else -> null
            }
        }

        fun reorderCategories(
            base: List<SearchCategory>,
            intent: SearchIntent
        ): List<SearchCategory> {
            val order = when (intent) {
                SONG -> listOf(
                    SearchCategory.ALL, SearchCategory.SONGS, SearchCategory.ARTISTS,
                    SearchCategory.ALBUMS, SearchCategory.VIDEOS, SearchCategory.PLAYLISTS
                )
                ALBUM -> listOf(
                    SearchCategory.ALL, SearchCategory.ALBUMS, SearchCategory.SONGS,
                    SearchCategory.ARTISTS, SearchCategory.VIDEOS, SearchCategory.PLAYLISTS
                )
                ARTIST -> listOf(
                    SearchCategory.ALL, SearchCategory.ARTISTS, SearchCategory.SONGS,
                    SearchCategory.ALBUMS, SearchCategory.VIDEOS, SearchCategory.PLAYLISTS
                )
                PLAYLIST -> listOf(
                    SearchCategory.ALL, SearchCategory.PLAYLISTS, SearchCategory.SONGS,
                    SearchCategory.ALBUMS, SearchCategory.VIDEOS, SearchCategory.ARTISTS
                )
                VIDEO -> listOf(
                    SearchCategory.ALL, SearchCategory.VIDEOS, SearchCategory.SONGS,
                    SearchCategory.ARTISTS, SearchCategory.ALBUMS, SearchCategory.PLAYLISTS
                )
                GENERIC -> listOf(
                    SearchCategory.ALL, SearchCategory.SONGS, SearchCategory.VIDEOS,
                    SearchCategory.ALBUMS, SearchCategory.ARTISTS, SearchCategory.PLAYLISTS
                )
            }
            val baseSet = base.toSet()
            val ordered = order.filter { it in baseSet }
            val remaining = base.filter { it !in ordered }
            return ordered + remaining
        }

        fun topResultKind(intent: SearchIntent): String? = when (intent) {
            SONG -> "Song"
            ALBUM -> "Album"
            ARTIST -> "Artist"
            PLAYLIST -> "Playlist"
            VIDEO -> "Video"
            GENERIC -> null
        }
    }
}
