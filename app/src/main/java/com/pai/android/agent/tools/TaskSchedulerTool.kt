package com.pai.android.agent.tools

import com.pai.android.agent.BaseAgentTool
import com.pai.android.agent.ScheduledTask
import com.pai.android.agent.TaskScheduler
import com.pai.android.agent.ToolResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TaskSchedulerTool - управление запланированными задачами через диалог.
 *
 * LLM вызывает этот инструмент, когда пользователь просит:
 * - "напомни в 15:00 проверить почту"
 * - "добавь ежедневный мониторинг в 9 утра"
 * - "удали задачу"
 * - "покажи список задач"
 */
@Singleton
class TaskSchedulerTool @Inject constructor(
    private val taskScheduler: TaskScheduler
) : BaseAgentTool() {

    override val name: String = "task_scheduler"

    override val description: String = """
        Manage scheduled tasks: create, delete, list.
        Parameters:
        - command (required): "list", "add", "remove", "run_now"
        - task_id: task ID (for remove, run_now)
        - task_name: task name (for add)
        - task_prompt: what the task does (for add). For email monitoring use 'watch:from=EMAIL' 
        - task_time: time in HH:MM format (for add). Optional if interval/delay is set.
        - delay_minutes: run once after N minutes (for add). Use for "через 3 минуты", "in 10 minutes".
        - interval: repeat every N minutes (for add). Use only for recurring "каждые N минут"/"every N minutes".
        - approval_mode: ASK_EVERY | BALANCED | FULL_AUTO (for add). FULL_AUTO is explicit autonomy for this task.
          Example: interval=5, task_prompt="watch:from=user@mail.com" checks email every 5 min.
    """.trimIndent()

    override val parametersSchema: String = """
        {
            "type": "object",
            "properties": {
                "command": {
                    "type": "string",
                    "enum": ["list", "add", "remove", "run_now"],
                    "description": "Команда: list - список задач, add - добавить, remove - удалить, run_now - запустить сейчас"
                },
                "task_id": {
                    "type": "string",
                    "description": "ID задачи (для remove, run_now)"
                },
                "task_name": {
                    "type": "string",
                    "description": "Название задачи (для add)"
                },
                "task_prompt": {
                    "type": "string",
                    "description": "Что должна делать задача (для add). Для мониторинга почты используй: watch:from=email@domain.com"
                },
                "task_time": {
                    "type": "string",
                    "description": "Время запуска в формате HH:MM, например 09:00 (для add). Если указан interval/delay — необязательно"
                },
                "delay_minutes": {
                    "type": "integer",
                    "description": "Выполнить ОДИН раз через N минут (для add). Используй для «через 3 минуты», «in 10 minutes». Не путай с interval (повтор)."
                },
                "approval_mode": {
                    "type": "string",
                    "enum": ["ASK_EVERY", "BALANCED", "FULL_AUTO"],
                    "description": "Политика подтверждений для задачи: ASK_EVERY — спрашивать перед изменениями, BALANCED — чтение/локальная запись авто, FULL_AUTO — полная автономность."
                },
                "task_cron": {
                    "type": "string",
                    "description": "Cron-выражение (если нужно сложное расписание)"
                },
                "interval": {
                    "type": "integer",
                    "description": "Повторять каждые N минут (для add). Укажи 5 для проверки каждые 5 мин. Вместе с task_prompt=\"watch:from=...\""
                }
            },
            "required": ["command"]
        }
    """.trimIndent()

    override val requiresConfirmation: Boolean = false

    override fun requiresConfirmationFor(params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"] ?: params["task_action"])
            .toString().trim().lowercase()
        return command !in setOf("", "list", "status", "task_scheduler_status")
    }

    override suspend fun execute(params: Map<String, Any>): ToolResult {
        return try {
            val rawCommand = params["command"] as? String
            // Если command == имени инструмента - LLM передала tool name, определяем action по params
            // Определяем, есть ли task-параметры (add/remove/list)
            val hasTaskParams = params.any { (k, _) -> k.startsWith("task_") }
            val hasAddParams = params.containsKey("task_time") ||
                params.containsKey("task_cron") ||
                params.containsKey("delay_minutes") ||
                params.containsKey("task_delay_minutes") ||
                params.containsKey("after_minutes") ||
                (params.containsKey("task_prompt") && params.containsKey("task_name"))
            val hasRemoveParams = params.containsKey("task_id") || params.containsKey("task_name")

            val explicitAction = params["action"] as? String ?: params["task_action"] as? String
            val command = if (rawCommand == name || rawCommand == "tool_$name") {
                explicitAction ?: when {
                    hasAddParams -> "add"
                    hasRemoveParams -> "remove"
                    else -> "list"
                }
            } else {
                rawCommand ?: explicitAction ?: when {
                    hasAddParams -> "add"
                    hasRemoveParams -> "remove"
                    else -> "list"
                }
            }

            when (command.lowercase().trim()) {
                "list", "status", "task_scheduler_status" -> executeList()
                "add", "create", "schedule" -> executeAdd(params)
                "remove", "delete" -> executeRemove(params)
                "run_now", "run" -> executeRunNow(params)
                else -> ToolResult.Error("Неизвестная команда: $command")
            }
        } catch (e: Exception) {
            ToolResult.Error("Ошибка: ${e.message}")
        }
    }

    private fun executeList(): ToolResult {
        val tasks = taskScheduler.tasks.value
        if (tasks.isEmpty()) {
            return ToolResult.Success(output = "Нет запланированных задач.")
        }
        val output = buildString {
            appendLine("📋 Запланированные задачи:")
            for (task in tasks) {
                val status = if (task.enabled) "✅" else "⏸️"
                val schedule = if (task.isInterval) {
                    "каждые ${task.intervalMinutes} мин"
                } else {
                    task.cronExpression
                }
                val lastRunStr = if (task.lastRunAt > 0) {
                    val fmt = java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault())
                    " | последний запуск: ${fmt.format(java.util.Date(task.lastRunAt))} (${task.lastStatus})"
                } else {
                    " | ещё не запускалась"
                }
                appendLine("$status ${task.name} [${task.id}]")
                appendLine("   ⏰ $schedule | ${task.prompt.take(80)}...$lastRunStr")
            }
        }
        return ToolResult.Success(output = output.toString(), data = mapOf("tasks" to tasks.size, "goal_achieved" to true))
    }

    private fun executeAdd(params: Map<String, Any>): ToolResult {
        val name = params["task_name"] as? String ?: return ToolResult.Error("Укажите название задачи (task_name)")
        val prompt = params["task_prompt"] as? String ?: name  // если нет промпта, используем название
        val approvalMode = (params["approval_mode"] as? String)
            ?.trim()
            ?.uppercase()
            ?.takeIf { it in setOf("ASK_EVERY", "BALANCED", "FULL_AUTO") }
            ?: "BALANCED"
        
        // Интервальная задача (email watch) — каждые N минут
        fun intParam(vararg keys: String): Int? {
            for (key in keys) {
                when (val value = params[key]) {
                    is Number -> return value.toInt()
                    is String -> value.toIntOrNull()?.let { return it }
                }
            }
            return null
        }
        val interval = intParam("interval", "task_interval", "interval_minutes") ?: 0
        if (interval < 0 || interval > 10_080) {
            return ToolResult.Error("Интервал должен быть от 0 до 10080 минут")
        }

        // Одноразовый запуск через N минут. Это НЕ interval: задача
        // выполняется один раз и удаляется после успеха.
        val delayMinutes = intParam("delay_minutes", "task_delay_minutes", "after_minutes") ?: 0
        if (delayMinutes > 0) {
            val runAt = System.currentTimeMillis() + delayMinutes.coerceAtLeast(1) * 60_000L
            val cron = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(runAt))
            val task = ScheduledTask(
                id = "once_${System.currentTimeMillis()}",
                name = name,
                prompt = prompt,
                cronExpression = cron,
                intervalMinutes = 0,
                approvalMode = approvalMode
            )
            taskScheduler.addTask(task)
            val whenLabel = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(runAt))
            return ToolResult.Success(
                output = "✅ Задача '${task.name}' создана на $whenLabel (через $delayMinutes мин). " +
                    "После выполнения она удалится.",
                data = mapOf("task_id" to task.id, "delay_minutes" to delayMinutes, "goal_achieved" to true)
            )
        }

        if (interval > 0) {
            val id = "watch_${System.currentTimeMillis()}"
            // prompt может быть email'ом от AI или уже содержать watch:from=
            val watchPrompt = when {
                prompt.startsWith("watch:") || prompt.startsWith("email_watch:") -> prompt
                // Старый convenience-формат оставляем только для e-mail.
                prompt.contains("@") && !prompt.contains(" ") -> "watch:from=$prompt"
                else -> prompt
            }
            val task = ScheduledTask(
                id = id,
                name = name,
                prompt = watchPrompt,
                cronExpression = "",
                intervalMinutes = interval,
                approvalMode = approvalMode
            )
            taskScheduler.addTask(task)
            return ToolResult.Success(
                output = "✅ Задача '${task.name}' — проверка каждые ${interval} мин. ID: ${task.id}",
                data = mapOf("task_id" to task.id, "interval" to interval, "goal_achieved" to true)
            )
        }

        var time = params["task_time"] as? String ?: params["time"] as? String
        if (time != null) {
            time = time.trim().replace('.', ':')
            if (time.matches(Regex("\\d{1,2}"))) {
                time = time.padStart(2, '0') + ":00"
            } else if (!time.contains(":")) {
                time = time.take(2) + ":" + time.drop(2)
            }
        }
        val explicitCron = (params["task_cron"] as? String)?.trim()?.takeIf { it.isNotBlank() }
        if (time == null && explicitCron == null) {
            return ToolResult.Error("Укажите время HH:MM (task_time), task_cron или interval (в минутах)")
        }
        val cron = explicitCron ?: time!!
        if (com.pai.android.agent.ScheduleCalculator.parse(cron).isEmpty()) {
            return ToolResult.Error(
                "Неверное расписание '$cron'. Используйте HH:MM, Mon HH:MM, DD HH:MM или YYYY-MM-DD HH:MM"
            )
        }

        val id = "task_${System.currentTimeMillis()}_${name.filter { it.isLetterOrDigit() }.take(20)}"
        val task = ScheduledTask(
            id = id,
            name = name,
            prompt = prompt,
            cronExpression = cron,
            approvalMode = approvalMode
        )
        taskScheduler.addTask(task)

        return ToolResult.Success(
            output = "✅ Задача '${task.name}' добавлена на ${task.cronExpression}. ID: ${task.id}",
            data = mapOf("task_id" to task.id, "goal_achieved" to true)
        )
    }

    private fun findTask(query: String): ScheduledTask? {
        val tasks = taskScheduler.tasks.value
        val lowerQuery = query.lowercase()
        // По ID
        tasks.firstOrNull { it.id == query }?.let { return it }
        // По точному имени
        tasks.firstOrNull { it.name.equals(query, ignoreCase = true) }?.let { return it }
        // По части имени (в обе стороны: имя содержит запрос ИЛИ запрос содержит имя)
        tasks.firstOrNull { task ->
            val lowerName = task.name.lowercase()
            lowerName.contains(lowerQuery) || lowerQuery.contains(lowerName)
        }?.let { return it }
        // По части промпта
        tasks.firstOrNull { it.prompt.contains(query, ignoreCase = true) }?.let { return it }
        return null
    }
    
    private fun executeRemove(params: Map<String, Any>): ToolResult {
        val taskId = params["task_id"] as? String
            ?: params["task_name"] as? String
            ?: return ToolResult.Error("Укажите название или ID задачи. Например: удали задачу уборка")
        val task = findTask(taskId)
            ?: return ToolResult.Error("Задача '$taskId' не найдена. Активные задачи:\n${taskScheduler.tasks.value.joinToString("\n") { "  - ${it.name} (ID: ${it.id.take(20)}...)" }}")
        
        taskScheduler.removeTask(task.id)
        return ToolResult.Success(
            output = "✅ Задача '${task.name}' удалена",
            data = mapOf("task_id" to task.id, "goal_achieved" to true)
        )
    }
    
    private suspend fun executeRunNow(params: Map<String, Any>): ToolResult {
        val taskId = params["task_id"] as? String
            ?: params["task_name"] as? String
            ?: return ToolResult.Error("Укажите название или ID задачи")
        val task = findTask(taskId)
            ?: return ToolResult.Error("Задача '$taskId' не найдена")

        val result = taskScheduler.runNow(task.id)
        return if (result != null) {
            ToolResult.Success(
                output = "✅ Задача '${task.name}' выполнена.\n\n$result",
                data = mapOf("task_id" to task.id, "result" to result, "goal_achieved" to true)
            )
        } else {
            ToolResult.Error("Не удалось выполнить задачу '${task.name}'")
        }
    }
}
