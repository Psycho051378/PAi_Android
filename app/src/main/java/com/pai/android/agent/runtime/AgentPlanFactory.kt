package com.pai.android.agent.runtime

import com.pai.android.agent.skills.office.DocumentSpecCodec
import com.pai.android.agent.AgentPlan
import com.pai.android.agent.AgentPlanQuality
import com.pai.android.agent.PlannerStep
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Превращает план существующего AgentPlanner в типизированный TaskPlan:
 * добавляет класс эффекта, риск, проверку и лимиты.
 */
@Singleton
class AgentPlanFactory @Inject constructor(
    private val policy: AgentActionPolicy
) {

    fun fromPlanner(goal: String, plan: AgentPlan): TaskPlan {
        val steps = plan.steps.mapIndexed { index, step ->
            val decision = policy.classify(step.skillName, step.params)
            TaskStepSpec(
                index = index,
                title = step.description.ifBlank { step.skillName },
                skill = step.skillName,
                params = step.params,
                outputVariable = step.outputVariable,
                effect = decision.effect,
                risk = decision.risk,
                verification = verificationFor(step, decision),
                expectation = defaultExpectation(step, decision),
                timeoutMs = when {
                    step.skillName == "audio" &&
                        step.params["command"]?.toString() == "transcribe_file" -> 600_000L
                    step.skillName == "deep_research" -> 2_400_000L
                    step.skillName in setOf("project_build", "project_fix", "project_test") ->
                        600_000L
                    step.skillName in setOf("web_search", "web_fetch") -> 45_000L
                    decision.effect == StepEffect.READ -> 90_000L
                    else -> 120_000L
                },
                maxAttempts = if (decision.effect == StepEffect.READ) 2 else 1,
                idempotent = decision.effect == StepEffect.READ,
                expectedOutput = expectedOutputFor(step, decision, goal)
            )
        }
        return TaskPlan(
            goal = goal,
            steps = steps,
            reasoning = plan.reasoning,
            riskLevel = steps.map { it.risk }.maxOrNull() ?: RiskLevel.LOW
        )
    }

    /**
     * Безопасный fallback, если планировщик не дал валидный план:
     * один шаг legacy-движка (внутри него остаются его собственные проверки).
     */
    /**
     * Явный запрос на создание навыка не отдаём на волю планировщика:
     * фиксируем шаг skill_forge и обязательное подтверждение.
     */
    fun forge(goal: String): TaskPlan = TaskPlan(
        goal = goal,
        steps = listOf(
            TaskStepSpec(
                index = 0,
                title = "Создать навык",
                skill = "skill_forge",
                params = mapOf("goal" to goal),
                effect = StepEffect.IRREVERSIBLE,
                risk = RiskLevel.CRITICAL,
                verification = VerificationSpec.always("Навык создан, подписан и сохранён выключенным"),
                expectation = "Манифест и скрипт записаны; навык ждёт проверки кода",
                maxAttempts = 1
            )
        ),
        reasoning = "Self-forged skill"
    )

    /**
     * Явная команда «открой <url>» не должна зависеть от настроения модели:
     * открываем встроенный браузер одним детерминированным шагом.
     */
    fun openUrl(goal: String, url: String): TaskPlan = TaskPlan(
        goal = goal,
        steps = listOf(
            TaskStepSpec(
                index = 0,
                title = "Открыть сайт",
                skill = "browser",
                params = mapOf("command" to "dom_open", "url" to url),
                effect = StepEffect.READ,
                risk = RiskLevel.MEDIUM,
                verification = VerificationSpec.nonEmpty(),
                expectation = "Страница открыта в видимом браузере",
                timeoutMs = 45_000L,
                maxAttempts = 2,
                idempotent = true,
                expectedOutput = OutputKind.TEXT
            )
        ),
        reasoning = "URL + команда открытия: детерминированный шаг browser dom_open"
    )

    /**
     * Follow-up «транскрибируй эту запись»: берём точный путь из контекста
     * и не даём модели заменить обработку файла новым включением микрофона.
     */
    fun transcribeFile(goal: String, path: String): TaskPlan = TaskPlan(
        goal = goal,
        steps = listOf(
            TaskStepSpec(
                index = 0,
                title = "Транскрибировать запись",
                skill = "audio",
                params = mapOf("command" to "transcribe_file", "path" to path),
                effect = StepEffect.EXTERNAL,
                risk = RiskLevel.HIGH,
                verification = VerificationSpec.nonEmpty(),
                expectation = "Текст транскрипции и путь к сохранённой заметке",
                timeoutMs = 600_000L,
                maxAttempts = 1,
                idempotent = false,
                expectedOutput = OutputKind.TEXT
            )
        ),
        reasoning = "Сохранённый аудиофайл из контекста: детерминированный transcribe_file"
    )

    /**
     * Тривиальный чат: не тратим отдельный вызов LLM на планирование.
     */
    fun chatOnly(goal: String, query: String): TaskPlan = TaskPlan(
        goal = goal,
        steps = listOf(
            TaskStepSpec(
                index = 0,
                title = "Ответить",
                skill = "ai_chat",
                params = mapOf("query" to query),
                effect = StepEffect.READ,
                risk = RiskLevel.LOW,
                verification = VerificationSpec.nonEmpty(),
                expectation = "Непустой ответ AI",
                maxAttempts = 1,
                expectedOutput = OutputKind.TEXT
            )
        ),
        reasoning = "Тривиальный запрос: сразу ответ"
    )

    fun fallback(goal: String, query: String): TaskPlan = TaskPlan(
        goal = goal,
        steps = listOf(
            TaskStepSpec(
                index = 0,
                title = "Выполнить запрос",
                skill = "agent_query",
                params = mapOf("query" to query),
                effect = StepEffect.READ,
                risk = RiskLevel.MEDIUM,
                verification = VerificationSpec.nonEmpty(),
                expectation = "Непустой ответ агента",
                maxAttempts = 1
            )
        ),
        reasoning = "Fallback: типизированный план не прошёл проверку"
    )

    /**
     * Безопасный fallback: не отдаём файловую задачу непрозрачному
     * agent_query, который может ответить исходником. Собираем результат
     * текстом и пишем его в файл отдельным шагом.
     */
    fun fallbackFor(goal: String, query: String): TaskPlan {
        return if (!AgentPlanQuality.isCodeTask(query) &&
            AgentPlanQuality.requiresFileOutput(query)
        ) {
            fileOutputFallback(goal, query)
        } else {
            fallback(goal, query)
        }
    }

    fun fileOutputFallback(goal: String, query: String): TaskPlan {
        val steps = mutableListOf<TaskStepSpec>()
        var index = 0
        if (AgentPlanQuality.needsWebSearch(query)) {
            steps += TaskStepSpec(
                index = index++,
                title = "Поиск актуальных данных",
                skill = "web_search",
                params = mapOf("command" to "web_search", "query" to query),
                outputVariable = "web_data",
                effect = StepEffect.READ,
                risk = RiskLevel.LOW,
                verification = VerificationSpec.nonEmpty(),
                expectation = "Непустая выдача поиска",
                timeoutMs = 45_000L,
                maxAttempts = 1,
                expectedOutput = OutputKind.TEXT
            )
        }
        steps += TaskStepSpec(
            index = index++,
            title = "Подготовка текста отчёта",
            skill = "ai_chat",
            params = mapOf(
                "query" to buildString {
                    append("Подготовь готовый итоговый текст по запросу пользователя: ")
                    append(query)
                    if (steps.any { it.skill == "web_search" }) {
                        append(". Используй только результаты поиска: {web_data}")
                    }
                    append(". Верни только текст отчёта, без кода, без скриптов и без markdown-обёрток. ")
                    append("Не выдумывай данные и не описывай, как их получить.")
                }
            ),
            outputVariable = "report",
            effect = StepEffect.READ,
            risk = RiskLevel.LOW,
            verification = VerificationSpec.nonEmpty(),
            expectation = "Готовый текст отчёта",
            timeoutMs = 90_000L,
            maxAttempts = 2,
            expectedOutput = OutputKind.TEXT
        )
        val outputPath = AgentPlanQuality.suggestOutputPath(query)
        steps += TaskStepSpec(
            index = index++,
            title = "Сохранение отчёта в файл",
            skill = "file_system",
            params = mapOf(
                "command" to "write_file",
                "path" to outputPath,
                "content" to "{report}"
            ),
            outputVariable = "saved",
            effect = StepEffect.LOCAL_WRITE,
            risk = RiskLevel.MEDIUM,
            verification = VerificationSpec.fileExists(outputPath),
            expectation = "Файл создан и содержит отчёт",
            timeoutMs = 120_000L,
            maxAttempts = 1,
            idempotent = false,
            expectedOutput = OutputKind.FILE
        )
        steps += TaskStepSpec(
            index = index,
            title = "Краткий ответ пользователю",
            skill = "ai_chat",
            params = mapOf(
                "query" to "Кратко ответь пользователю: результат сохранён в {saved.path}. " +
                    "Приведи главные выводы из отчёта: {report}. Не пиши код."
            ),
            outputVariable = "final_answer",
            effect = StepEffect.READ,
            risk = RiskLevel.LOW,
            verification = VerificationSpec.nonEmpty(),
            expectation = "Краткий текстовый ответ",
            timeoutMs = 90_000L,
            maxAttempts = 2,
            expectedOutput = OutputKind.TEXT
        )
        return TaskPlan(
            goal = goal,
            steps = steps,
            reasoning = "Fallback: текст результата, затем запись в файл",
            riskLevel = RiskLevel.MEDIUM
        )
    }

    /**
     * Тип результата, если планировщик не указал его сам. Для ai_chat
     * по умолчанию TEXT; CODE — только когда сам шаг просит код.
     */
    private fun expectedOutputFor(
        step: PlannerStep,
        decision: ActionDecision,
        goal: String
    ): OutputKind {
        if (step.expectedOutput != OutputKind.ANY) return step.expectedOutput
        val skill = step.skillName.trim().lowercase().removePrefix("tool_")
        val normalizedParams = ToolCommandAliases.normalize(step.skillName, step.params)
        val command = (normalizedParams["command"] ?: normalizedParams["action"] ?: "")
            .toString().trim().lowercase()
        return when {
            skill == "python" -> OutputKind.CODE
            skill == "file_system" && command in setOf("write_file", "append_file") -> OutputKind.FILE
            skill in setOf("file_system", "web_search", "web_fetch", "document_analysis",
                "project_analyzer", "project_build", "project_test", "office") -> OutputKind.TEXT
            skill == "ai_chat" -> {
                val stepQuery = step.params["query"]?.toString().orEmpty()
                if (AgentPlanQuality.isCodeTask(stepQuery) ||
                    (AgentPlanQuality.isCodeTask(goal) && AgentPlanQuality.isCodeTask(stepQuery))
                ) {
                    OutputKind.CODE
                } else {
                    OutputKind.TEXT
                }
            }
            decision.effect == StepEffect.READ -> OutputKind.TEXT
            else -> OutputKind.ANY
        }
    }

    private fun verificationFor(
        step: PlannerStep,
        decision: ActionDecision
    ): VerificationSpec {
        val path = step.params["path"]?.toString()?.takeIf { it.isNotBlank() }
        val skill = step.skillName.trim().lowercase().removePrefix("tool_")
        val normalized = ToolCommandAliases.normalize(step.skillName, step.params)
        val command = (normalized["command"] ?: normalized["action"] ?: normalized["operation"] ?: "")
            .toString().trim().lowercase()
        val query = (normalized["query"] ?: normalized["q"] ?: "").toString().lowercase()
        val documentOperation = DocumentSpecCodec.parse(normalized["document"])
            ?.operation?.lowercase()
        val officeRead = documentOperation == "read" ||
            command.startsWith("read") || command.contains("get") ||
            query.contains("прочитай") || query.contains("открой") ||
            query.contains("open") || query.startsWith("read")
        return when {
            // Проверяем факт отправки, а не непустой текст (раньше check-письма
            // могли сойти за успешную отправку).
            skill == "email" && command in setOf(
                "email_send", "send", "email_forward", "forward"
            ) -> VerificationSpec.dataKey("sent")

            // Создание документа подтверждается реальным файлом и readback-проверкой.
            skill == "office" && !officeRead -> VerificationSpec.document(path)

            skill == "deep_research" && command in setOf("start", "research", "run", "export", "", "deep_research") ->
                VerificationSpec.document()

            // path здесь — исходная запись, а не результат: проверяем текст,
            // который вернул transcribe_file.
            skill == "audio" && command == "transcribe_file" -> VerificationSpec.nonEmpty()

            decision.effect == StepEffect.READ -> VerificationSpec.nonEmpty()
            decision.effect == StepEffect.EXTERNAL || decision.effect == StepEffect.IRREVERSIBLE ->
                VerificationSpec.always("Внешнее действие выполнено после подтверждения")
            path != null -> VerificationSpec.fileExists(path)
            else -> VerificationSpec.nonEmpty()
        }
    }

    private fun defaultExpectation(step: PlannerStep, decision: ActionDecision): String {
        return when (decision.effect) {
            StepEffect.READ -> "Шаг вернёт непустой результат"
            StepEffect.LOCAL_WRITE -> "Локальное изменение выполнено"
            StepEffect.EXTERNAL -> "Внешнее действие выполнено"
            StepEffect.IRREVERSIBLE -> "Необратимое действие выполнено после подтверждения"
        }
    }
}
