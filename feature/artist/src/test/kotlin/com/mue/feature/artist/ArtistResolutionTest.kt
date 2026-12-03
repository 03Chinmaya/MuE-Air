package com.mue.feature.artist

import com.mue.core.network.ArtistTrackDto
import com.mue.core.network.YtmArtistSearchItemDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ArtistResolutionTest {

    @Test
    fun `T1 exact name match outranks higher-subscriber fuzzy match`() {
        val candidates = listOf(
            YtmArtistSearchItemDto(
                id = "UCfuzzy1",
                name = "Kuldeep Pattanaik Hits",
                subscribers = "5M subscribers",
                type = "channel"
            ),
            YtmArtistSearchItemDto(
                id = "UCexact1",
                name = "Kuldeep Pattanaik",
                subscribers = "120K subscribers",
                type = "artist"
            )
        )
        val picked = ArtistResolutionHelper.scoreAndPickArtist(candidates, "Kuldeep Pattanaik")
        assertNotNull(picked)
        assertEquals("UCexact1", picked!!.artist.id)
    }

    @Test
    fun `T2 X Official channel wins over X Cover when input is X`() {
        val candidates = listOf(
            YtmArtistSearchItemDto(
                id = "UCcover",
                name = "Arijit Cover",
                subscribers = "900K subscribers",
                type = "channel"
            ),
            YtmArtistSearchItemDto(
                id = "UCofficial",
                name = "Arijit Official",
                subscribers = "500K subscribers",
                type = "channel"
            )
        )
        val picked = ArtistResolutionHelper.scoreAndPickArtist(candidates, "Arijit")
        assertNotNull(picked)
        assertEquals("UCofficial", picked!!.artist.id)
    }

    @Test
    fun `T3 tribute cover karaoke channel penalized when input matches real artist name`() {
        val candidates = listOf(
            YtmArtistSearchItemDto(
                id = "UCtribute",
                name = "Kishore Kumar Tribute Karaoke",
                subscribers = "2M subscribers",
                type = "channel"
            ),
            YtmArtistSearchItemDto(
                id = "UCreal",
                name = "Kishore Kumar",
                subscribers = "800K subscribers",
                type = "artist"
            )
        )
        val picked = ArtistResolutionHelper.scoreAndPickArtist(candidates, "Kishore Kumar")
        assertNotNull(picked)
        assertEquals("UCreal", picked!!.artist.id)
    }

    @Test
    fun `T4 subscriber-count tiebreak picks higher subscriber among exact matches`() {
        val candidates = listOf(
            YtmArtistSearchItemDto(
                id = "UCsmall",
                name = "Arijit Singh",
                subscribers = "120K subscribers",
                type = "artist"
            ),
            YtmArtistSearchItemDto(
                id = "UClarge",
                name = "Arijit Singh",
                subscribers = "15.2M subscribers",
                type = "artist"
            )
        )
        val picked = ArtistResolutionHelper.scoreAndPickArtist(candidates, "Arijit Singh")
        assertNotNull(picked)
        assertEquals("UClarge", picked!!.artist.id)
    }

    @Test
    fun `T5 UGC fallback returns regional UGC tracks when strict pass yields under 3`() {
        val tracks = listOf(
            ArtistTrackDto(id = "t1", videoId = "v1", title = "Mu Tumara", artist = "Kuldeep Pattanaik", videoType = "ATV"),
            ArtistTrackDto(id = "t2", videoId = "v2", title = "Rajahanshi Chali", artist = "Kuldeep Pattanaik", videoType = "UGC"),
            ArtistTrackDto(id = "t3", videoId = "v3", title = "Kanaka Gori", artist = "Kuldeep Pattanaik", videoType = "UGC")
        )
        val filtered = ArtistResolutionHelper.filterAndSortTracks(tracks)
        assertEquals(3, filtered.size)
        assertEquals("t1", filtered.first().id)
        assertTrue(filtered.any { it.videoType == "UGC" })
    }

    @Test
    fun `T6 null title with no videoId skipped while null title with videoId retained`() {
        val noVideo = ArtistTrackDto(id = "t_bad", videoId = null, title = null, artist = "Artist")
        val withVideo = ArtistTrackDto(id = "t_ok", videoId = "vid123", title = null, artist = "Artist")
        assertNull(noVideo.toTrackOrNull())
        val okTrack = withVideo.toTrackOrNull()
        assertNotNull(okTrack)
        assertEquals("vid123", okTrack!!.youtubeVideoId)

        val filtered = ArtistResolutionHelper.filterAndSortTracks(listOf(noVideo, withVideo))
        assertTrue(filtered.none { it.id == "t_bad" })
    }
}
