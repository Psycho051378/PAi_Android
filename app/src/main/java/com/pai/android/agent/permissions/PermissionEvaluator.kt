package com.pai.android.agent.permissions

/**
 * Чистый resolver областей: без Android и без базы.
 *
 * Он не заменяет AgentActionPolicy, а уточняет её: если найдено правило,
 * оно может разрешить, запретить или принудительно спросить. Если правила
 * нет — работает прежняя логика approval.
 */
object PermissionEvaluator {

    fun evaluate(
        rules: List<PermissionRule>,
        request: PermissionRequest,
        now: Long = System.currentTimeMillis()
    ): PermissionDecision? {
        val targets = targets(request)
        if (targets.isEmpty()) return null
        val candidates = mutableListOf<Pair<PermissionRule, PermissionTarget>>()
        for (target in targets) {
            for (rule in rules) {
                if (!rule.isActive(now)) continue
                if (rule.taskId != null && rule.taskId != request.scheduledTaskId) continue
                if (!domainMatches(rule.domain, target.domain)) continue
                if (!globMatches(rule.resourcePattern, target.resource)) continue
                if (!actionMatches(rule.actions, target.action)) continue
                candidates += rule to target
            }
        }
        val best = candidates.maxWithOrNull(
            compareBy<Pair<PermissionRule, PermissionTarget>> {
                specificity(it.first, it.second, request.scheduledTaskId)
            }.thenBy { it.first.priority }
                .thenBy { effectRank(it.first.effect) }
                .thenBy { it.first.createdAt }
        ) ?: return null
        val (rule, target) = best
        return PermissionDecision(
            effect = rule.effect,
            rule = rule,
            target = target,
            reason = buildString {
                append("Правило «${rule.label.ifBlank { rule.resourcePattern }}»")
                append(": ${rule.effect.name.lowercase()}")
                append(" для ${target.domain}/${target.resource}/${target.action}")
                rule.expiresAt?.let { append(", до ${java.util.Date(it)}") }
            }
        )
    }

    fun suggest(request: PermissionRequest): PermissionSuggestion? {
        val target = targets(request).firstOrNull { it.domain != "*" } ?: return null
        val label = when (target.domain) {
            "home" -> when {
                target.resource.startsWith("room:") ->
                    "Всегда для комнаты «${target.resource.removePrefix("room:")}»"
                target.resource.startsWith("device:") ->
                    "Всегда для устройства «${target.resource.removePrefix("device:")}»"
                else -> "Всегда для умного дома"
            }
            "files" -> "Всегда для «${target.resource}»"
            "mcp" -> "Всегда для MCP-инструмента «${target.resource}»"
            "email" -> "Всегда для почты"
            "sms" -> "Всегда для SMS"
            "phone" -> "Всегда для звонков"
            else -> "Всегда для «${target.resource}»"
        }
        return PermissionSuggestion(
            domain = target.domain,
            resourcePattern = target.resource,
            actions = setOf(target.action),
            label = label,
            taskId = request.scheduledTaskId
        )
    }

    fun targets(request: PermissionRequest): List<PermissionTarget> {
        val skill = request.skill.trim().lowercase().removePrefix("tool_")
        val params = request.params
        return when {
            skill == "home" -> homeTargets(params)
            skill == "file_system" -> fileTargets(params)
            skill.startsWith("mcp_") -> listOf(
                PermissionTarget("mcp", skill, "call"),
                PermissionTarget("mcp", "*", "call"),
                PermissionTarget("*", "*", "call")
            )
            skill == "email" -> {
                val action = if (command(params).contains("send")) "send" else "read"
                listOf(
                    PermissionTarget("email", if (action == "send") "send" else "*", action),
                    PermissionTarget("*", "*", action)
                )
            }
            skill == "sms" -> listOf(
                PermissionTarget("sms", "*", "send"),
                PermissionTarget("*", "*", "send")
            )
            skill == "call" -> listOf(
                PermissionTarget("phone", "*", "send"),
                PermissionTarget("*", "*", "send")
            )
            else -> listOf(
                PermissionTarget("skill", skill, "execute"),
                PermissionTarget("*", "*", "execute")
            )
        }
    }

