package com.pai.android.agent.runtime

import com.pai.android.agent.skills.office.DocumentSpecCodec
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.ToolRegistry
import com.pai.android.agent.mcp.McpSchemaFormatter
import com.pai.android.data.memory.MemorySafety
import com.pai.android.data.repository.SmartRouterRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Планировщик гибридной задачи.
 *
 * Управляющая (облачная) модель возвращает типизированный JSON-план;
 * локальные/облачные шаги и зависимости валидируются до запуска.
 */
@Singleton
class HybridPlanFactory @Inject constructor(
    private val gateway: HybridModelGateway,
    private val routerRepository: SmartRouterRepository,
    private val skillRegistry: SkillRegistry,
    private val toolRegistry: ToolRegistry,
    private val policy: AgentActionPolicy
) {

    suspend fun shouldUseHybrid(request: AgentRunRequest): Boolean {
        val config = routerRepository.get()
        if (!config.enabled || !config.enableHybrid) return false
        if (request.query.isBlank() || request.query.length < 20) return false
        // Планировщик гибрида облачный: не отправляем туда явные секреты.
        if (MemorySafety.looksLikeSecret(request.query) ||
            MemorySafety.looksLikeSecret(request.context)
        ) {
            return false
        }
        val lower = request.query.trim().lowercase()
        if (lower.startsWith("привет") || lower.startsWith("hello") ||
            lower.startsWith("hi") || lower == "ок" || lower == "ok"
        ) {
            return false
        }
        return gateway.cloudAvailable() && gateway.localConfigured()
    }

    suspend fun createPlan(request: AgentRunRequest): TaskPlan? {
        if (!gateway.cloudAvailable()) return null
        if (!gateway.ensureLocalLoaded()) return null
        val profile = gateway.localProfile()
        if (!profile.available) return null

        val availableTools = buildList {
            skillRegistry.getAllSkills()
                .filter { it.name != "ai_chat" && it.name != "external" }
                .forEach { skill ->
                    add("- ${skill.name}: ${skill.description.take(160)}")
                    skill.getToolSchema()?.let { schema ->
                        add("  params: ${McpSchemaFormatter.compact(schema, maxChars = 2400)}")
                    }
                }
            toolRegistry.getAllTools().forEach { tool ->
                if (tool.name != "ai_chat") add("- ${tool.name}: ${tool.description.take(160)}")
            }
            add("- project_build: создать многофайловый проект (игра/сайт/приложение/скрипт) со спецификацией, файлами, проверками и repair")
            add("- project_fix: исправить/доработать уже созданный проект по замечанию пользователя; params: feedback")
            add("- project_test: запустить сгенерированные тесты проекта; для Python — реальный runtime-прогон (требует подтверждения), для остальных языков — честный отказ")
        }.joinToString("\n")

        val prompt = buildString {
            appendLine("Ты — управляющий планировщик мобильного агента.")
            appendLine("Разбей задачу пользователя на короткий DAG шагов и верни ТОЛЬКО JSON.")
            appendLine()
            appendLine("Правила:")
            appendLine("- 1–8 шагов, у каждого уникальный id (s1, s2, ...).")
            appendLine("- kind: tool | local | cloud | synthesis.")
            appendLine("- tool — только навык/инструмент из списка ниже; укажи skill и params.")
            appendLine("- local — короткая классификация/извлечение/переписывание/суммаризация небольшого текста.")
            appendLine("- cloud — анализ, код, длинный контекст, творчество, сравнение.")
            appendLine("- synthesis обязателен, зависит от всех остальных шагов; именно он собирает финальный ответ.")
            appendLine("- depends_on — массив id шагов, чьи результаты нужны на входе.")
            appendLine("- output: text | code | file | any. Для ответа/отчёта — text, для исходного кода — code,")
            appendLine("  для file_system.write_file — file. cloud/local/synthesis обычно text.")
            appendLine("- local_only=true только для приватных данных, которые нельзя отправлять в облако.")
            appendLine("- Для игры, сайта, приложения, скрипта или проекта из нескольких файлов используй tool project_build с goal, а не один cloud-шаг.")
            appendLine("- Если в контексте есть АКТИВНЫЙ ПРОЕКТ и пользователь просит исправить/доработать его — используй tool project_fix с feedback, не project_build.")
            appendLine("- Для Python-проекта после project_build добавь project_test; это запуск сгенерированного кода и требует подтверждения. Для web/JVM runtime-проверки на устройстве нет.")
            appendLine("- Не выдумывай навыки, результаты и зависимости.")
            appendLine("- file_system: используй только команды list_files, read_file, write_file, append_file,")
            appendLine("  create_folder, delete, move, rename, copy, get_file_info, edit_file. Не пиши read/list/write/save.")
            appendLine("- memory: используй только save_fact, search_facts, get_fact, update_fact, delete_fact. Не пиши search/save/get.")
            appendLine("- list_files возвращает {s1.path} (и {s1.primary_path}), если найден ровно один файл.")
            appendLine("  Для read_file передавай {s1.path}, а не {s1}: иначе в path попадёт весь текст списка.")
            appendLine("- Если шаг зависит от файла из предыдущего шага, используй точный путь из data, а не пересказ.")
            appendLine()
            appendLine("Доступные навыки и инструменты:")
            appendLine(availableTools.ifBlank { "- (нет)" })
            appendLine()
            appendLine("Контракты параметров для tool-шагов:")
            appendLine("- office: document={operation:create|read|append|edit, format:xlsx|docx|pptx, path, content}.")
            appendLine("  Excel: content.sheets[{name,columns,row_count,rows}]; Word: content.sections[{heading,paragraphs,bullets,table}];")
            appendLine("  PPTX: content.slides[{layout,title,subtitle,bullets}]. Можно передать content.generate.instructions и точный row_count/slide_count.")
            appendLine("- email: command=email_send (для отправки), to, subject, body, file_path=<вложение>.")
            appendLine("  Для созданного файла бери путь из office-шага: file_path={sN.path}, не выдумывай имя.")
            appendLine("- file_system: command=list_files|read_file|write_file|append_file|create_folder|delete|move|rename|copy|get_file_info|edit_file, path, content.")
            appendLine("- deep_research: action=start, question, depth=quick|standard|deep, formats=[md,html,docx].")
            appendLine("  Не эмулируй глубокое исследование несколькими web_search: используй один шаг deep_research.")
            appendLine()
            appendLine("Профиль локальной модели: доступна=${profile.available}, max_output_tokens=${profile.maxOutputTokens}")
            appendLine()
            appendLine("Формат ответа:")
            appendLine("""
                {"goal":"...","reasoning":"...","steps":[
                  {"id":"s1","kind":"tool","skill":"web_search","goal":"найти ...","params":{"query":"..."},"depends_on":[],"output":"text"},
                  {"id":"s2","kind":"local","goal":"извлечь тезисы из s1","depends_on":["s1"],"output":"text"},
                  {"id":"s3","kind":"cloud","goal":"сравнить тезисы","depends_on":["s2"],"output":"text"},
                  {"id":"s4","kind":"synthesis","goal":"собрать ответ","depends_on":["s1","s2","s3"],"output":"text"}
                ]}
            """.trimIndent())
            appendLine()
            appendLine("КОНТЕКСТ (может быть обрезан):")
            appendLine(request.context.take(4000))
            appendLine()
            append("ЗАДАЧА: ${request.query}")
        }

        val result = gateway.runCloud(
            prompt = prompt,
            systemPrompt = "Return only valid JSON. You are a task graph planner.",
            maxTokens = 1536
        )
        val text = result.getOrNull() ?: return null
        val parsed = HybridPlanParser.parse(
            jsonText = text,
            fallbackGoal = request.query,
            knownSkills = knownSkills(),
            localAvailable = profile.available
        ) ?: return null

        val steps = buildSteps(parsed, request, profile.available)
        val risk = steps.maxOfOrNull { it.risk } ?: RiskLevel.LOW
        return TaskPlan(
            goal = parsed.goal,
            steps = steps,
            reasoning = parsed.reasoning,
            riskLevel = risk
        )
    }

    fun knownSkills(): Set<String> = (
        skillRegistry.getAllSkills().map { it.name } +
            toolRegistry.getAllTools().map { it.name } +
            setOf("ai_chat", "project_build", "project_fix", "project_test")
        ).toSet()

    fun buildSteps(
        parsed: HybridPlanParser.Result,
        request: AgentRunRequest,
        localAvailable: Boolean
    ): List<TaskStepSpec> = parsed.steps.mapIndexed { index, draft ->
        val localInputTooLarge = draft.goal.length + request.context.length > 6_000
        val executor = when {
            draft.kind == "tool" -> StepExecutor.TOOL
            draft.kind == "synthesis" -> StepExecutor.SYNTHESIS
            draft.localOnly -> StepExecutor.LOCAL
            draft.kind == "local" && !localInputTooLarge -> StepExecutor.LOCAL
            draft.kind == "local" -> StepExecutor.CLOUD
            else -> StepExecutor.CLOUD
        }
        val params = if (executor == StepExecutor.TOOL) {
            draft.params
        } else {
            mapOf(
                "goal" to draft.goal,
                "max_tokens" to draft.maxTokens,
                "local_only" to draft.localOnly
            )
        }
        val decision = if (executor == StepExecutor.TOOL) {
            policy.classify(draft.skill.orEmpty(), params)
        } else {
            ActionDecision(StepEffect.READ, RiskLevel.LOW, false, "модельный шаг")
        }
        TaskStepSpec(
            index = index,
            title = draft.goal.take(120),
            skill = if (executor == StepExecutor.TOOL) draft.skill.orEmpty() else "ai_chat",
            params = params,
            outputVariable = draft.id,
            effect = decision.effect,
            risk = decision.risk,
            verification = verificationFor(executor, draft.skill.orEmpty(), params),
            expectation = draft.goal,
            timeoutMs = when {
                draft.skill == "deep_research" -> 2_400_000L
                draft.skill in setOf("project_build", "project_fix", "project_test") -> 600_000L
                executor == StepExecutor.LOCAL -> 90_000L
                else -> 120_000L
            },
            maxAttempts = 1,
            idempotent = executor != StepExecutor.TOOL || decision.effect == StepEffect.READ,
            executor = executor,
            dependsOn = draft.dependsOn,
            localOnly = draft.localOnly && localAvailable,
            expectedOutput = expectedOutputFor(draft, executor)
        )
    }

    private fun verificationFor(
        executor: StepExecutor,
        skillName: String,
        params: Map<String, Any>
    ): VerificationSpec {
        if (executor != StepExecutor.TOOL) return VerificationSpec.nonEmpty()
        val skill = skillName.trim().lowercase().removePrefix("tool_")
        val normalized = ToolCommandAliases.normalize(skill, params)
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
            skill == "email" && command in setOf(
                "email_send", "send", "email_forward", "forward"
            ) -> VerificationSpec.dataKey("sent")
            skill == "office" && !officeRead -> VerificationSpec.document()
            skill == "deep_research" && command in setOf("start", "research", "run", "export", "", "deep_research") ->
                VerificationSpec.document()
            skill == "file_system" && command in setOf("write_file", "append_file") ->
                VerificationSpec.fileCreated()
            else -> VerificationSpec.nonEmpty()
        }
    }

    private fun expectedOutputFor(
        draft: HybridPlanParser.StepDraft,
        executor: StepExecutor
    ): OutputKind {
        if (!draft.output.isNullOrBlank()) return OutputKind.from(draft.output)
        return when {
            draft.kind == "synthesis" -> OutputKind.TEXT
            executor == StepExecutor.TOOL -> {
                val skill = draft.skill.orEmpty().trim().lowercase().removePrefix("tool_")
                when (skill) {
                    "python" -> OutputKind.CODE
                    "project_build", "project_test" -> OutputKind.TEXT
                    "file_system" -> {
                        val command = ToolCommandAliases.normalize(
                            skill,
                            draft.params
                        )["command"]?.toString()?.lowercase()
                        if (command in setOf("write_file", "append_file")) {
                            OutputKind.FILE
                        } else {
                            OutputKind.TEXT
                        }
                    }
                    else -> OutputKind.ANY
                }
            }
            else -> OutputKind.TEXT
        }
    }
}
