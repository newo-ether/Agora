package com.newoether.agora.ui.components

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class DropdownOwnershipTest {
    @Test fun materialMenusAreOwnedByTheSharedRoundedComponent() {
        val app = listOf(File("src"), File("app/src")).first { it.resolve("main/java").isDirectory }
        val owner = app.resolve("main/java/com/newoether/agora/ui/components/AgoraDropdownMenu.kt")
        val raw = Regex("""\b(?:ExposedDropdownMenu|DropdownMenu(?:Item)?)\s*\(|import\s+androidx\.compose\.material3?\.(?:DropdownMenu(?:Item)?|ExposedDropdownMenu)\b""")
        val violations = app.walkTopDown().filter {
            it.extension == "kt" && it != owner && it.relativeTo(app).invariantSeparatorsPath.substringBefore('/') !in setOf("test", "androidTest")
        }.filter { raw.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertTrue("Use AgoraDropdownMenu and AgoraDropdownMenuItem in $violations", violations.isEmpty())
    }
}
