package com.pai.android.agent.rag

import com.pai.android.agent.runtime.RiskLevel
import com.pai.android.agent.runtime.StepEffect
import com.pai.android.agent.runtime.TaskPlan
import com.pai.android.agent.runtime.TaskStepSpec
import com.pai.android.agent.runtime.VerificationSpec
import com.pai.android.data.model.RagHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RagContextBuilderTest {

    private fun hit(index: Int, score: Double, text: String = "Фрагмент $index") = RagHit(
        documentId = "doc-$index",
        documentTitle = "Документ $index",
        sourceKey = "file:$index",
        chunkIndex = index,
        text = text,
        score = score
    )

    @Test
    fun injectsRelevantHitsForImplicitQuery() {
        val hits = listOf(hit(0, 0.9), hit(1, 0.7))

        assertTrue(RagContextBuilder.shouldInject("как работает увлажнитель", hits))
    }

    @Test
    fun skipsLowConfidenceAndEmptyHits() {
        assertFalse(RagContextBuilder.shouldInject("увлажнитель", emptyList()))
        assertFalse(RagContextBuilder.shouldInject("увлажнитель", listOf(hit(0, 0.2))))
    }

    @Test
    fun explicitDocumentQueryOverridesThreshold() {
        val hits = listOf(hit(0, 0.1))

        assertTrue(RagContextBuilder.shouldInject("найди в документах про увлажнитель", hits))
    }

    @Test
    fun liveWebQueryDoesNotPullDocuments() {
        val hits = listOf(hit(0, 5.0))

        assertFalse(RagContextBuilder.shouldInject("какая погода завтра", hits))
    }

    @Test
    fun formatKeepsOnlyTopThreeHits() {
        val hits = listOf(
            hit(0, 3.0, "Первый уникальный фрагмент"),
            hit(1, 2.0, "Второй уникальный фрагмент"),
            hit(2, 1.0, "Третий уникальный фрагмент"),
            hit(3, 0.5, "Четвёртый уникальный фрагмент")
        )

        val block = RagContextBuilder.format("найди в документах", hits)

        assertTrue(block.contains("Первый уникальный фрагмент"))
        assertTrue(block.contains("Третий уникальный фрагмент"))
        assertFalse(block.contains("Четвёртый уникальный фрагмент"))
        assertTrue(block.contains("Документ 1"))
        assertTrue(block.contains("ЛОКАЛЬНЫЙ ИНДЕКС"))
    }

    @Test
    fun dialogueExpansionUsesPreviousInstallAnswer() {
        val context = """
            [ПОСЛЕДНИЙ ДИАЛОГ]
            Пользователь: что ты знаешь про rag and voice?
            Ассистент: Это бот для Telegram и MAX. Установка на Linux: ./install.sh
            Не утверждай, что задачи не было.

            [ПАМЯТЬ]
            ...
        """.trimIndent()

        assertTrue(RagContextBuilder.shouldUseDialogue("а как его установить на линукс?"))
        val expanded = RagContextBuilder.expandQuery("а как его установить на линукс?", context)

        assertTrue(expanded.startsWith("а как его установить на линукс?"))
        assertTrue(expanded.contains("./install.sh"))
        assertFalse(expanded.contains("[ПАМЯТЬ]"))
    }

    @Test
    fun selfContainedQueryDoesNotNeedDialogue() {
        assertFalse(RagContextBuilder.shouldUseDialogue("напиши стихотворение про осень"))
    }

    @Test
    fun localOnlyPlanReplacesWebReadPlan() {
        val plan = TaskPlan(
            goal = "установка",
            steps = listOf(
                step(0, "web_search"),
                step(1, "ai_chat")
            )
        )

        val local = RagContextBuilder.localOnlyPlan(
            "а как его установить на линукс?",
            plan
        )

        assertNotNull(local)
        assertEquals(1, local!!.steps.size)
        assertEquals("ai_chat", local.steps.first().skill)
    }

    @Test
    fun localOnlyPlanKeepsMixedActions() {
        val plan = TaskPlan(
            goal = "установка и файл",
            steps = listOf(
                step(0, "web_search"),
                step(1, "file_system", StepEffect.LOCAL_WRITE)
            )
        )

        assertNull(
            RagContextBuilder.localOnlyPlan("а как его установить на линукс?", plan)
        )
    }

    @Test
    fun localOnlyPlanSkipsExplicitWebQuery() {
        val plan = TaskPlan(
            goal = "поиск",
            steps = listOf(step(0, "web_search"))
        )

        assertNull(
            RagContextBuilder.localOnlyPlan("найди в интернете инструкцию", plan)
        )
    }

    private fun step(
        index: Int,
        skill: String,
        effect: StepEffect = StepEffect.READ
    ) = TaskStepSpec(
        index = index,
        title = skill,
        skill = skill,
        params = mapOf("query" to "test"),
        effect = effect,
        risk = RiskLevel.LOW,
        verification = VerificationSpec.nonEmpty()
    )
}
