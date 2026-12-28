package com.newoether.agora.data

import com.newoether.agora.model.ModelId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelContextCatalogTest {
    @Test
    fun everyShippedIdResolvesThroughTheSameModelLookupAsGeneration() {
        val folder = sequenceOf("src/main/resources", "app/src/main/resources")
            .map { File(it, "agora/context") }.first(File::isDirectory)
        val seen = mutableSetOf<String>()
        folder.listFiles().orEmpty().filter { it.extension == "tsv" }.forEach { file ->
            val rows = file.readLines()
            assertTrue(file.name, rows.size in 1..800)
            assertEquals(file.name, rows.sorted(), rows)
            rows.forEach { row ->
                val (key, size) = row.split('\t')
                assertTrue("Duplicate context for $key", seen.add(key))
                val provider = key.substringBefore('|', "custom-provider")
                val name = key.substringAfter('|')
                assertTrue(key, size.toInt() in ModelContextDefaults.validTokens)
                assertEquals(key, size.toInt(), ModelContextDefaults.automatic(ModelId(provider, name)))
            }
        }
        assertTrue("Missing context resources", seen.size >= 1_000)
    }
}
