package com.newoether.agora.viewmodel

import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import io.mockk.every
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryProjectionTest {
    @Test fun activeConflictBlocksAdmissionUntilResolved() = runTest {
        val fixture = RequestBuilderFixture("example", false)
        every { fixture.memoryManager.activeBlocked } returns true
        val error = runCatching {
            fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        }.exceptionOrNull()
        assertEquals("Review the Active Memory conflict before sending.", error?.message)
        every { fixture.memoryManager.activeBlocked } returns false
        fixture.builder.captureAdmissionSnapshot("conversation", "next", fixture.modelId)
        Unit
    }
}

internal fun stubLibraryProjection(memory: MemoryManager, skills: SkillManager) {
    every { memory.blockedPrompts } returns emptySet()
    every { memory.activeBlocked } returns false
    every { memory.getActiveMemory() } returns "active memory"
    every { skills.catalog() } returns RequestBuilderFixture.SKILL_CATALOG
}
