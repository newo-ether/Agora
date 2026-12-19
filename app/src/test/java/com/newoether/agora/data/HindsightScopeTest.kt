package com.newoether.agora.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HindsightScopeTest {

    private fun settings(
        scoping: String = HindsightScope.PER_PROJECT_TAGGED,
        projectName: String = "General",
        bankId: String = "",
        globalScope: Boolean = false,
    ) = HindsightMemorySettings(
        config = HindsightMemoryConfig("http://localhost:8888", bankId),
        projectName = projectName,
        scoping = scoping,
        globalScopeEnabled = globalScope,
    )

    @Test
    fun invalidValuesFallBackToDefaults() {
        assertEquals(HindsightScope.PER_PROJECT_TAGGED, HindsightScope.scoping("weird"))
        assertEquals(HindsightScope.GLOBAL, HindsightScope.scoping("GLOBAL"))
        assertEquals(HindsightScope.DEFAULT_RECALL_BUDGET, HindsightScope.recallBudget("deep"))
        assertEquals(HindsightScope.RETAIN_MODE_FULL_SESSION, HindsightScope.retainMode("everything"))
        assertEquals("agora", HindsightScope.projectName(" "))
    }

    @Test
    fun projectNameFoldsToSlug() {
        assertEquals("general", HindsightScope.projectName("General"))
        assertEquals("my-app-2", HindsightScope.projectName("My App 2"))
    }

    @Test
    fun explicitBankIdAlwaysWins() {
        val explicit = settings(bankId = "team-bank")
        assertEquals("team-bank", HindsightScope.effectiveBankId(explicit))
        assertEquals("agora", HindsightScope.effectiveBankId(settings()))
        assertEquals("agora-general", HindsightScope.effectiveBankId(settings(scoping = HindsightScope.PER_PROJECT)))
    }

    @Test
    fun projectTagOnlyInTaggedScoping() {
        assertEquals("project:general", HindsightScope.projectTag(settings()))
        assertNull(HindsightScope.projectTag(settings(scoping = HindsightScope.GLOBAL)))
        assertNull(HindsightScope.projectTag(settings(scoping = HindsightScope.PER_PROJECT)))
    }

    @Test
    fun retainTagsMergeProjectAndExplicitTags() {
        val tags = HindsightScope.retainTags(settings(), listOf("app:agora", "app:agora"))
        assertEquals(listOf("project:general", "app:agora"), tags)
        assertEquals(emptyList<String>(), HindsightScope.retainTags(settings(scoping = HindsightScope.GLOBAL)))
        assertTrue(HindsightScope.retainTags(settings(), global = true).isEmpty())
    }

    @Test
    fun recallSeesProjectTaggedAndUntagged() {
        assertEquals(listOf("project:general"), HindsightScope.recallTags(settings()))
        assertEquals("any", HindsightScope.recallTagsMatch(settings()))
        assertNull(HindsightScope.recallTagsMatch(settings(scoping = HindsightScope.GLOBAL)))
    }

    @Test
    fun mentalModelsUseStrictProjectTag() {
        assertEquals(listOf("project:general") to "all_strict", HindsightScope.mentalModelTags(settings()))
        assertNull(HindsightScope.mentalModelTags(settings(scoping = HindsightScope.GLOBAL)))
    }

    @Test
    fun globalWriteNeedsSwitchAndScoping() {
        assertFalse(HindsightScope.globalWriteAllowed(settings()))
        assertTrue(HindsightScope.globalWriteAllowed(settings(globalScope = true)))
        assertFalse(HindsightScope.globalWriteAllowed(settings(scoping = HindsightScope.PER_PROJECT, globalScope = true)))
    }
}
