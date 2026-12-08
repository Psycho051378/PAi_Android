package com.pai.android.agent.permissions

/**
 * Готовые наборы правил. Пользовательские правила при смене пресета
 * не удаляются: заменяются только правила с source="preset".
 */
object PermissionPresets {

    fun rules(preset: PermissionPreset): List<PermissionRule> = when (preset) {
        PermissionPreset.CUSTOM -> emptyList()
        PermissionPreset.SAFE -> listOf(
            rule(preset, "home", "*", setOf("control", "write", "delete"), PermissionEffect.ASK, "Дом: спрашивать"),
            rule(preset, "files", "*", setOf("write", "delete"), PermissionEffect.ASK, "Файлы: запись с вопросом"),
            rule(preset, "mcp", "*", setOf("call"), PermissionEffect.ASK, "MCP: спрашивать"),
            rule(preset, "email", "*", setOf("send"), PermissionEffect.ASK, "Почта: отправка с вопросом"),
            rule(preset, "sms", "*", setOf("send"), PermissionEffect.ASK, "SMS: с вопросом"),
            rule(preset, "phone", "*", setOf("send"), PermissionEffect.ASK, "Звонки: с вопросом")
        )
        PermissionPreset.BALANCED -> listOf(
            rule(preset, "home", "*", setOf("control"), PermissionEffect.ASK, "Дом: управление с вопросом"),
            rule(preset, "home", "*", setOf("delete"), PermissionEffect.ASK, "Дом: удаление с вопросом"),
            rule(preset, "files", "*", setOf("read"), PermissionEffect.ALLOW, "Файлы: чтение разрешено"),
            rule(preset, "files", "*", setOf("write", "delete"), PermissionEffect.ASK, "Файлы: запись с вопросом"),
            rule(preset, "mcp", "*", setOf("call"), PermissionEffect.ASK, "MCP: спрашивать"),
            rule(preset, "email", "*", setOf("send"), PermissionEffect.ASK, "Почта: с вопросом"),
            rule(preset, "sms", "*", setOf("send"), PermissionEffect.ASK, "SMS: с вопросом"),
            rule(preset, "phone", "*", setOf("send"), PermissionEffect.ASK, "Звонки: с вопросом")
        )
        PermissionPreset.TRUSTED_HOME -> listOf(
            rule(preset, "home", "*", setOf("read", "control"), PermissionEffect.ALLOW, "Дом: управление разрешено"),
            rule(preset, "home", "*", setOf("delete"), PermissionEffect.ASK, "Дом: удаление с вопросом"),
            rule(preset, "files", "*", setOf("read"), PermissionEffect.ALLOW, "Файлы: чтение разрешено"),
            rule(preset, "files", "*", setOf("write", "delete"), PermissionEffect.ASK, "Файлы: запись с вопросом"),
            rule(preset, "mcp", "*", setOf("call"), PermissionEffect.ASK, "MCP: спрашивать"),
            rule(preset, "email", "*", setOf("send"), PermissionEffect.ASK, "Почта: с вопросом"),
            rule(preset, "sms", "*", setOf("send"), PermissionEffect.ASK, "SMS: с вопросом"),
            rule(preset, "phone", "*", setOf("send"), PermissionEffect.ASK, "Звонки: с вопросом")
        )
        PermissionPreset.DEVELOPER -> listOf(
            rule(preset, "files", "*", setOf("read", "write"), PermissionEffect.ALLOW, "Файлы: чтение/запись разрешены"),
            rule(preset, "files", "*", setOf("delete"), PermissionEffect.ASK, "Файлы: удаление с вопросом"),
            rule(preset, "mcp", "*", setOf("call"), PermissionEffect.ALLOW, "MCP: вызовы разрешены"),
            rule(preset, "home", "*", setOf("control"), PermissionEffect.ASK, "Дом: с вопросом"),
            rule(preset, "email", "*", setOf("send"), PermissionEffect.ASK, "Почта: с вопросом"),
            rule(preset, "sms", "*", setOf("send"), PermissionEffect.ASK, "SMS: с вопросом"),
            rule(preset, "phone", "*", setOf("send"), PermissionEffect.ASK, "Звонки: с вопросом")
        )
    }

    private fun rule(
        preset: PermissionPreset,
        domain: String,
        resource: String,
        actions: Set<String>,
        effect: PermissionEffect,
        label: String
    ) = PermissionRule(
        id = "preset_${preset.id}_${domain}_${actions.joinToString("_")}",
        domain = domain,
        resourcePattern = resource,
        actions = actions,
        effect = effect,
        label = label,
        source = "preset",
        priority = 0
    )
}
