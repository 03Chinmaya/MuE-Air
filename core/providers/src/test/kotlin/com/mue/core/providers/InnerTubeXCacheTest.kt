package com.mue.core.providers

import io.ktor.client.HttpClient
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

class InnerTubeXCacheTest {

    private fun buildProvider(payload: String, onRequest: () -> Unit = {}): InnerTubeXProvider {
        val mockClient: HttpClient = mockk(relaxed = true)
        return InnerTubeXProvider(mockClient).apply {
            postInnerTubeOverride = { _, _ ->
                onRequest()
                Json.parseToJsonElement(payload).jsonObject
            }
        }
    }

    private fun didYouMeanResponseJson(corrected: String = "kesariya"): String = """
        {
          "contents": {
            "tabbedSearchResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "header": {
                        "chipCloudRenderer": {
                          "chips": [{
                            "chipCloudChipRenderer": {
                              "text": { "runs": [{ "text": "Songs" }] },
                              "navigationEndpoint": { "searchEndpoint": { "params": "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D" } }
                            }
                          }]
                        }
                      },
                      "contents": [
                        {
                          "itemSectionRenderer": {
                            "contents": [{
                              "didYouMeanRenderer": {
                                "correctedQuery": { "runs": [{ "text": "$corrected" }] },
                                "originalQuery": { "runs": [{ "text": "kesarryia" }] },
                                "correctedQueryEndpoint": { "searchEndpoint": { "query": "$corrected" } }
                              }
                            }]
                          }
                        },
                        {
                          "musicCardShelfRenderer": {
                            "title": { "runs": [{ "text": "Kesariya" }] },
                            "playButton": { "buttonRenderer": { "playNavigationEndpoint": { "watchEndpoint": { "videoId": "vid_top" } } } }
                          }
                        }
                      ]
                    }
                  }
                }
              }]
            }
          }
        }
    """.trimIndent()

    @Test
    fun `cache hit restores volatile metadata even if cleared between calls`() = runTest {
        var calls = 0
        val provider = buildProvider(didYouMeanResponseJson()) { calls++ }
        var fakeNow = 1_000L
        provider.nowMsProvider = { fakeNow }

        provider.search("kesarryia", null)
        assertEquals(1, calls)
        assertEquals("kesariya", provider.getLastDidYouMean()?.correctedQuery)
        assertEquals("Kesariya", provider.getLastTopResult()?.title)
        assertEquals(1, provider.getLastChips().size)

        // Suggestion call must not clobber or cache
        provider.searchForSuggestions("other")
        // Repeat identical search -> should hit cache and restore metadata
        fakeNow += 5_000L
        provider.search("kesarryia", null)
        assertEquals(2, calls) // 1 for kesarryia + 1 for searchForSuggestions("other"), NO 3rd call
        assertEquals("kesariya", provider.getLastDidYouMean()?.correctedQuery)
        assertEquals("Kesariya", provider.getLastTopResult()?.title)
        assertEquals(1, provider.getLastChips().size)
    }

    @Test
    fun `searchForSuggestions does not clobber volatile state or write cache`() = runTest {
        var calls = 0
        val provider = buildProvider(didYouMeanResponseJson()) { calls++ }

        provider.search("kesarryia", null)
        assertEquals("kesariya", provider.getLastDidYouMean()?.correctedQuery)

        // Suggestion call with different query must not overwrite lastDidYouMean or cache "other"
        provider.searchForSuggestions("other")
        assertEquals("kesariya", provider.getLastDidYouMean()?.correctedQuery)

        // Calling real search("other") should still be a cache miss (calls increments from 2 -> 3)
        provider.search("other", null)
        assertEquals(3, calls)
        assertNotNull(provider.getLastDidYouMean())
    }

    @Test
    fun `expired TTL triggers fresh parse and repopulates volatile`() = runTest {
        var calls = 0
        val provider = buildProvider(didYouMeanResponseJson("kesariya")) { calls++ }
        var fakeNow = 1_000L
        provider.nowMsProvider = { fakeNow }

        provider.search("kesarryia", null)
        assertEquals(1, calls)

        // Advance past 5-minute TTL (300_000ms)
        fakeNow += 300_001L
        provider.search("kesarryia", null)
        assertEquals(2, calls)
        assertEquals("kesariya", provider.getLastDidYouMean()?.correctedQuery)
    }
}
