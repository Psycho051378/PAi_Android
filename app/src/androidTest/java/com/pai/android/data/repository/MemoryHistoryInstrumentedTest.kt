package com.pai.android.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.data.model.PermanentMemory
import com.pai.android.ui.screens.SkillStoreEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryHistoryInstrumentedTest {

    @Test
    fun restoresAnOldVersionAndSupersedesTheActiveOne() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repository = EntryPointAccessors.fromApplication(
            context,
            SkillStoreEntryPoint::class.java
        ).memoryRepository
        val category = "test_history_${System.currentTimeMillis()}"
        val key = "versioned"
        val now = System.currentTimeMillis()
        val old = PermanentMemory(
            id = "test-old-${now}",
            category = category,
            key = key,
            value = "old value",
            scope = "global",
            status = PermanentMemory.STATUS_CONFIRMED,
            confidence = 1f,
            createdAt = now - 10_000,
            updatedAt = now - 10_000
        )
        val current = old.copy(
            id = "test-new-${now}",
            value = "new value",
            createdAt = now,
            updatedAt = now
        )
        try {
            repository.insertPermanentFact(old)
            repository.insertPermanentFact(current)

            val history = repository.getFactHistory(category, key)
            assertEquals(2, history.size)

            val restored = repository.restoreFactVersion(old.id)
            assertNotNull(restored)
            assertEquals("old value", restored!!.value)
            assertEquals(PermanentMemory.STATUS_CONFIRMED, restored.status)

            val after = repository.getFactHistory(category, key)
            assertEquals(
                PermanentMemory.STATUS_SUPERSEDED,
                after.first { it.id == current.id }.status
            )
            assertEquals(
                PermanentMemory.STATUS_CONFIRMED,
                after.first { it.id == old.id }.status
            )
        } finally {
            repository.deletePermanentFact(old.id)
            repository.deletePermanentFact(current.id)
        }
    }
}
