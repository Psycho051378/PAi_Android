package com.pai.android.agent.runtime

import com.pai.android.agent.skills.EmailCommands
import com.pai.android.agent.skills.home.HomeApprovalSettings
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Политика допустимых действий: какие навыки читают, какие пишут, какие
 * отправляют данные наружу и требуют подтверждения пользователя.
 *
 * Предохранитель живёт здесь, а не в системном промпте.
 */
@Singleton
class AgentActionPolicy @Inject constructor() {

    fun classify(skill: String, params: Map<String, Any>): ActionDecision {
        // Адаптеры инструментов называются tool_<name>: политика та же, что у
        // одноимённого навыка.
        val name = skill.trim().lowercase().removePrefix("tool_")
        val command = (params["command"] ?: params["action"] ?: params["operation"] ?: "")
            .toString().trim().lowercase()

        fun decision(
            effect: StepEffect,
            risk: RiskLevel,
            requiresApproval: Boolean,
            reason: String
        ) = ActionDecision(effect, risk, requiresApproval, reason)

        return when (name) {
            "ai_chat", "weather", "web_search", "web_fetch", "location",
            "get_context", "device_sensors", "notif_listener", "open_file", "maps",
            "document_analysis", "project_analyzer", "notification" ->
                decision(StepEffect.READ, RiskLevel.LOW, false, "чтение/ответ")

            // Поиск и чтение источников + локальные файлы отчёта. Без внешних изменений.
            "deep_research" ->
                decision(StepEffect.READ, RiskLevel.MEDIUM, false, "веб-исследование")

            // Зрение: камера/файл/скриншот, без изменения внешнего мира.
            "vision" -> decision(StepEffect.READ, RiskLevel.MEDIUM, false, "анализ изображения")

            // Суб-агенты безопасны, пока их allowlist состоит из чтения.
            "delegate" -> {
                val rawTools = params["allowed_tools"]
                val tools = when (rawTools) {
                    is List<*> -> rawTools.mapNotNull { it?.toString()?.trim()?.lowercase() }
                    null -> emptyList()
                    else -> rawTools.toString()
                        .removeSurrounding("[", "]")
                        .replace("\"", "")
                        .replace("'", "")
                        .split(',', ';', ' ')
                        .map { it.trim().lowercase() }
                        .filter { it.isNotBlank() }
                }
                val readOnly = setOf(
                    "web_search", "web_fetch", "weather", "location", "get_context",
                    "notif_listener", "clipboard", "maps", "device_sensors",
                    "document_analysis", "project_analyzer"
                )
                val rawSkills = params["allowed_skills"]
                val skills = when (rawSkills) {
                    is List<*> -> rawSkills.mapNotNull { it?.toString()?.trim()?.lowercase() }
                    null -> emptyList()
                    else -> rawSkills.toString()
                        .removeSurrounding("[", "]")
                        .replace("\"", "")
                        .replace("'", "")
                        .split(',', ';', ' ')
                        .map { it.trim().lowercase() }
                        .filter { it.isNotBlank() }
                }
                val readOnlySkills = setOf(
                    "web_search", "web_fetch", "weather", "location", "app_help"
                )
                if ((tools.isEmpty() || tools.all { it in readOnly }) &&
                    (skills.isEmpty() || skills.all { it in readOnlySkills })
                ) {
                    decision(StepEffect.READ, RiskLevel.MEDIUM, false, "параллельное чтение/исследование")
                } else {
                    decision(
                        StepEffect.EXTERNAL,
                        RiskLevel.HIGH,
                        true,
                        "суб-агент с пишущими/внешними инструментами"
                    )
                }
            }

            // Событийные правила: правка локальна, запуск может дёрнуть агента.
            "automation" -> when (command) {
                "list", "status", "check_geofence", "geofence" ->
                    decision(StepEffect.READ, RiskLevel.LOW, false, "список автоматизаций")
                "add", "remove", "delete", "enable", "disable" ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "правило автоматизации")
                "run", "test" ->
                    decision(StepEffect.EXTERNAL, RiskLevel.HIGH, true, "запуск автоматизации")
                else -> decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "правило автоматизации")
            }

