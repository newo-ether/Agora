package com.newoether.agora.tool

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class DeepSeekSearchProviderTest {
    private fun result(responseBody: String, numResults: Int = 5) =
        Json.parseToJsonElement(
            normalizeDeepSeekSearchResponse(responseBody, "query", numResults)
        ).jsonObject

    @Test
    fun requestSendsQueryAndConfiguredCount() {
        val body = Json.parseToJsonElement(
            deepSeekSearchRequestBody("deepseek search", 5)
        ).jsonObject

        assertEquals("deepseek search", body.getValue("query").jsonPrimitive.content)
        assertEquals("5", body.getValue("count").jsonPrimitive.content)
    }

    @Test
    fun requestCountStaysInsideDeepSeekRange() {
        val low = Json.parseToJsonElement(deepSeekSearchRequestBody("query", 0)).jsonObject
        val high = Json.parseToJsonElement(deepSeekSearchRequestBody("query", 80)).jsonObject

        assertEquals("1", low.getValue("count").jsonPrimitive.content)
        assertEquals("50", high.getValue("count").jsonPrimitive.content)
    }

    @Test
    fun summaryIsPreferredAsModelDescription() {
        val body = result(
            """{"results":[{"title":"Example","url":"https://example.test/a","snippet":"Short","summary":"Long summary"}]}"""
        )
        val first = body.getValue("results").jsonArray.single().jsonObject

        assertEquals("Example", first.getValue("title").jsonPrimitive.content)
        assertEquals("https://example.test/a", first.getValue("url").jsonPrimitive.content)
        assertEquals("Long summary", first.getValue("description").jsonPrimitive.content)
    }

    @Test
    fun snippetIsUsedWhenSummaryIsBlankOrMissing() {
        val body = result(
            """{"results":[
                {"title":"Blank","url":"https://example.test/blank","snippet":"Blank snippet","summary":"  "},
                {"title":"Missing","url":"https://example.test/missing","snippet":"Missing snippet"}
            ]}"""
        )
        val results = body.getValue("results").jsonArray.map { it.jsonObject }

        assertEquals("Blank snippet", results[0].getValue("description").jsonPrimitive.content)
        assertEquals("Missing snippet", results[1].getValue("description").jsonPrimitive.content)
    }

    @Test
    fun resultsAreLimitedAndEntriesWithoutUrlAreSkipped() {
        val body = result(
            """{"results":[
                {"title":"No url","url":"","summary":"skip"},
                {"title":"One","url":"https://example.test/1","summary":"First"},
                {"title":"Two","url":"https://example.test/2","summary":"Second"},
                {"title":"Three","url":"https://example.test/3","summary":"Third"}
            ]}""",
            numResults = 2,
        )
        val results = body.getValue("results").jsonArray

        assertEquals(2, results.size)
        assertEquals("One", results[0].jsonObject.getValue("title").jsonPrimitive.content)
        assertEquals("Two", results[1].jsonObject.getValue("title").jsonPrimitive.content)
    }

    @Test
    fun emptyResponseBecomesNoResults() {
        val body = result("""{"results":[]}""")

        assertEquals("web_search", body.getValue("type").jsonPrimitive.content)
        assertEquals("no_results", body.getValue("error").jsonPrimitive.content)
    }

    @Test
    fun deepSeekSearchIsARegisteredProvider() {
        assertEquals("DeepSeek Search", webSearchProviderDisplayName("deepseek"))
    }
}
