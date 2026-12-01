package com.pai.android.data.memory

import com.pai.android.data.local.MemoryDao
import com.pai.android.data.local.MemorySupportDao
import com.pai.android.data.model.DailyMemory
import com.pai.android.data.model.DailyMemoryTermEntity
import com.pai.android.data.model.MemoryTermEntity
import com.pai.android.data.model.PermanentMemory
import com.pai.android.data.util.MemoryTokenizer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Держит токен-индексы фактов и дневных записей в актуальном состоянии.
 */
@Singleton
class MemoryIndexer @Inject constructor(
    private val memoryDao: MemoryDao,
    private val memorySupportDao: MemorySupportDao
) {

    suspend fun indexFact(fact: PermanentMemory) {
        memorySupportDao.deleteTermsForFact(fact.id)
        val terms = MemoryTokenizer.tokens(
            "${fact.category} ${fact.key} ${fact.value} ${fact.tags.orEmpty()} ${fact.scope}"
        )
        if (terms.isNotEmpty()) {
            memorySupportDao.insertTerms(terms.map { MemoryTermEntity(fact.id, it) })
        }
    }

    suspend fun indexDaily(entry: DailyMemory) {
        memorySupportDao.deleteTermsForDaily(entry.id)
        val terms = MemoryTokenizer.tokens("${entry.content} ${entry.tags}")
        if (terms.isNotEmpty()) {
            memorySupportDao.insertDailyTerms(terms.map { DailyMemoryTermEntity(entry.id, it) })
        }
    }

    suspend fun removeFactIndex(factId: String) {
        memorySupportDao.deleteTermsForFact(factId)
    }

    /**
     * Доиндексирует старые записи после миграции. Вызывается в фоне при старте.
     */
    suspend fun ensureIndexed() {
        memoryDao.getAllPermanent().forEach { fact ->
            if (memorySupportDao.countTermsForFact(fact.id) == 0) {
                indexFact(fact)
            }
        }
        memoryDao.getRecentDaily(90).forEach { entry ->
            if (memorySupportDao.countTermsForDaily(entry.id) == 0) {
                indexDaily(entry)
            }
        }
    }
}
