package com.newoether.agora.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SemanticLedgerStateFlowTest {
    private lateinit var database: ChatDatabase
    private lateinit var dao: SemanticIndexDao

    @Before fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = database.semanticIndexDao()
    }

    @After fun tearDown() = database.close()

    @Test fun ledgerStateFlowProjectsTransitionsAndHidesDeletedModels() = runBlocking {
        dao.insertLedger(
            SemanticIndexLedgerEntity(
                modelId = "b",
                state = SemanticIndexLedgerEntity.STATE_NEEDS_RECONCILE,
                updatedAt = 1,
            ),
        )
        dao.insertLedger(
            SemanticIndexLedgerEntity(
                modelId = "a",
                state = SemanticIndexLedgerEntity.STATE_CURRENT,
                sourceRevision = 5,
                completedRevision = 5,
                updatedAt = 1,
            ),
        )
        assertEquals(
            listOf(
                SemanticLedgerStateRow("a", SemanticIndexLedgerEntity.STATE_CURRENT),
                SemanticLedgerStateRow("b", SemanticIndexLedgerEntity.STATE_NEEDS_RECONCILE),
            ),
            dao.observeLedgerStates().first(),
        )

        assertEquals(1, dao.advanceForExactWork("a", updatedAt = 2))
        assertEquals(
            listOf(
                SemanticLedgerStateRow("a", SemanticIndexLedgerEntity.STATE_PENDING),
                SemanticLedgerStateRow("b", SemanticIndexLedgerEntity.STATE_NEEDS_RECONCILE),
            ),
            dao.observeLedgerStates().first(),
        )

        assertEquals(1, dao.deleteModelRow("b"))
        assertEquals(
            listOf(SemanticLedgerStateRow("a", SemanticIndexLedgerEntity.STATE_PENDING)),
            dao.observeLedgerStates().first(),
        )
    }
}
