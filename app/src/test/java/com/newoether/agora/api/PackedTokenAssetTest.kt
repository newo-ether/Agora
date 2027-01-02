package com.newoether.agora.api

import android.app.Application
import com.newoether.agora.api.util.tokens.bpe.BpeTokenCount
import com.newoether.agora.api.util.tokens.bpe.BpeVocabulary
import java.io.File
import java.util.Base64
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PackedTokenAssetTest {
    @Test fun packagedBytesRetainEveryRankAndReferenceCount() {
        val assets = RuntimeEnvironment.getApplication().assets
        assertEquals(listOf("o200k_base.bin"), assets.list("tokenizers")!!.toList())
        val vocabulary = assets.open("tokenizers/o200k_base.bin").use(BpeVocabulary::readO200k)
        val original = File("src/main/tokenizers/o200k_base.tiktoken")
        val decoder = Base64.getDecoder()
        var count = 0
        original.forEachLine { line ->
            val token = decoder.decode(line.substringBefore(' '))
            val rank = line.substringAfter(' ').toInt()
            assertEquals(rank, vocabulary.rankOf(token, 0, token.size))
            count++
        }
        assertEquals(199_998, count)
        assertEquals(count, vocabulary.size)
        val reference = javaClass.getResourceAsStream("/tokenizers/o200k_ref.json")!!
        val cases = reference.bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        assertTrue(cases.isNotEmpty())
        cases.forEach { (name, value) ->
            val row = value.jsonObject
            val text = row.getValue("text").jsonPrimitive.content
            assertEquals(name, row.getValue("tokens").jsonPrimitive.long, BpeTokenCount.of(text, vocabulary))
        }
    }
}