            // MCP-узел: loopback безопасен, LAN открывает доступ к телефону.
            "mcp_server" -> when (command) {
                "status", "tools", "token" ->
                    decision(StepEffect.READ, RiskLevel.MEDIUM, false, "MCP-сервер")
                "start" -> {
                    val lan = when (val value = params["bind_lan"]) {
                        is Boolean -> value
                        is Number -> value.toInt() != 0
                        else -> value?.toString()?.trim()?.lowercase() in
                            setOf("true", "1", "yes", "on", "lan")
                    }
                    if (lan) {
                        decision(
                            StepEffect.EXTERNAL,
                            RiskLevel.HIGH,
                            true,
                            "MCP-сервер в локальной сети"
                        )
                    } else {
                        decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "MCP-сервер")
                    }
                }
                else -> decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "MCP-сервер")
            }

            // Локальные данные: чтение безопасно, запись — только в workspace.
            "data" -> when (command) {
                "csv_info", "csv_read", "csv_query", "csv_profile", "csv_anomalies",
                "json_read", "sqlite_schema", "sqlite_query", "pdf_read", "pdf_info",
                "xlsx_read" ->
                    decision(StepEffect.READ, RiskLevel.LOW, false, "чтение данных")
                "csv_write", "csv_chart", "json_write", "pdf_merge",
                "pdf_extract_pages", "pdf_split", "pdf_rotate" ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "запись данных")
                else ->
                    decision(StepEffect.READ, RiskLevel.LOW, false, "локальные данные")
            }

            // Микрофон — чувствительный доступ; остановка и сохранение заметок локальны.
            "audio" -> when (command) {
                "status", "list" ->
                    decision(StepEffect.READ, RiskLevel.LOW, false, "состояние аудио")
                "record_stop" ->
                    decision(StepEffect.EXTERNAL, RiskLevel.MEDIUM, false, "остановка записи")
                "record_cancel" ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "аудиофайл")
                "meeting_stop" ->
                    decision(
                        StepEffect.EXTERNAL,
                        RiskLevel.MEDIUM,
                        false,
                        "протокол встречи отправляется AI-провайдеру"
                    )
                "meeting_process" -> {
                    val creates = boolParam(params["apply"]) ||
                        boolParam(params["create_calendar"])
                    decision(
                        StepEffect.EXTERNAL,
                        if (creates) RiskLevel.HIGH else RiskLevel.MEDIUM,
                        creates,
                        if (creates) {
                            "создание задач/событий из протокола встречи"
                        } else {
                            "протокол встречи"
                        }
                    )
                }
                "record_start", "transcribe", "meeting_start" ->
                    decision(StepEffect.EXTERNAL, RiskLevel.HIGH, true, "доступ к микрофону")
                "transcribe_file" ->
                    decision(
                        StepEffect.EXTERNAL,
                        RiskLevel.HIGH,
                        true,
                        "распознавание сохранённого аудио; если системный сервис не примет файл, скачается офлайн-модель Vosk (~40 МБ)"
                    )
                else ->
                    decision(StepEffect.EXTERNAL, RiskLevel.MEDIUM, false, "аудио")
            }

            // Управление экраном: чтение безопасно, действия могут менять внешний мир.
            "device_ui" -> when (command) {
                "status", "snapshot", "wait", "screenshot", "open_settings", "scroll" ->
                    decision(StepEffect.READ, RiskLevel.MEDIUM, false, "чтение экрана")
                "click", "type", "tap", "swipe" ->
                    decision(
                        StepEffect.EXTERNAL,
                        RiskLevel.HIGH,
                        true,
                        "действие на экране телефона"
                    )
                else -> decision(
                    StepEffect.EXTERNAL,
                    RiskLevel.HIGH,
                    true,
                    "управление экраном телефона"
                )
            }

            // Интерактивный браузер: открытие/чтение безопасно, ввод и клики — внешние.
            "browser" -> when (command) {
                "status", "read", "snapshot", "wait", "screenshot", "scroll", "back", "open",
                "dom_open", "dom_snapshot", "dom_read", "dom_extract", "dom_back",
                "dom_forward", "dom_reload", "dom_wait", "dom_close",
                "dom_tabs", "dom_tab_new", "dom_tab_switch", "dom_tab_close",
                "history", "bookmarks", "bookmark_open", "downloads" ->
                    decision(StepEffect.READ, RiskLevel.MEDIUM, false, "чтение страницы")
                "bookmark_add", "bookmark_remove" ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "закладка браузера")
                "download" ->
                    decision(StepEffect.EXTERNAL, RiskLevel.MEDIUM, false, "загрузка файла")
                "click", "type", "dom_click", "dom_type" ->
                    decision(
                        StepEffect.EXTERNAL,
                        RiskLevel.HIGH,
                        true,
                        "действие на веб-странице"
                    )
                else -> decision(
                    StepEffect.EXTERNAL,
                    RiskLevel.HIGH,
                    true,
                    "интерактивный браузер"
                )
            }

            "app_launch", "launch_app" -> when {
                command in setOf("uninstall", "delete") ->
                    decision(
                        StepEffect.IRREVERSIBLE,
                        RiskLevel.HIGH,
                        true,
                        "удаление приложения"
                    )
                else -> decision(StepEffect.READ, RiskLevel.LOW, false, "поиск/запуск приложения")
            }

            // Проект пишет только внутри workspace; внешних действий нет.
            "project_build" ->
                decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "создание файлов проекта")
            "project_fix" ->
                decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "исправление файлов проекта")
            // Тест запускает сгенерированный Python-код в процессе приложения.
            "project_test" ->
                decision(
                    StepEffect.IRREVERSIBLE,
                    RiskLevel.CRITICAL,
                    true,
                    "запуск сгенерированного кода проекта"
                ).copy(group = ActionGroup.CODE)

            // Legacy-движок непрозрачен: внутри он может вызвать навык,
            // который делает внешнее действие. Поэтому не считаем его READ.
            "agent_query" ->
                decision(
                    StepEffect.EXTERNAL,
                    RiskLevel.MEDIUM,
                    true,
                    "legacy-движок: возможны внешние действия"
                )

            "memory" -> when {
                command in setOf("delete_fact", "delete", "forget", "remove") ->
                    decision(
                        StepEffect.IRREVERSIBLE,
                        RiskLevel.HIGH,
                        true,
                        "удаление факта из памяти"
                    )
                command in setOf(
                    "save_fact", "save", "update_fact", "update", "edit",
                    "restore_fact", "restore", "memory"
                ) ||
                    command.isBlank() ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "локальная память")
                else -> decision(StepEffect.READ, RiskLevel.LOW, false, "поиск в памяти")
            }

            "rag" -> when {
                command in setOf(
                    "rag_search", "search", "find",
                    "rag_list", "list", "rag_status", "status"
                ) ->
                    decision(StepEffect.READ, RiskLevel.LOW, false, "поиск по локальным документам")
                command in setOf("rag_remove", "remove", "delete", "rag_clear", "clear") ->
                    decision(
                        StepEffect.IRREVERSIBLE,
                        RiskLevel.MEDIUM,
                        true,
                        "удаление из локального индекса"
                    )
                else ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "индексация документов")
            }

            "file_system" -> {
                val dryRun = when (val value = params["dry_run"]) {
                    is Boolean -> value
                    is Number -> value.toInt() != 0
                    else -> value?.toString()?.trim()?.lowercase() in
                        setOf("true", "1", "yes", "on")
                }
                if (dryRun) {
                    decision(StepEffect.READ, RiskLevel.LOW, false, "предпросмотр файловой операции")
                } else when {
                    command in setOf("list_files", "read_file", "get_file_info", "trash_list") ->
                        decision(StepEffect.READ, RiskLevel.LOW, false, "чтение файлов")
                    command == "delete" ->
                        decision(StepEffect.IRREVERSIBLE, RiskLevel.HIGH, true, "удаление файла")
                    command == "trash_empty" ->
                        decision(
                            StepEffect.IRREVERSIBLE,
                            RiskLevel.HIGH,
                            true,
                            "безвозвратная очистка корзины"
                        )
                    command == "trash_restore" ->
                        decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "восстановление файла")
                    command in setOf("write_file", "append_file", "create_folder", "move", "edit_file", "format_file") ->
                        decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "запись файла")
                    else -> decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "файловая операция")
                }
            }

            "office" -> {
                val operation = com.pai.android.agent.skills.office.DocumentSpecCodec
                    .parse(params["document"])?.operation ?: command
                if (operation.startsWith("read") || operation.contains("get")) {
                    decision(StepEffect.READ, RiskLevel.LOW, false, "чтение документа")
                } else {
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "создание документа")
                }
            }

            "diagram" -> when (command) {
                "list", "validate", "check" ->
                    decision(StepEffect.READ, RiskLevel.LOW, false, "просмотр диаграмм")
                else ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "создание диаграммы в workspace")
            }

            "calendar" -> when {
                command in setOf("delete", "delete_event", "remove") ->
                    decision(StepEffect.IRREVERSIBLE, RiskLevel.HIGH, true, "удаление события")
                command in setOf("create", "create_event", "update", "update_event", "add") ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "изменение календаря")
                else -> decision(StepEffect.READ, RiskLevel.LOW, false, "чтение календаря")
            }

            "contacts" -> when {
                command.contains("delete") || command.contains("remove") ->
                    decision(
                        StepEffect.IRREVERSIBLE,
                        RiskLevel.HIGH,
                        true,
                        "удаление контакта"
                    )
                command.contains("add") || command.contains("create") ||
                    command.contains("update") || command.contains("edit") ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "изменение контакта")
                else -> decision(StepEffect.READ, RiskLevel.LOW, false, "поиск контактов")
            }

            "clipboard" -> if (command.startsWith("write") || command == "copy" || command == "set") {
                decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "буфер обмена")
            } else {
                decision(StepEffect.READ, RiskLevel.LOW, false, "чтение буфера")
            }

            "geo" -> decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "гео-задача")

            "email" -> when (EmailCommands.from(params)) {
                // Учитываем action=send и случай, когда есть только to:
                // EmailSkill в обоих случаях отправит письмо.
                EmailCommands.SEND ->
                    decision(StepEffect.EXTERNAL, RiskLevel.HIGH, true, "отправка письма")
                EmailCommands.ARCHIVE, EmailCommands.MOVE, EmailCommands.DELETE ->
                    decision(
                        StepEffect.EXTERNAL,
                        RiskLevel.HIGH,
                        true,
                        "перемещение или удаление письма"
                    )
                EmailCommands.MARK_READ, EmailCommands.MARK_UNREAD ->
                    decision(StepEffect.EXTERNAL, RiskLevel.MEDIUM, false, "отметка письма")
                EmailCommands.ATTACHMENT ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "сохранение вложения")
                else -> decision(StepEffect.READ, RiskLevel.LOW, false, "чтение почты")
            }

            "sms" -> decision(StepEffect.EXTERNAL, RiskLevel.HIGH, true, "отправка SMS")
            "call" -> if (command == "call_dial") {
                decision(StepEffect.READ, RiskLevel.LOW, false, "открытие набора номера")
            } else {
                decision(StepEffect.EXTERNAL, RiskLevel.HIGH, true, "телефонный звонок")
            }
            "home" -> when {
                command in setOf("home_scan", "home_status", "home_ha_status", "home_ha_test") ->
                    decision(StepEffect.READ, RiskLevel.LOW, false, "обнаружение/список устройств")
                command in setOf("home_forget_device", "home_forget_network", "delete_device", "forget") ->
                    decision(
                        StepEffect.IRREVERSIBLE,
                        RiskLevel.HIGH,
                        true,
                        "удаление устройства из памяти"
                    )
                command in setOf("home_rename_device", "home_set_group", "home_clear_group") ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.LOW, false, "имя/группа устройства")
                HomeApprovalSettings.requireConfirmation ->
                    decision(StepEffect.EXTERNAL, RiskLevel.HIGH, true, "управление устройством")
                else ->
                    decision(
                        StepEffect.EXTERNAL,
                        RiskLevel.MEDIUM,
                        false,
                        "управление домом без подтверждения (настройка)"
                    )
            }

            "task_scheduler" -> when {
                command in setOf("list", "status", "task_scheduler_status") ->
                    decision(StepEffect.READ, RiskLevel.LOW, false, "список задач")
                else -> decision(StepEffect.EXTERNAL, RiskLevel.HIGH, true, "изменение расписания")
            }

            "python", "skill_forge" ->
                decision(
                    StepEffect.IRREVERSIBLE,
                    RiskLevel.CRITICAL,
                    true,
                    "исполнение сгенерированного кода"
                ).copy(group = ActionGroup.CODE)

            "python_scratch" -> when (command) {
                "list", "inspect", "output" ->
                    decision(StepEffect.READ, RiskLevel.LOW, false, "просмотр scratch-скриптов")
                "write", "fix", "discard", "delete" ->
                    decision(StepEffect.LOCAL_WRITE, RiskLevel.MEDIUM, false, "черновик скрипта")
                "promote", "save_skill" ->
                    decision(
                        StepEffect.IRREVERSIBLE,
                        RiskLevel.CRITICAL,
                        true,
                        "закрепление scratch-скрипта как навыка"
                    ).copy(group = ActionGroup.CODE)
                else ->
                    decision(
                        StepEffect.EXTERNAL,
                        RiskLevel.HIGH,
                        true,
                        "запуск временного Python-скрипта"
                    ).copy(group = ActionGroup.CODE)
            }

            else -> decision(StepEffect.EXTERNAL, RiskLevel.HIGH, true, "неизвестный навык — подтверждение")
        }
    }

    private fun boolParam(raw: Any?): Boolean = when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        else -> raw?.toString()?.trim()?.lowercase() in setOf("true", "1", "yes", "on")
    }
}
