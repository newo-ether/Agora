package com.newoether.agora.ui.remote

import com.newoether.agora.remote.RemoteRuntime
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class RemoteProgressTest {
    @Test fun goalAndPlanCanExistIndependentlyOfQuestionsAndPreviousServers() {
        val legacy = Json.decodeFromString<RemoteRuntime>("""{"status":"active"}""")
        assertTrue(legacy.plan.isEmpty())
        assertNull(legacy.goal)
        val state = Json.decodeFromString<RemoteRuntime>(
            """{"status":"active","plan":[{"content":"verify","status":"in_progress"}],"goal":{"objective":"ship","status":"active"}}"""
        )
        assertEquals("ship", state.goal?.objective)
        assertEquals("in_progress", state.plan.single().status)
        assertNull(state.question)
    }
}
