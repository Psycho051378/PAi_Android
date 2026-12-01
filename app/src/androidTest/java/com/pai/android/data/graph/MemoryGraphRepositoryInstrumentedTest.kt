package com.pai.android.data.graph

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.data.local.AppDatabase
import com.pai.android.data.model.GraphEntity
import com.pai.android.data.model.PermanentMemory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryGraphRepositoryInstrumentedTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: MemoryGraphRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = MemoryGraphRepository(db.memoryGraphDao(), db.memoryDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun backfillLinksWifeNameAndAddressThroughSpousePath() = runBlocking {
        val now = System.currentTimeMillis()
        db.memoryDao().insertPermanent(
            PermanentMemory(
                id = "wife-name-fact",
                category = "personal_info",
                key = "wife_name",
                value = "Анна",
                confidence = 0.95f,
                scope = "user",
                status = PermanentMemory.STATUS_CONFIRMED,
                updatedAt = now
            )
        )
        db.memoryDao().insertPermanent(
            PermanentMemory(
                id = "wife-address-fact",
                category = "personal_info",
                key = "wife_address",
                value = "Москва",
                confidence = 0.95f,
                scope = "user",
                status = PermanentMemory.STATUS_CONFIRMED,
                updatedAt = now
            )
        )

        repository.backfillFromFacts()

        val wifeEntity = db.memoryGraphDao().findEntityByAlias("жена")
        assertEquals("Анна", wifeEntity?.canonicalName)
        assertEquals(GraphEntity.GENDER_FEMALE, wifeEntity?.gender)

        val namePlan = requireNotNull(MemoryGraphQueryParser.plan("Как зовут жену?"))
        val nameResult = requireNotNull(repository.resolve(namePlan)) { "No graph result" }
        val nameValues = nameResult.entities.flatMap { view -> view.attributes.map { it.value } }
        assertTrue(nameValues.contains("Анна"))

        val addressPlan = requireNotNull(MemoryGraphQueryParser.plan("Где живёт жена?"))
        val addressResult = requireNotNull(repository.resolve(addressPlan)) { "No address result" }
        val addressValues = addressResult.entities.flatMap { view -> view.attributes.map { it.value } }
        assertTrue(addressValues.contains("Москва"))

        val prompt = repository.formatForPrompt(nameResult)
        assertTrue(prompt.contains("Анна"))
    }

    @Test
    fun motherInLawFlatFactResolvesDirectRelation() = runBlocking {
        db.memoryDao().insertPermanent(
            PermanentMemory(
                id = "mother-in-law-fact",
                category = "personal_info",
                key = "mother_in_law_name",
                value = "Ольга",
                confidence = 0.95f,
                scope = "user",
                status = PermanentMemory.STATUS_CONFIRMED,
                updatedAt = System.currentTimeMillis()
            )
        )
        repository.backfillFromFacts()

        val plan = requireNotNull(MemoryGraphQueryParser.plan("Как зовут свекровь?"))
        val result = requireNotNull(repository.resolve(plan))
        assertTrue(result.entities.any { view -> view.entity.canonicalName == "Ольга" })
    }

    @Test
    fun deterministicParserWorksWithoutQuestionMarkOnAndroid() {
        val plan = requireNotNull(MemoryGraphQueryParser.plan("как зовут жену"))
        assertTrue(plan.paths.contains(listOf("spouse")))
        assertEquals(MemoryAttributeKeys.NAME, plan.attribute)
    }

    @Test
    fun structuredExtractionCreatesRelatedPerson() = runBlocking {
        repository.applyExtraction(
            entities = listOf(
                GraphEntityInput(
                    ref = "e1",
                    name = "Мария",
                    aliases = listOf("жена"),
                    confidence = 0.95f,
                    gender = GraphEntity.GENDER_FEMALE
                )
            ),
            relations = listOf(
                GraphRelationInput(fromRef = "self", type = "spouse", toRef = "e1", confidence = 0.95f)
            ),
            attributes = listOf(
                GraphAttributeInput("e1", "name", "Мария", 0.95f),
                GraphAttributeInput("e1", "address", "Казань", 0.9f)
            )
        )

        val plan = requireNotNull(MemoryGraphQueryParser.plan("Как зовут жену?"))
        val result = requireNotNull(repository.resolve(plan))
        assertEquals("Мария", result.entities.single().entity.canonicalName)
        assertTrue(result.entities.single().attributes.any { it.value == "Мария" })
    }
}
