package com.newoether.agora.tool

import com.newoether.agora.data.SkillManager
import com.newoether.agora.viewmodel.GenerationContext
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.toList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillToolProviderTest {
    private val skillManager = mockk<SkillManager> {
        every { blockedNames } returns emptySet()
        every { available(any()) } returns true
        every { listFiles() } returns listOf(
            SkillManager.SkillFileInfo("review.md", "Review changes"),
        )
        every { readFile(any()) } returns "skill body"
        every { createFile(any(), any(), any()) } returns "Created"
        every { editFile(any(), any(), any(), any(), any(), any()) } returns "Updated"
        every { deleteFile(any()) } returns "Deleted"
    }
    private val provider = SkillToolProvider(skillManager)
    private val enabled = GenerationContext(skillReadAccess = true, skillModifyAccess = true)

    @Test
    fun definitionsExposeExactlyFiveSavedSkillTools() {
        val definitions = provider.definitions(enabled)
        val names = definitions.map { it.function.name }
        assertEquals(
            listOf(
                "skill_list",
                "skill_read",
                "skill_create",
                "skill_edit",
                "skill_delete",
            ),
            names,
        )
        assertFalse(names.any { it.contains("active") })

        val edit = definitions.single { it.function.name == "skill_edit" }.function.parameters
        assertEquals(listOf("name", "operation"), edit.required)
        assertEquals(
            setOf(
                "name",
                "operation",
                "content",
                "old_string",
                "new_string",
                "new_name",
                "description",
            ),
            edit.properties.keys,
        )
    }

    @Test
    fun disabledAccessHidesAndRejectsTools() = runTest {
        val disabled = enabled.copy(skillReadAccess = false, skillModifyAccess = false)
        assertTrue(provider.definitions(disabled).isEmpty())
        assertTrue(
            provider.execute("skill_list", "{}", disabled)
                .contains("disabled", ignoreCase = true),
        )
    }

    @Test
    fun listReturnsOnlyCatalogMetadata() = runTest {
        val result = provider.execute("skill_list", "{}", enabled)
        assertTrue(result.contains("review.md"))
        assertTrue(result.contains("Review changes"))
        assertFalse(result.contains("skill body"))
    }

    @Test
    fun successfulErrorPrefixedReadAndAccessFailureHaveExplicitMetadata() = runTest {
        every { skillManager.readFile("review.md") } returns "Error: documented example"
        val success = provider.executeEvents("skill_read", """{"name":"review.md"}""", enabled)
            .toList().single() as ToolExecutionEvent.Completed
        assertFalse(success.result.isError)
        assertEquals("Error: documented example", success.result.text)
        val failure = provider.executeEvents("skill_read", "{}", enabled.copy(skillReadAccess = false))
            .toList().single() as ToolExecutionEvent.Completed
        assertTrue(failure.result.isError)
        assertTrue(failure.result.text.contains("disabled"))
    }

    @Test
    fun readLoadsBodyOnDemand() = runTest {
        assertEquals(
            "skill body",
            provider.execute(
                "skill_read",
                """{"name":"review.md"}""",
                enabled,
            ),
        )
    }

    @Test
    fun editSupportsFullReplacementIncludingEmptyContent() = runTest {
        assertEquals(
            "Updated",
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"replace","content":"replacement","old_string":"","new_string":"","new_name":"","description":""}""",
                enabled,
            ),
        )
        assertEquals(
            "Updated",
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"replace","content":"","old_string":"","new_string":"","new_name":"","description":""}""",
                enabled,
            ),
        )
        verify {
            skillManager.editFile(
                name = "review.md",
                content = "replacement",
                newName = null,
                description = null,
                oldString = null,
                newString = null,
            )
            skillManager.editFile(
                name = "review.md",
                content = "",
                newName = null,
                description = null,
                oldString = null,
                newString = null,
            )
        }
    }

    @Test
    fun editSupportsPatchIncludingDeletion() = runTest {
        assertEquals(
            "Updated",
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"patch","content":"","old_string":"old","new_string":"new","new_name":"","description":""}""",
                enabled,
            ),
        )
        assertEquals(
            "Updated",
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"patch","content":"","old_string":"remove","new_string":"","new_name":"","description":""}""",
                enabled,
            ),
        )
        verify {
            skillManager.editFile(
                name = "review.md",
                content = null,
                newName = null,
                description = null,
                oldString = "old",
                newString = "new",
            )
            skillManager.editFile(
                name = "review.md",
                content = null,
                newName = null,
                description = null,
                oldString = "remove",
                newString = "",
            )
        }
    }

    @Test
    fun editSupportsRename() = runTest {
        assertEquals(
            "Updated",
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"rename","content":"","old_string":"","new_string":"","new_name":"renamed.md","description":""}""",
                enabled,
            ),
        )
        verify {
            skillManager.editFile(
                name = "review.md",
                content = null,
                newName = "renamed.md",
                description = null,
                oldString = null,
                newString = null,
            )
        }
    }

    @Test
    fun editSupportsSettingAndClearingDescription() = runTest {
        assertEquals(
            "Updated",
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"describe","content":"","old_string":"","new_string":"","new_name":"","description":"Review carefully"}""",
                enabled,
            ),
        )
        assertEquals(
            "Updated",
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"describe","content":"","old_string":"","new_string":"","new_name":"","description":""}""",
                enabled,
            ),
        )
        verify {
            skillManager.editFile(
                name = "review.md",
                content = null,
                newName = null,
                description = "Review carefully",
                oldString = null,
                newString = null,
            )
            skillManager.editFile(
                name = "review.md",
                content = null,
                newName = null,
                description = "",
                oldString = null,
                newString = null,
            )
        }
    }

    @Test
    fun invalidEditOperationsDoNotMutateSkill() = runTest {
        assertTrue(
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"","content":"","old_string":"","new_string":"","new_name":"","description":""}""",
                enabled,
            ).contains("operation", ignoreCase = true),
        )
        assertTrue(
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"patch","content":"","old_string":"","new_string":"","new_name":"","description":""}""",
                enabled,
            ).contains("old_string", ignoreCase = true),
        )
        assertTrue(
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"rename","content":"","old_string":"","new_string":"","new_name":"","description":""}""",
                enabled,
            ).contains("new_name", ignoreCase = true),
        )
        assertTrue(
            provider.execute(
                "skill_edit",
                """{"name":"review.md","operation":"move","content":"","old_string":"","new_string":"","new_name":"other.md","description":""}""",
                enabled,
            ).contains("operation", ignoreCase = true),
        )
        verify(exactly = 0) {
            skillManager.editFile(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun editOperationsRejectMissingKeysWithoutTouchingTheManager() = runTest {
        // patch without new_string must not silently delete the matched text.
        assertTrue(
            provider.execute(
                "skill_edit", """{"name":"review.md","operation":"patch","old_string":"abc"}""", enabled,
            ).contains("patch requires new_string"),
        )
        // JSON null counts as missing; a stray content key gets an explicit pointer.
        assertTrue(
            provider.execute(
                "skill_edit", """{"name":"review.md","operation":"patch","content":"x","old_string":"abc","new_string":null}""", enabled,
            ).contains("patch requires new_string; content is only used by replace"),
        )
        assertTrue(
            provider.execute("skill_edit", """{"name":"review.md","operation":"replace"}""", enabled)
                .contains("replace requires content"),
        )
        assertTrue(
            provider.execute("skill_edit", """{"name":"review.md","operation":"describe"}""", enabled)
                .contains("describe requires description"),
        )
        assertTrue(
            provider.execute("skill_edit", """{"name":"review.md","operation":"rename"}""", enabled)
                .contains("new_name"),
        )
        verify(exactly = 0) { skillManager.editFile(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun patchWithExplicitEmptyNewStringStillDeletes() = runTest {
        assertEquals(
            "Updated",
            provider.execute(
                "skill_edit", """{"name":"review.md","operation":"patch","old_string":"abc","new_string":""}""", enabled,
            ),
        )
        verify {
            skillManager.editFile(
                name = "review.md",
                content = null,
                newName = null,
                description = null,
                oldString = "abc",
                newString = "",
            )
        }
    }

    @Test
    fun handlesOnlySkillTools() {
        assertTrue(provider.handles("skill_read"))
        assertFalse(provider.handles("update_active_memory"))
        assertFalse(provider.handles("web_search"))
    }
}
