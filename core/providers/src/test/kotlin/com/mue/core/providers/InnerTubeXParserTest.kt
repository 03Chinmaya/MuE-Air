package com.mue.core.providers

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class InnerTubeXParserTest {

    private fun loadFixture(name: String): JsonObject {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream("fixtures/$name")
        ) { "Missing fixture: fixtures/$name" }
        val text = stream.bufferedReader().use { it.readText() }
        return Json.parseToJsonElement(text).jsonObject
    }

    @Test
    fun `parseTwoRowItem happy path populates fields`() {
        val item = InnerTubeXParser.parseTwoRowItem(loadFixture("two_row_item.json"))
        assertNotNull(item)
        assertEquals("MPREb_xxx", item!!.id)
        assertEquals("Abbey Road", item.title)
        assertEquals("The Beatles · 1969", item.subtitle)
        assertEquals("https://x/2.jpg", item.thumbnailUrl)
        assertEquals("MPREb_xxx", item.browseId)
        assertEquals("album", item.pageType)
    }

    @Test
    fun `parseTwoRowItem missing title returns null`() {
        val json = buildJsonObject {
            put("navigationEndpoint", buildJsonObject {
                put("browseEndpoint", buildJsonObject { put("browseId", "MPREb_1") })
            })
        }
        assertNull(InnerTubeXParser.parseTwoRowItem(json))
    }

    @Test
    fun `parseCardShelfHeader sets kind video when videoId present`() {
        val header = InnerTubeXParser.parseCardShelfHeader(loadFixture("card_shelf.json"))
        assertNotNull(header)
        assertEquals("Song X", header!!.title)
        assertEquals("Video · Artist Y", header.subtitle)
        assertEquals("https://x/card.jpg", header.thumbnailUrl)
        assertEquals("b1", header.browseId)
        assertEquals("vid123", header.videoId)
        assertEquals("video", header.kind)
    }

    @Test
    fun `parseDidYouMean extracts correctedQuery and originalQuery`() {
        val dym = InnerTubeXParser.parseDidYouMean(loadFixture("did_you_mean.json"))
        assertNotNull(dym)
        assertEquals("kesariya", dym!!.correctedQuery)
        assertEquals("kesarryia", dym.originalQuery)
    }

    @Test
    fun `parseShowingResultsFor extracts corrected and original`() {
        val srf = InnerTubeXParser.parseShowingResultsFor(loadFixture("showing_results_for.json"))
        assertNotNull(srf)
        assertEquals("arijit singh", srf!!.correctedQuery)
        assertEquals("arjit singh", srf.originalQuery)
    }

    @Test
    fun `parseChipCloud returns 3 chips and skips blank params`() {
        val chips = InnerTubeXParser.parseChipCloud(loadFixture("chip_cloud.json"))
        assertEquals(3, chips.size)
        assertEquals("Songs", chips[0].text)
        assertTrue(chips[0].selected)
        assertEquals("Albums", chips[1].text)
        assertEquals("Artists", chips[2].text)
    }

    @Test
    fun `buildSearchParams matches expected songs token and returns null for all`() {
        val fixture = loadFixture("search_songs_params.json")
        val expected = fixture["params"]?.jsonPrimitive?.contentOrNull
        assertEquals(expected, InnerTubeXParser.buildSearchParams("songs"))
        assertNull(InnerTubeXParser.buildSearchParams(null))
        assertNull(InnerTubeXParser.buildSearchParams("all"))
        assertNull(InnerTubeXParser.buildSearchParams("unknown_filter"))
    }
}
