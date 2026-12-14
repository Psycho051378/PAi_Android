package com.pai.android.agent.device

import android.content.Context
import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.policy.OutboundMessageGuard
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Универсальные «руки» агента: снимок экрана, поиск элементов и базовые
 * действия через AccessibilityService. Никаких сценариев под конкретные
 * приложения — только примитивы, которые планировщик комбинирует сам.
 */
@Singleton
class DeviceUiSkill @Inject constructor(
    @ApplicationContext private val context: Context
) : Skill {

    override val name: String = "device_ui"
    override val description: String =
        "Read and control the phone screen through Android Accessibility: snapshot the current " +
            "window, click elements by text/description/id, type into fields, scroll, swipe, tap, " +
            "press back/home/recents, wait for text, take a screenshot. Snapshot elements carry a " +
            "universal role (text_input, send_button, header, list_item, dialog, button, icon, " +
            "checkbox, tab, scroll, text), independent of the app and language. You may target " +
            "role=text_input or role=send_button directly when the label is unknown, or filter " +
            "snapshot with role=<role>. Use snapshot before acting; " +
            "pass package=<pkg> to verify the target app is foreground. If an element is not found, " +
            "take a fresh snapshot, use the app's search field or scroll; the error lists similar " +
            "editable/clickable elements. Never invent labels like Message or Send; use only text " +
            "from the snapshot. For a text field without a label, call type without a target. " +
            "If a chat is already open and its message field is visible, do not click the contact " +
            "name/header (it opens the profile); type into the field or use its id. " +
            "In a user-facing reply, summarize the screen and show only the " +
            "relevant elements; never paste the entire raw snapshot. Passwords are blocked; ask " +
            "the user before purchases, deletions, sending money or messages."

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"])?.toString()?.lowercase()
        return command == name || command in COMMANDS
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "command": {
              "enum": ["status", "snapshot", "click", "type", "scroll", "swipe", "tap", "global", "wait", "screenshot", "open_settings"],
              "description": "status = service state; snapshot = read the screen tree; click/type/scroll/swipe/tap = act; global = back/home/recents/notifications/quick_settings; wait = wait for text; screenshot = PNG in workspace; open_settings = open Accessibility settings"
            },
            "target": {"type": "string", "description": "Visible text, content description or view id to find. Prefer text from the latest snapshot."},
            "role": {
              "enum": ["text_input", "send_button", "header", "list_item", "dialog", "button", "icon", "checkbox", "tab", "scroll", "text", "other"],
              "description": "Universal element role. If target is omitted, click/type the first element with this role."
            },
            "package": {"type": "string", "description": "Optional expected Android package for snapshot; if another app is active, the skill reports it instead of searching the wrong window."},
            "index": {"type": "integer", "description": "Node index from the latest snapshot (alternative to target)."},
            "value": {"type": "string", "description": "Text to type for command=type."},
            "submit": {"type": "boolean", "description": "For type: press the IME enter action after typing."},
            "direction": {"enum": ["down", "up", "left", "right"], "description": "Scroll direction."},
            "x": {"type": "number", "description": "X coordinate for tap/swipe. 0..1 means fraction of screen width."},
            "y": {"type": "number", "description": "Y coordinate for tap/swipe. 0..1 means fraction of screen height."},
            "x2": {"type": "number", "description": "End X for swipe."},
            "y2": {"type": "number", "description": "End Y for swipe."},
            "duration_ms": {"type": "integer", "description": "Swipe duration, default 320 ms."},
            "timeout_ms": {"type": "integer", "description": "Wait timeout, default 5000 ms."},
            "max_nodes": {"type": "integer", "description": "Snapshot node limit, default 140."}
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val rawCommand = params["command"]?.toString()?.trim()?.lowercase()
        val rawAction = params["action"]?.toString()?.trim()?.lowercase()
        val command = when {
            rawCommand in COMMANDS -> rawCommand
            rawAction in COMMANDS -> rawAction
            rawCommand == name && rawAction != null -> rawAction
            else -> rawCommand ?: rawAction
        } ?: return SkillResult.Error("Укажите command для device_ui")
        if (command == name) {
            return SkillResult.Error(
                "Укажите действие device_ui: status, snapshot, click, type, scroll, swipe, tap, global, wait, screenshot."
            )
        }
        if (!DeviceUiController.isConnected()) {
            return SkillResult.Error(
                "Служба управления экраном выключена. Включите PAI в Настройки → Специальные возможности → Управление экраном.",
                details = "Используйте command=open_settings, чтобы открыть настройки Accessibility."
            )
        }
        return when (command) {
            "status" -> status()
            "snapshot" -> snapshot(params)
            "click" -> click(params)
            "type" -> type(params)
            "scroll" -> scroll(params)
            "swipe" -> swipe(params)
            "tap" -> tap(params)
            "global" -> global(params)
            "wait" -> waitFor(params)
            "screenshot" -> screenshot()
            "open_settings" -> openSettings()
            else -> SkillResult.Error("Неизвестное действие device_ui: $command")
        }
    }

    private fun status(): SkillResult {
        val result = DeviceUiController.status(context)
        return if (result.ok) {
            SkillResult.Success(result.message, result.data, ResponseType.TEXT)
        } else {
            SkillResult.Error(result.message, details = "command=open_settings откроет настройки")
        }
    }

    private suspend fun snapshot(params: Map<String, Any>): SkillResult {
        val maxNodes = intParam(params, "max_nodes") ?: DeviceUiController.DEFAULT_MAX_NODES
        val result = DeviceUiController.snapshot(
            maxNodes = maxNodes.coerceIn(20, 400),
            expectedPackage = stringParam(params, "package"),
            roleFilter = stringParam(params, "role")
        )
        return if (result.ok) {
            SkillResult.Success(result.message, result.data, ResponseType.TEXT)
        } else {
            SkillResult.Error(result.message)
        }
    }

    private suspend fun click(params: Map<String, Any>): SkillResult {
        val target = stringParam(params, "target")
        val index = intParam(params, "index")
        val role = stringParam(params, "role")
        if (target.isNullOrBlank() && index == null && role.isNullOrBlank()) {
            return SkillResult.Error(
                "target пустой. Сделайте snapshot и передайте видимый текст/description, index или role элемента."
            )
        }
        val result = DeviceUiController.click(
            target = target,
            index = index,
            role = role
        )
        return result.toSkillResult()
    }

    private suspend fun type(params: Map<String, Any>): SkillResult {
        val value = stringParam(params, "value") ?: stringParam(params, "text")
            ?: return SkillResult.Error("Укажите value — текст для ввода")
        if (value.isEmpty()) return SkillResult.Error("Пустой текст не вводится")
        if (OutboundMessageGuard.looksLikeAssistantReport(value)) {
            return SkillResult.Error(
                "Текст похож на ответ пользователю/отчёт (история переписки, «не могу подтвердить», «отправить?»), " +
                    "а не на сообщение контакту. Сформируйте короткий текст сообщения от первого лица без пояснений."
            )
        }
        val result = DeviceUiController.type(
            target = stringParam(params, "target"),
            text = value,
            index = intParam(params, "index"),
            submit = boolParam(params, "submit"),
            role = stringParam(params, "role")
        )
        return result.toSkillResult()
    }

    private suspend fun scroll(params: Map<String, Any>): SkillResult {
        val direction = stringParam(params, "direction") ?: "down"
        val result = DeviceUiController.scroll(
            direction = direction,
            target = stringParam(params, "target")
        )
        return result.toSkillResult()
    }

    private suspend fun swipe(params: Map<String, Any>): SkillResult {
        val x1 = floatParam(params, "x") ?: return SkillResult.Error("Укажите x")
        val y1 = floatParam(params, "y") ?: return SkillResult.Error("Укажите y")
        val x2 = floatParam(params, "x2") ?: return SkillResult.Error("Укажите x2")
        val y2 = floatParam(params, "y2") ?: return SkillResult.Error("Укажите y2")
        val result = DeviceUiController.swipe(
            x1, y1, x2, y2, intParam(params, "duration_ms")?.toLong() ?: 320L
        )
        return result.toSkillResult()
    }

    private suspend fun tap(params: Map<String, Any>): SkillResult {
        val x = floatParam(params, "x") ?: return SkillResult.Error("Укажите x")
        val y = floatParam(params, "y") ?: return SkillResult.Error("Укажите y")
        return DeviceUiController.tap(x, y).toSkillResult()
    }

    private suspend fun global(params: Map<String, Any>): SkillResult {
        val action = stringParam(params, "target")
            ?: stringParam(params, "value")
            ?: stringParam(params, "action")
            ?: return SkillResult.Error("Укажите действие: back, home, recents, notifications, quick_settings")
        return DeviceUiController.global(action).toSkillResult()
    }

    private suspend fun waitFor(params: Map<String, Any>): SkillResult {
        val target = stringParam(params, "target")
            ?: return SkillResult.Error("Укажите target — текст, который нужно дождаться")
        val timeout = intParam(params, "timeout_ms")?.toLong() ?: 5_000L
        return DeviceUiController.waitFor(target, timeout).toSkillResult()
    }

    private suspend fun screenshot(): SkillResult {
        val result = DeviceUiController.screenshot(context)
        return if (result.ok) {
            SkillResult.Success(result.message, result.data, ResponseType.TEXT)
        } else {
            SkillResult.Error(result.message)
        }
    }

    private fun openSettings(): SkillResult {
        DeviceUiController.openAccessibilitySettings(context)
        return SkillResult.Success(
            "Открыл настройки специальных возможностей. Найдите PAI → «Управление экраном» и включите службу.",
            mapOf("opened" to true),
            ResponseType.TEXT
        )
    }

    private fun DeviceUiController.ActionResult.toSkillResult(): SkillResult =
        if (ok) {
            SkillResult.Success(message, data, ResponseType.TEXT)
        } else {
            SkillResult.Error(message)
        }

    private fun stringParam(params: Map<String, Any>, key: String): String? =
        params[key]?.toString()?.trim()?.takeIf { it.isNotBlank() }

    private fun intParam(params: Map<String, Any>, key: String): Int? = when (val value = params[key]) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull()
        else -> null
    }

    private fun floatParam(params: Map<String, Any>, key: String): Float? = when (val value = params[key]) {
        is Number -> value.toFloat()
        is String -> value.toFloatOrNull()
        else -> null
    }

    private fun boolParam(params: Map<String, Any>, key: String): Boolean = when (val value = params[key]) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        else -> value?.toString()?.trim()?.lowercase() in setOf("true", "1", "yes", "on")
    }

    companion object {
        private val COMMANDS = setOf(
            "status", "snapshot", "click", "type", "scroll", "swipe", "tap",
            "global", "wait", "screenshot", "open_settings"
        )
    }
}
