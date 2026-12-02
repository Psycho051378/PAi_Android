package com.pai.android.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.data.memory.MemorySafety
import com.pai.android.data.model.MemoryTermEntity
import com.pai.android.data.model.PermanentMemory
import com.pai.android.data.util.MemoryTokenizer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверяет SQL-запросы версионирования памяти на настоящем SQLite/Room.
 */
@RunWith(AndroidJUnit4::class)
class MemoryDaoInstrumentedTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: MemoryDao
    private lateinit var support: MemorySupportDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = db.memoryDao()
        support = db.memorySupportDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun wifeQueryFindsNameAndAddressKeys() = runBlocking {
        dao.insertPermanent(
            PermanentMemory(
                id = "wife-name",
                category = "personal_info",
                key = "wife_name",
                value = "Anna",
                confidence = 0.95f,
                scope = "user",
                status = PermanentMemory.STATUS_CONFIRMED
            )
        )
        dao.insertPermanent(
            PermanentMemory(
                id = "wife-address",
                category = "personal_info",
                key = "wife_address",
                value = "Moscow",
                confidence = 0.95f,
                scope = "user",
                status = PermanentMemory.STATUS_CONFIRMED
            )
        )
        support.insertTerms(
            listOf(
                MemoryTermEntity("wife-name", "wife"),
                MemoryTermEntity("wife-name", "name"),
                MemoryTermEntity("wife-address", "wife"),
                MemoryTermEntity("wife-address", "address")
            )
        )

        val terms = MemoryTokenizer.expandTokens(
            MemoryTokenizer.tokens("Как зовут мою жену?")
        )
        val hitIds = support.findFactIds(terms, 10).map { it.factId }.toSet()
        assertEquals(setOf("wife-name", "wife-address"), hitIds)
    }

    @Test
    fun memoryRegexesWorkOnAndroidIcu() {
        assertTrue(MemorySafety.looksLikeSecret("мой пароль от почты qwerty"))
        assertTrue(MemorySafety.looksLikeSecret("card 1234 5678 9012 3456"))
        assertTrue(MemoryTokenizer.tokens("Ёжик живёт в Москве").contains("ежик"))
    }

    @Test
    fun statusVersioningAndTokenSearch() = runBlocking {
        val now = System.currentTimeMillis()
        val confirmed = PermanentMemory(
            id = "f1",
            category = "personal_info",
            key = "name",
            value = "Alice",
            confidence = 0.95f,
            scope = "user",
            status = PermanentMemory.STATUS_CONFIRMED,
            updatedAt = now
        )
        val candidate = PermanentMemory(
            id = "f2",
            category = "personal_info",
            key = "name",
            value = "Bob",
            confidence = 0.8f,
            scope = "user",
            status = PermanentMemory.STATUS_CANDIDATE,
            supersedesId = "f1",
            updatedAt = now - 1_000
        )
        dao.insertPermanent(confirmed)
        dao.insertPermanent(candidate)

        val current = dao.getCurrentByScopeCategoryKey("user", "personal_info", "name")
        assertEquals(setOf("f1", "f2"), current.map { it.id }.toSet())

        val promptFacts = dao.getFactsForPromptWithScope(10, now)
        assertEquals(listOf("f1"), promptFacts.map { it.id })

        support.insertTerms(
            listOf(
                MemoryTermEntity("f1", "alice"),
                MemoryTermEntity("f1", "name")
            )
        )
        val hits = support.findFactIds(listOf("alice", "name"), 10)
        assertEquals("f1", hits.first().factId)
        assertEquals(2, hits.first().hits)

        dao.updatePermanent(confirmed.copy(validUntil = now - 1))
        assertEquals(1, dao.expireFacts(now))
        assertEquals(
            PermanentMemory.STATUS_EXPIRED,
            dao.getPermanentById("f1")?.status
        )
        assertTrue(dao.getFactsForPromptWithScope(10, now).isEmpty())

        assertEquals(1, dao.rejectStaleCandidates(now, now))
        assertEquals(
            PermanentMemory.STATUS_REJECTED,
            dao.getPermanentById("f2")?.status
        )
    }

    @Test
    fun broadRecallReturnsUserAndGlobalButNotAiOrCandidates() = runBlocking {
        val now = System.currentTimeMillis()
        fun fact(id: String, scope: String, status: String, key: String) = PermanentMemory(
            id = id,
            category = "personal_info",
            key = key,
            value = "value-$id",
            confidence = 1f,
            scope = scope,
            status = status,
            updatedAt = now
        )
        dao.insertPermanent(fact("u1", "user", PermanentMemory.STATUS_CONFIRMED, "name"))
        dao.insertPermanent(fact("u2", "user", PermanentMemory.STATUS_CANDIDATE, "wife_name"))
        dao.insertPermanent(fact("g1", "global", PermanentMemory.STATUS_CONFIRMED, "home_address"))
        dao.insertPermanent(fact("a1", "ai", PermanentMemory.STATUS_CONFIRMED, "role"))

        val confirmed = dao.getRecallFacts(10, now)
        assertEquals(listOf("u1", "g1"), confirmed.map { it.id })
        assertEquals(listOf("u2"), dao.getRecallCandidates(10, now).map { it.id })
    }
}
