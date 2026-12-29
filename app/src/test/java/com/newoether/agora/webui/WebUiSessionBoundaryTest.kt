package com.newoether.agora.webui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebUiSessionBoundaryTest {
    @Test
    fun aSessionLocalWorkspaceCarriesNoPhoneNewChatPersistSnapshot() {
        val builder = sourceFile("app/src/main/java/com/newoether/agora/viewmodel/GenerationRequestBuilder.kt")
        assertTrue(builder.contains("newChatPersistSnapshot = if (target.wasNewChat && workspace?.sessionLocal != true) {"))
    }

    @Test
    fun sessionPersistenceHasNoAuthorityToWritePhoneDrafts() {
        val root = "app/src/main/java/com/newoether/agora/webui"
        val persistence = sourceFile("$root/SessionDraftPersistence.kt")
        assertFalse(persistence.contains("ConversationRepository"))
        assertFalse(persistence.contains("ConversationDraftPersistence"))
        assertFalse(persistence.contains("ChatDao"))
    }

    private fun sourceFile(relativePath: String): String {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            val candidate = File(directory, relativePath)
            if (candidate.isFile) return candidate.readText().replace("\r\n", "\n")
            directory = directory.parentFile ?: error("Reached filesystem root")
        }
        error("Unable to locate $relativePath")
    }
}