    private fun homeTargets(params: Map<String, Any>): List<PermissionTarget> {
        val action = when (val cmd = command(params)) {
            "", "home_control", "control" -> "control"
            else -> when {
                cmd.contains("scan") || cmd.contains("status") ||
                    cmd.contains("test") || cmd.contains("list") -> "read"
                cmd.contains("forget") || cmd.contains("delete") -> "delete"
                cmd.contains("rename") || cmd.contains("group") -> "write"
                else -> "control"
            }
        }
        val result = mutableListOf<PermissionTarget>()
        firstParam(params, "group", "room", "group_name")?.let {
            result += PermissionTarget("home", "room:${slug(it)}", action)
        }
        firstParam(params, "device_name", "device", "device_id")?.let {
            result += PermissionTarget("home", "device:${slug(it)}", action)
        }
        result += PermissionTarget("home", "*", action)
        result += PermissionTarget("*", "*", action)
        return result
    }

    private fun fileTargets(params: Map<String, Any>): List<PermissionTarget> {
        val action = when (val cmd = command(params)) {
            "list_files", "list", "ls", "find", "search", "read_file", "read",
            "cat", "get_file_info", "file_info", "stat", "info" -> "read"
            "delete", "remove", "rm" -> "delete"
            "write_file", "write", "save", "append_file", "append",
            "move", "mv", "rename", "copy", "cp", "create_folder", "mkdir",
            "edit_file", "edit", "format_file", "format" -> "write"
            else -> "write"
        }
        val rawPath = (params["path"] ?: params["source"] ?: "")
            .toString().trim().trimStart('/').trimStart('\\')
        val resource = rawPath.ifBlank { "*" }
        return listOf(
            PermissionTarget("files", resource, action),
            PermissionTarget("files", "*", action),
            PermissionTarget("*", "*", action)
        )
    }

    private fun command(params: Map<String, Any>): String =
        (params["command"] ?: params["action"] ?: params["operation"] ?: "")
            .toString().trim().lowercase()

    private fun firstParam(params: Map<String, Any>, vararg keys: String): String? {
        for (key in keys) {
            val value = params[key]?.toString()?.trim().orEmpty()
            if (value.isNotBlank() && value != "null") return value
        }
        return null
    }

    private fun slug(value: String): String =
        value.trim().lowercase().replace(Regex("[^a-zа-я0-9]+"), "_").trim('_')

    private fun domainMatches(pattern: String, domain: String): Boolean =
        pattern == "*" || pattern.equals(domain, ignoreCase = true)

    private fun actionMatches(actions: Set<String>, action: String): Boolean =
        actions.isEmpty() || actions.any {
            it == "*" || it.equals(action, ignoreCase = true)
        }

    private fun globMatches(pattern: String, value: String): Boolean {
        if (pattern == "*") return true
        val regex = buildString {
            append('^')
            for (char in pattern) {
                when (char) {
                    '*' -> append(".*")
                    '?' -> append('.')
                    else -> append(Regex.escape(char.toString()))
                }
            }
            append('$')
        }
        return Regex(regex, RegexOption.IGNORE_CASE).matches(value)
    }

    private fun specificity(
        rule: PermissionRule,
        target: PermissionTarget,
        taskId: String?
    ): Int {
        var score = 0
        if (rule.taskId != null && rule.taskId == taskId) score += 1000
        if (rule.domain.equals(target.domain, ignoreCase = true)) score += 100
        if (rule.resourcePattern != "*") score += 50 + rule.resourcePattern.length.coerceAtMost(80)
        if (rule.actions.isNotEmpty() && "*" !in rule.actions) score += 20
        return score
    }

    private fun effectRank(effect: PermissionEffect): Int = when (effect) {
        PermissionEffect.ALLOW -> 1
        PermissionEffect.ASK -> 2
        PermissionEffect.DENY -> 3
    }
}
