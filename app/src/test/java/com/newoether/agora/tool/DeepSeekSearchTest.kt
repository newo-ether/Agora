package com.newoether.agora.tool

import com.newoether.agora.viewmodel.GenerationContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekSearchTest {
    @Test
    fun requestSendsQueryAndClampedCount() {
        val body = Json.parseToJsonElement(deepSeekSearchRequestBody("nix flakes", 5)).jsonObject

        assertEquals("nix flakes", body.getValue("query").jsonPrimitive.content)
        assertEquals("5", body.getValue("count").jsonPrimitive.content)
        assertFalse(body.containsKey("need_content"))
    }

    @Test
    fun requestCountStaysWithinTheToolRange() {
        assertEquals(
            "1",
            Json.parseToJsonElement(deepSeekSearchRequestBody("q", 0)).jsonObject
                .getValue("count").jsonPrimitive.content,
        )
        assertEquals(
            "10",
            Json.parseToJsonElement(deepSeekSearchRequestBody("q", 99)).jsonObject
                .getValue("count").jsonPrimitive.content,
        )
    }

    @Test
    fun responseUsesSummaryForTheModelAndSnippetForDisplay() {
        val response = """
            {"results":[
              {
                "title":"First",
                "url":"https://example.test/1",
                "snippet":"Short display text",
                "summary":"Long model-facing summary",
                "content":"Full page text"
              },
              {
                "title":"Second",
                "url":"https://example.test/2",
                "snippet":"Only snippet"
              }
            ]}
        """.trimIndent()

        val normalized = Json.parseToJsonElement(
            normalizeDeepSeekSearchResponse(response, query = "example", numResults = 5)
        ).jsonObject
        val results = normalized.getValue("results").jsonArray

        assertEquals("web_search", normalized.getValue("type").jsonPrimitive.content)
        assertEquals(2, results.size)
        val first = results[0].jsonObject
        assertEquals("First", first.getValue("title").jsonPrimitive.content)
        assertEquals("https://example.test/1", first.getValue("url").jsonPrimitive.content)
        assertEquals("Long model-facing summary", first.getValue("description").jsonPrimitive.content)
        assertEquals("Short display text", first.getValue("snippet").jsonPrimitive.content)
        val second = results[1].jsonObject
        assertEquals("Only snippet", second.getValue("description").jsonPrimitive.content)
        assertEquals("Only snippet", second.getValue("snippet").jsonPrimitive.content)
    }

    @Test
    fun responseKeepsOnlyTheRequestedNumberOfUsableResults() {
        val response = """
            {"results":[
              {"title":"One","url":"https://example.test/1","snippet":"First"},
              {"title":"Blank URL","url":"","snippet":"Skip"},
              {"title":"Two","url":"https://example.test/2","snippet":"Second"},
              {"title":"Three","url":"https://example.test/3","snippet":"Third"}
            ]}
        """.trimIndent()

        val normalized = Json.parseToJsonElement(
            normalizeDeepSeekSearchResponse(response, query = "example", numResults = 2)
        ).jsonObject
        val results = normalized.getValue("results").jsonArray

        assertEquals(2, results.size)
        assertEquals("One", results[0].jsonObject.getValue("title").jsonPrimitive.content)
        assertEquals("Two", results[1].jsonObject.getValue("title").jsonPrimitive.content)
    }

    @Test
    fun emptyAndMalformedResponsesReportNoResultsOrError() {
        val empty = Json.parseToJsonElement(
            normalizeDeepSeekSearchResponse("""{"results":[]}""", query = "example", numResults = 5)
        ).jsonObject
        assertEquals("no_results", empty.getValue("error").jsonPrimitive.content)

        val invalid = Json.parseToJsonElement(
            normalizeDeepSeekSearchResponse("not json", query = "example", numResults = 5)
        ).jsonObject
        assertEquals("search_error", invalid.getValue("error").jsonPrimitive.content)

        val apiError = Json.parseToJsonElement(
            normalizeDeepSeekSearchResponse(
                """{"error":{"message":"Invalid API key","type":"invalid_request_error"}}""",
                query = "example",
                numResults = 5,
            )
        ).jsonObject
        assertEquals("search_error", apiError.getValue("error").jsonPrimitive.content)
        assertEquals("Invalid API key", apiError.getValue("message").jsonPrimitive.content)
    }

    @Test
    fun displayNameIsDeepSeek() {
        assertEquals("DeepSeek", webSearchProviderDisplayName("deepseek"))
    }

    @Test
    fun missingKeyFailsWithTheDeepSeekProviderName() = runBlocking {
        val result = Json.parseToJsonElement(
            WebSearchToolProvider().execute(
                "web_search",
                """{"query":"deepseek"}""",
                GenerationContext(
                    webSearchEnabled = true,
                    webSearchProvider = "deepseek",
                ),
            )
        ).jsonObject

        assertEquals("no_api_key", result.getValue("error").jsonPrimitive.content)
        assertEquals("DeepSeek", result.getValue("provider").jsonPrimitive.content)
        assertTrue(result.containsKey("query"))
    }
}
