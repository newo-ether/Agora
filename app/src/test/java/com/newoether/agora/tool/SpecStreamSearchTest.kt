package com.newoether.agora.tool

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpecStreamSearchTest {
    @Test
    fun searchUrlEncodesQueryClampsCountAndAsksForFastTier() {
        assertEquals(
            "https://api.specstream.ai/v1/web-search?q=nix+flake+%26+inputs&num=5&speed=fast",
            specstreamSearchUrl("nix flake & inputs", 5),
        )
        assertTrue(specstreamSearchUrl("q", 0).contains("&num=1&"))
        assertTrue(specstreamSearchUrl("q", 99).contains("&num=10&"))
    }

    @Test
    fun readsResultsInsideDataSources() {
        val body = """
            {"data": {"sources": [
              {"url": "https://a.example/1", "title": "One", "snippet": "First snippet", "published": "2026-01-02", "highlights": ["ignored"]},
              {"url": "https://b.example/2", "title": "Two", "snippet": null, "published": null, "highlights": ["Part one.", "Part two."]}
            ]}}
        """.trimIndent()

        val result = Json.parseToJsonElement(normalizeSpecStreamSearchResponse(body, "q", 10)).jsonObject
        assertEquals("web_search", result.getValue("type").jsonPrimitive.content)
        assertEquals("q", result.getValue("query").jsonPrimitive.content)
        val results = result.getValue("results").jsonArray
        assertEquals(2, results.size)
        assertEquals("One", results[0].jsonObject.getValue("title").jsonPrimitive.content)
        assertEquals("https://a.example/1", results[0].jsonObject.getValue("url").jsonPrimitive.content)
        assertEquals("First snippet", results[0].jsonObject.getValue("description").jsonPrimitive.content)
        assertEquals("Part one. Part two.", results[1].jsonObject.getValue("description").jsonPrimitive.content)
    }

    @Test
    fun topLevelSourcesAreNotReadAsResults() {
        val body = """{"sources": [{"url": "https://a.example", "title": "A", "snippet": "s"}]}"""

        val result = Json.parseToJsonElement(normalizeSpecStreamSearchResponse(body, "q", 5)).jsonObject
        assertEquals("no_results", result.getValue("error").jsonPrimitive.content)
        assertFalse(result.containsKey("results"))
    }

    @Test
    fun skipsSourcesWithoutUrlDropsDuplicatesAndCapsCount() {
        val body = """
            {"data": {"sources": [
              {"title": "No URL", "snippet": "x"},
              {"url": "", "title": "Blank", "snippet": "x"},
              {"url": "https://a.example", "title": "A", "snippet": "a"},
              {"url": "https://a.example", "title": "A again", "snippet": "a"},
              {"url": "https://b.example", "title": "B", "snippet": "b"},
              {"url": "https://c.example", "title": "C", "snippet": "c"}
            ]}}
        """.trimIndent()

        val results = Json.parseToJsonElement(normalizeSpecStreamSearchResponse(body, "q", 2))
            .jsonObject.getValue("results").jsonArray
        assertEquals(
            listOf("https://a.example", "https://b.example"),
            results.map { it.jsonObject.getValue("url").jsonPrimitive.content },
        )
    }

    @Test
    fun emptySourcesAreNoResults() {
        val result = Json.parseToJsonElement(
            normalizeSpecStreamSearchResponse("""{"data": {"sources": []}}""", "q", 5)
        ).jsonObject
        assertEquals("no_results", result.getValue("error").jsonPrimitive.content)
    }

    @Test
    fun errorMessageComesFromTheErrorObject() {
        assertEquals(
            "Out of credit",
            specstreamErrorMessage("""{"error": {"code": "payment_required", "message": "Out of credit", "details": {}}}"""),
        )
        assertNull(specstreamErrorMessage("""{"error": {"code": "unauthorized"}}"""))
        assertNull(specstreamErrorMessage("not json"))
    }

    @Test
    fun specstreamHasADisplayName() {
        assertEquals("SpecStream", webSearchProviderDisplayName("specstream"))
    }
}
