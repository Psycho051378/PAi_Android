package com.pai.android.agent.runtime

import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.runtime.HybridPlanParser.StepDraft
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Перепланирование оставшейся части задачи после неустранимого сбоя шага.
 *
 * Получает исходную цель, уже выполненные результаты, упавший шаг и остаток
 * старого плана. Manager возвращает новый план только для оставшейся работы;
 * завершённые результаты сохраняются и доступны новым шагам.
 */
@Singleton
class ReplanPlanner @Inject constructor(
    private val gateway: HybridModelGateway,
    private val hybridPlanFactory: HybridPlanFactory,
    private val skillRegistry: SkillRegistry
) {

    suspend fun replan(
        request: AgentRunRequest,
        failedSpec: TaskStepSpec,
        execution: StepExecution,
        completed: List<Pair<TaskStepSpec, String>>,
        remaining: List<TaskStepSpec>,
        results: Map<String, String>,
        replanNumber: Int
    ): TaskPlan? {
        val localAvailable = runCatching { gateway.localProfile().available }.getOrDefault(false)
        val completedBlock = buildString {
            var used = 0
            for ((spec, output) in completed) {
                if (used >= 5000) break
                val part = output.take(900)
                appendLine("- ${spec.title} [${spec.outputVariable ?: "step${spec.index}"}]: $part")
                used += part.length
            }
        }.ifBlank { "(пока ничего не выполнено)" }
        val remainingBlock = remaining.joinToString("\n") { "- ${it.title} (${it.skill})" }
            .ifBlank { "(остальных шагов не было)" }
        val resultKeys = results.keys.take(30).joinToString(", ").ifBlank { "(нет)" }
        val mcpSearchTools = skillRegistry.getAllSkills()
            .filter { skill ->
                skill.name.startsWith("mcp_") && (
                    skill.description.contains("search", ignoreCase = true) ||
                        skill.description.contains("web", ignoreCase = true) ||
                        skill.name.contains("search", ignoreCase = true)
                    )
            }
            .take(8)
            .joinToString("\n") { "- ${it.name}: ${it.description.take(180)}" }

        val prompt = buildString {
            appendLine("Ты перепланируешь проваленную задачу мобильного агента.")
            appendLine("Исходная задача: ${request.query.take(2000)}")
            appendLine()
            appendLine("Уже выполнено (не повторяй эти действия):")
            appendLine(completedBlock)
            appendLine()
            appendLine("Провалившийся шаг:")
            appendLine("- ${failedSpec.title}; skill=${failedSpec.skill}")
            appendLine("- params=${failedSpec.params}")
            appendLine("- error=${execution.error.orEmpty().take(1200)}")
            if (execution.output.isNotBlank()) {
                appendLine("- observation=${execution.output.take(1200)}")
            }
            appendLine()
            appendLine("Оставшиеся шаги старого плана (можно заменить):")
            appendLine(remainingBlock)
            appendLine()
            appendLine("Доступные результаты previous steps: $resultKeys")
            if (mcpSearchTools.isNotBlank()) {
                appendLine()
                appendLine("Доступные MCP-инструменты поиска:")
                appendLine(mcpSearchTools)
            }
            appendLine("Контекст: ${request.context.take(2500)}")
            appendLine()
            appendLine("Правила:")
            appendLine("- не повторяй уже успешные действия и тот же упавший шаг с теми же params;")
            if (failedSpec.skill == "web_search" && mcpSearchTools.isNotBlank()) {
                appendLine("- если web_search упал из-за лимита/квоты/ошибки провайдера, замени его на один из MCP-инструментов поиска выше с тем же query; MCP-вызов требует подтверждения;")
            }
            appendLine("- верни 1–6 новых шагов только для оставшейся работы;")
            appendLine("- id шагов начинай с r${replanNumber}_;")
            appendLine("- file_system: только list_files, read_file, write_file, append_file, create_folder,")
            appendLine("  delete, move, rename, copy, get_file_info, edit_file;")
            appendLine("- memory: только save_fact, search_facts, get_fact, update_fact, delete_fact;")
            appendLine("- office: document={operation:create|read|append|edit, format:xlsx|docx|pptx, path, content};")
            appendLine("  для Excel — content.sheets с columns/row_count/rows, для Word — content.sections, для PPTX — content.slides;")
            appendLine("  если содержимое должно быть сгенерировано, передай content.generate.instructions и точный row_count/slide_count;")
            appendLine("- deep_research: action=start, question, depth=quick|standard|deep, formats=[md,html,docx];")
            appendLine("- device_ui: не повторяй упавший target; сделай snapshot и используй editable-поле, role=text_input/role=send_button или элементы из «Похожие элементы»; если чат уже открыт (видно поле ввода), не нажимай имя/заголовок контакта; если открыт профиль, нажми «Чат»/«Назад» и снова сделай snapshot;")
            appendLine("- для ответа в мессенджере type.value — только короткий текст сообщения контакту, без истории переписки, отчётов и фраз «не могу подтвердить»/«отправить?»;")
            appendLine("- email: command=email_send, to, subject, body, file_path=<вложение>; не используй action;")
            appendLine("  для действий с письмами возьми uid из email_list: email_mark_read/email_mark_unread (uid или uids), email_archive (folder_to необязателен), email_move (folder_to обязателен), email_delete (force=true только для окончательного удаления); неизвестную папку ищи через email_folders;")
            appendLine("  сводка за сегодня — email_digest; поиск по всем аккаунтам — email_list all_accounts=true; только кэш — offline=true;")
            appendLine("  Вложение созданного файла — ровно {r${replanNumber}_N.path} из office-шага, не выдумывай имя;")
            appendLine("- для путей используй точные значения из результатов или {имя.path};")
            appendLine("- заверши план шагом synthesis, который собирает ответ пользователю;")
            appendLine("- если не хватает данных/подтверждения, synthesis должен прямо спросить пользователя;")
            appendLine("- не выдумывай факты, пути и результаты.")
            appendLine()
            appendLine("Формат JSON:")
            appendLine("""
                {"goal":"...","reasoning":"...","steps":[
                  {"id":"r${replanNumber}_1","kind":"tool","skill":"file_system","goal":"...","params":{"command":"read_file","path":"..."},"depends_on":[]},
                  {"id":"r${replanNumber}_2","kind":"synthesis","goal":"собрать ответ","depends_on":["r${replanNumber}_1"]}
                ]}
            """.trimIndent())
        }

        val result = gateway.runCloud(
            prompt = prompt,
            systemPrompt = "Return only valid JSON for a replanned task graph.",
            maxTokens = 2048
        )
        val text = result.getOrNull() ?: return null
        val parsed = HybridPlanParser.parse(
            jsonText = text,
            fallbackGoal = request.query,
            knownSkills = hybridPlanFactory.knownSkills(),
            localAvailable = localAvailable
        ) ?: return null

        val idMap = parsed.steps.associate { draft ->
            draft.id to ReplanIds.ensurePrefixed(draft.id, replanNumber)
        }
        val prefixed = parsed.copy(
            steps = parsed.steps.map { draft ->
                draft.copy(
                    id = idMap.getValue(draft.id),
                    dependsOn = draft.dependsOn.mapNotNull { idMap[it] }
                )
            }
        )
        val steps = hybridPlanFactory.buildSteps(prefixed, request, localAvailable)
        if (steps.isEmpty()) return null
        // Не разрешаем бесконечно повторять тот же упавший шаг.
        if (steps.any {
                it.executor == StepExecutor.TOOL &&
                    it.skill == failedSpec.skill &&
                    it.params == failedSpec.params
            }
        ) {
            return null
        }
        return TaskPlan(
            goal = prefixed.goal,
            steps = steps,
            reasoning = prefixed.reasoning,
            riskLevel = steps.maxOfOrNull { it.risk } ?: RiskLevel.LOW
        )
    }
}
