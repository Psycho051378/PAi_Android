package com.pai.android.agent.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.Gson
import com.pai.android.PaiApplication
import com.pai.android.data.model.AgentStepEntity
import com.pai.android.data.model.AgentTaskEntity
import dagger.hilt.android.EntryPointAccessors
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Сквозная проверка точного resume: задача продолжается с подтверждённого
 * шага, ранее выполненные шаги не перезапускаются, их результаты попадают
 * в итоговый ответ.
 */
@RunWith(AndroidJUnit4::class)
class AgentResumeInstrumentedTest {

    private val gson = Gson()

    @Test
    fun resumesFromApprovedStepAndKeepsEarlierOutput() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PaiApplication>()
        val entry = EntryPointAccessors.fromApplication(app, DebugAgentEntryPoint::class.java)
        val runner = entry.agentTaskRunner()
        val repository = entry.agentTaskRepository()
        val memory = entry.memoryRepository()

        val taskId = UUID.randomUUID().toString()
        val key = "resume_test_${System.currentTimeMillis()}"
        val factValue = "exact resume value"
        val plan = TaskPlan(
            goal = "Проверить точный resume",
            steps = listOf(
                TaskStepSpec(
                    index = 0,
                    title = "Справка",
                    skill = "app_help",
                    params = mapOf("command" to "help_list"),
                    outputVariable = "prior",
                    effect = StepEffect.READ
                ),
                TaskStepSpec(
                    index = 1,
                    title = "Сохранить факт",
                    skill = "memory",
                    params = mapOf(
                        "command" to "save_fact",
                        "category" to "tasks",
                        "key" to key,
                        "value" to factValue
                    ),
                    outputVariable = "saved",
                    effect = StepEffect.LOCAL_WRITE
                ),
                TaskStepSpec(
                    index = 2,
                    title = "Прочитать факт",
                    skill = "memory",
                    params = mapOf(
                        "command" to "get_fact",
                        "category" to "tasks",
                        "key" to key
                    ),
                    outputVariable = "read",
                    effect = StepEffect.READ
                )
            )
        )
        val priorOutput = "PRIOR_STEP_OUTPUT"
        val steps = listOf(
            step(taskId, 0, "app_help", AgentStepStatus.COMPLETED, observation = priorOutput),
            step(taskId, 1, "memory", AgentStepStatus.AWAITING_APPROVAL),
            step(taskId, 2, "memory", AgentStepStatus.PENDING)
        )

        repository.createTask(
            AgentTaskEntity(
                id = taskId,
                chatId = "resume_test_chat",
                goal = plan.goal,
                query = plan.goal,
                status = AgentTaskStatus.AWAITING_APPROVAL.name,
                planJson = gson.toJson(plan)
            )
        )
        steps.forEach { repository.saveStep(it) }

        try {
            val result = runner.resumeTask(
                taskId = taskId,
                approvedStepId = steps[1].id,
                scheduledTaskId = "resume-test-scheduled",
                scheduledTaskName = "Resume test",
                approvalPolicy = TaskApprovalPolicy(ApprovalMode.ASK_EVERY)
            )

            assertTrue(result.error ?: "", result.success)
            assertTrue(
                "Итоговый ответ должен содержать результат выполненного ранее шага",
                result.answer.contains(priorOutput)
            )
            assertTrue(result.answer.contains(factValue))

            val savedSteps = repository.getSteps(taskId)
            assertEquals(
                AgentStepStatus.COMPLETED.name,
                savedSteps.first { it.stepIndex == 0 }.status
            )
            assertEquals(
                priorOutput,
                savedSteps.first { it.stepIndex == 0 }.observation
            )
            assertEquals(
                AgentStepStatus.COMPLETED.name,
                savedSteps.first { it.stepIndex == 1 }.status
            )
            assertEquals(
                AgentStepStatus.COMPLETED.name,
                savedSteps.first { it.stepIndex == 2 }.status
            )
            assertEquals(
                AgentTaskStatus.COMPLETED.name,
                repository.getTask(taskId)?.status
            )
        } finally {
            memory.getFactByCategoryAndKey("tasks", key)?.let { memory.deletePermanentFact(it.id) }
            repository.deleteTask(taskId)
        }
    }

    private fun step(
        taskId: String,
        index: Int,
        skill: String,
        status: AgentStepStatus,
        observation: String? = null
    ) = AgentStepEntity(
        id = "resume-step-$index-${UUID.randomUUID()}",
        taskId = taskId,
        stepIndex = index,
        title = "Шаг $index",
        skill = skill,
        paramsJson = "{}",
        effect = StepEffect.READ.name,
        risk = RiskLevel.LOW.name,
        status = status.name,
        observation = observation,
        verificationJson = gson.toJson(VerificationSpec.nonEmpty())
    )
}
