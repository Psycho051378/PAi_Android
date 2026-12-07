package com.pai.android.agent.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.PaiApplication
import com.pai.android.agent.rag.RagContextBuilder
import com.pai.android.data.model.RagDocumentKind
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверяет реальную индексацию и лексический поиск через Room.
 */
@RunWith(AndroidJUnit4::class)
class RagRepositoryInstrumentedTest {

    @Test
    fun indexesAndFindsDocumentChunk() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PaiApplication>()
        val repository = EntryPointAccessors
            .fromApplication(app, DebugAgentEntryPoint::class.java)
            .ragRepository()
        val marker = "ragtest${System.currentTimeMillis()}"
        val title = "Тестовый документ $marker"
        val sourceKey = "test:$marker"

        try {
            val result = repository.indexText(
                sourceKey = sourceKey,
                title = title,
                kind = RagDocumentKind.NOTE,
                mimeType = "text/plain",
                text = "Здесь описан уникальный увлажнитель $marker с автозаправкой."
            )
            assertTrue(result.error ?: "", result.success)
            assertTrue(result.chunks >= 1)

            val hits = repository.search("увлажнитель $marker", limit = 3)
            assertTrue(hits.isNotEmpty())
            assertEquals(title, hits.first().documentTitle)
            assertTrue(hits.first().text.contains(marker))
        } finally {
            val doc = repository.documentBySource(sourceKey)
            if (doc != null) repository.deleteDocument(doc.id)
        }
    }

    @Test
    fun realSearchFeedsAutomaticContext() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PaiApplication>()
        val repository = EntryPointAccessors
            .fromApplication(app, DebugAgentEntryPoint::class.java)
            .ragRepository()
        val marker = "autotest${System.currentTimeMillis()}"
        val title = "Автоконтекст $marker"
        val sourceKey = "test:auto:$marker"

        try {
            val result = repository.indexText(
                sourceKey = sourceKey,
                title = title,
                kind = RagDocumentKind.NOTE,
                mimeType = "text/plain",
                text = "В спальне стоит увлажнитель $marker. Ночью он работает тихо."
            )
            assertTrue(result.error ?: "", result.success)

            val query = "что известно про увлажнитель $marker"
            val hits = repository.search(query, limit = 3)

            assertTrue(RagContextBuilder.shouldInject(query, hits))
            val block = RagContextBuilder.format(query, hits)
            assertTrue(block.contains(title))
            assertTrue(block.contains(marker))
        } finally {
            val doc = repository.documentBySource(sourceKey)
            if (doc != null) repository.deleteDocument(doc.id)
        }
    }

    @Test
    fun implicitQueryLandsInAgentTaskContext() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PaiApplication>()
        val entry = EntryPointAccessors.fromApplication(app, DebugAgentEntryPoint::class.java)
        val rag = entry.ragRepository()
        val tasks = entry.agentTaskRepository()
        val runner = entry.agentTaskRunner()
        val marker = "ctx${System.currentTimeMillis()}"
        val sourceKey = "test:ctx:$marker"
        val chatId = "auto-rag-$marker"
        var taskId: String? = null

        try {
            val result = rag.indexText(
                sourceKey = sourceKey,
                title = "Заметка $marker",
                kind = RagDocumentKind.NOTE,
                mimeType = "text/plain",
                text = "Увлажнитель $marker обслуживается раз в месяц, фильтр меняется."
            )
            assertTrue(result.error ?: "", result.success)

            // Провайдер может быть не настроен: задача всё равно создаётся
            // до планирования, и её контекст уже содержит RAG-фрагменты.
            runner.run(
                AgentRunRequest(
                    query = "расскажи, что известно про увлажнитель $marker",
                    context = "",
                    chatId = chatId,
                    interactiveApproval = false
                )
            )

            val task = tasks.getLatestForChat(chatId)
            assertNotNull(task)
            taskId = task?.id
            assertTrue(task!!.context.contains("ЛОКАЛЬНЫЙ ИНДЕКС"))
            assertTrue(task.context.contains(marker))
        } finally {
            taskId?.let { tasks.deleteTask(it) }
            val doc = rag.documentBySource(sourceKey)
            if (doc != null) rag.deleteDocument(doc.id)
        }
    }

    @Test
    fun linuxFollowUpUsesDialogueAndFindsInstructions() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PaiApplication>()
        val entry = EntryPointAccessors.fromApplication(app, DebugAgentEntryPoint::class.java)
        val rag = entry.ragRepository()
        val tasks = entry.agentTaskRepository()
        val runner = entry.agentTaskRunner()
        val marker = "linux${System.currentTimeMillis()}"
        val documentMarker = "PAIRAG_DOC_$marker"
        val sourceKey = "test:linux:$marker"
        val chatId = "auto-rag-linux-$marker"
        var taskId: String? = null

        try {
            val result = rag.indexText(
                sourceKey = sourceKey,
                title = "PAiRAG — установка на Linux",
                kind = RagDocumentKind.NOTE,
                mimeType = "text/markdown",
                text = "## Установка на Linux\n" +
                    "Распакуйте архив, выполните chmod +x install.sh и ./install.sh.\n" +
                    "Проверка: docker compose exec bot python scripts/preflight.py.\n" +
                    "Маркер: $documentMarker"
            )
            assertTrue(result.error ?: "", result.success)

            val dialogue = """
                [ПОСЛЕДНИЙ ДИАЛОГ]
                Пользователь: что ты знаешь про rag and voice?
                Ассистент: Это бот с базой знаний для Telegram и MAX.
                Не утверждай, что задачи не было.
            """.trimIndent()

            runner.run(
                AgentRunRequest(
                    query = "а как его установить на линукс?",
                    context = dialogue,
                    chatId = chatId,
                    interactiveApproval = false
                )
            )

            val task = tasks.getLatestForChat(chatId)
            assertNotNull(task)
            taskId = task?.id
            assertTrue(
                "Follow-up должен подтянуть инструкцию из RAG",
                task!!.context.contains(documentMarker)
            )
        } finally {
            taskId?.let { tasks.deleteTask(it) }
            val doc = rag.documentBySource(sourceKey)
            if (doc != null) rag.deleteDocument(doc.id)
        }
    }
}
