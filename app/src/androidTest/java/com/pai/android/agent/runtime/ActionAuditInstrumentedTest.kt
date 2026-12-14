package com.pai.android.agent.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.PaiApplication
import com.pai.android.data.model.AuditDecision
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверяет durable-запись журнала действий и редактирование параметров
 * на реальной Room-базе.
 */
@RunWith(AndroidJUnit4::class)
class ActionAuditInstrumentedTest {

    @Test
    fun recordsDecisionsWithoutLeakingSecrets() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PaiApplication>()
        val repository = EntryPointAccessors
            .fromApplication(app, DebugAgentEntryPoint::class.java)
            .actionAuditRepository()
        val marker = "audit-test-${System.currentTimeMillis()}"

        repository.record(
            taskId = marker,
            taskName = "Тестовая задача",
            stepId = "step-1",
            stepTitle = "Отправка письма",
            skill = "email",
            effect = "EXTERNAL",
            risk = "HIGH",
            group = "EXTERNAL",
            decision = AuditDecision.USER_APPROVED,
            reason = "Подтверждено пользователем",
            params = mapOf("to" to "user@example.com", "token" to "secret-token")
        )
        repository.record(
            taskId = marker,
            taskName = "Тестовая задача",
            stepId = "step-2",
            stepTitle = "Удаление файла",
            skill = "file_system",
            effect = "IRREVERSIBLE",
            risk = "HIGH",
            group = "DESTRUCTIVE",
            decision = AuditDecision.USER_REJECTED,
            reason = "Отклонено пользователем"
        )

        val entries = repository.observeRecent(50).first().filter { it.taskId == marker }

        assertTrue(entries.any { it.decision == AuditDecision.USER_APPROVED.name })
        assertTrue(entries.any { it.decision == AuditDecision.USER_REJECTED.name })
        val approved = entries.first { it.decision == AuditDecision.USER_APPROVED.name }
        assertTrue(approved.paramsPreview.contains("to=user@example.com"))
        assertFalse(approved.paramsPreview.contains("secret-token"))
        assertTrue(approved.paramsPreview.contains("token=***"))
    }
}
