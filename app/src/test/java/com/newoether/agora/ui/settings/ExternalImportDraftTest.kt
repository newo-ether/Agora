package com.newoether.agora.ui.settings

import com.newoether.agora.data.DataImporter
import com.newoether.agora.ui.settings.datacontrol.ExternalImportDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalImportDraftTest {
    @Test
    fun openingAnotherArchiveResetsReplaceWithoutChangingTheOtherProvider() {
        val first = ExternalImportDraft()
        val second = ExternalImportDraft()
        first.begin(setOf("old"))
        second.begin(setOf("other"))
        first.strategy = DataImporter.ImportStrategy.REPLACE
        first.select("old", false)
        first.begin(setOf("a", "b"))
        assertEquals(DataImporter.ImportStrategy.MERGE, first.strategy)
        assertTrue(first.previewVisible)
        assertEquals(setOf("a", "b"), first.selectedIds)
        assertEquals(setOf("other"), second.selectedIds)
    }

    @Test
    fun changesToSelectionDoNotAlterAnAlreadyCapturedConfirmation() {
        val draft = ExternalImportDraft()
        draft.begin(setOf("a", "b"))
        draft.select("a", false)
        val pending = draft.selectedIds
        draft.select("a", true)
        draft.select("b", false)
        assertEquals(setOf("b"), pending)
        assertEquals(setOf("a"), draft.selectedIds)
    }
}
