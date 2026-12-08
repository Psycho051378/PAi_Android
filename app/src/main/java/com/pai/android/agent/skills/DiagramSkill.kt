package com.pai.android.agent.skills

import com.pai.android.agent.FileManager
import com.pai.android.agent.Intent as AgentIntent
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ResponseType
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Навык явного создания диаграмм.
 *
 * Раньше диаграммы были только побочным эффектом ответа ai_chat: модель
 * могла прислать Mermaid-блок, а приложение — отрисовать его. Этот навык
 * делает шаг предсказуемым: генерирует исходник, проверяет его, сохраняет
 * в workspace и возвращает блок, который UI превращает в карточку.
 */
@Singleton
class DiagramSkill @Inject constructor(
    private val fileManager: FileManager,
    private val aiRepository: AiRepository
) : Skill {

    override val name: String = "diagram"

    override val description: String =
        "Create, validate and save diagrams. Use for any request to draw a diagram, " +
            "flowchart, architecture, sequence, mind map or scheme. " +
            "Commands: create (description, type=mermaid|plantuml|graphviz|d2), " +
            "render (code, type, path), validate (code, type), list."

    override fun canHandle(intent: AgentIntent, query: String, params: Map<String, Any>): Boolean {
        if (params["command"]?.toString()?.trim()?.lowercase() == name) return true
        if (intent != AgentIntent.TOOL_OPERATION && intent != AgentIntent.COMMAND) return false
        val lower = query.lowercase()
        return listOf(
            "диаграм", "diagram", "flowchart", "блок-схем", "схем",
            "mind map", "интеллект-карт", "sequence diagram"
        ).any { lower.contains(it) }
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "command": {
              "type": "string",
              "enum": ["create", "render", "validate", "list"],
              "description": "create — generate from description; render — save provided code; validate — only check; list — saved diagrams"
            },
            "description": {"type": "string", "description": "What the diagram should show (for create)"},
            "type": {"type": "string", "enum": ["mermaid", "plantuml", "graphviz", "d2"]},
            "code": {"type": "string", "description": "Diagram source (for render/validate)"},
            "path": {"type": "string", "description": "Optional workspace path for the saved source"}
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        return try {
            val rawCommand = (params["command"] ?: params["action"] ?: "")
                .toString().trim().lowercase()
            val action = when (rawCommand) {
                "", name, "create", "draw", "generate" -> "create"
                "render", "save" -> "render"
                "validate", "check" -> "validate"
                "list", "ls" -> "list"
                else -> rawCommand
            }

            when (action) {
                "list" -> listDiagrams()
                "create" -> createDiagram(params)
                "render" -> renderDiagram(params)
                "validate" -> validateDiagram(params)
                else -> SkillResult.Error(
                    message = "Неизвестная команда diagram: $rawCommand",
                    details = "Доступно: create, render, validate, list"
                )
            }
        } catch (e: Exception) {
            SkillResult.Error(
                message = "Ошибка диаграммы",
                details = e.message ?: e.javaClass.simpleName
            )
        }
    }

    private suspend fun createDiagram(params: Map<String, Any>): SkillResult {
        val description = (params["description"] ?: params["query"] ?: params["goal"] ?: "")
            .toString().trim()
        if (description.isBlank() && params["code"] == null && params["source"] == null) {
            return SkillResult.Error(
                message = "Не указано, что нарисовать",
                details = "Передайте description с описанием диаграммы"
            )
        }
        val kind = kindOf(params["type"], description)
        val provided = (params["code"] ?: params["source"])?.toString()
        var code = provided?.let(DiagramSource::normalize)
            ?: generate(kind, description)
        var error = DiagramSource.validate(kind, code)

        // Один шанс на исправление: модель иногда присылает пояснение вместо кода.
        if (error != null && provided == null) {
            code = generate(kind, description, previous = code, previousError = error)
            error = DiagramSource.validate(kind, code)
        }
        if (error != null) {
            return SkillResult.Error(
                message = "Не удалось построить корректную диаграмму: $error",
                details = code.take(1500)
            )
        }
        return saveDiagram(kind, code, params["path"]?.toString())
    }

    private fun renderDiagram(params: Map<String, Any>): SkillResult {
        val code = (params["code"] ?: params["source"])?.toString()
            ?: return SkillResult.Error(
                message = "Не указан исходник диаграммы",
                details = "Передайте code или source"
            )
        val kind = kindOf(params["type"], "", code)
        val normalized = DiagramSource.normalize(code)
        DiagramSource.validate(kind, normalized)?.let { error ->
            return SkillResult.Error(message = "Некорректная диаграмма: $error")
        }
        return saveDiagram(kind, normalized, params["path"]?.toString())
    }

    private fun validateDiagram(params: Map<String, Any>): SkillResult {
        val code = (params["code"] ?: params["source"])?.toString()
            ?: return SkillResult.Error(message = "Не указан исходник диаграммы")
        val kind = kindOf(params["type"], "", code)
        val error = DiagramSource.validate(kind, code)
        return if (error == null) {
            SkillResult.Success(
                message = "✅ Синтаксис ${kind.fence} выглядит корректно",
                data = mapOf("type" to kind.name.lowercase())
            )
        } else {
            SkillResult.Error(message = "❌ $error")
        }
    }

    private fun listDiagrams(): SkillResult {
        fileManager.createDirectory("diagrams")
        val files = fileManager.listFiles("diagrams", recursive = false)
            .filter { !it.isDirectory }
            .filter { file ->
                DiagramKind.values().any { file.name.endsWith(".${it.extension}", ignoreCase = true) }
            }
        if (files.isEmpty()) {
            return SkillResult.Success(
                message = "📂 Сохранённых диаграмм пока нет",
                responseType = ResponseType.TEXT
            )
        }
        val list = files.joinToString("\n") { "• `${it.path}` (${it.sizeFormatted})" }
        return SkillResult.Success(
            message = "📐 **Диаграммы в workspace:**\n$list",
            data = mapOf("files" to files.map { it.path }),
            responseType = ResponseType.LIST
        )
    }

    private fun saveDiagram(kind: DiagramKind, code: String, requestedPath: String?): SkillResult {
        val path = requestedPath?.trim()?.takeIf { it.isNotBlank() }?.let { raw ->
            if (raw.contains('.')) raw else "$raw.${kind.extension}"
        } ?: "diagrams/diagram-${System.currentTimeMillis()}.${kind.extension}"
        if (!fileManager.writeFile(path, code)) {
            return SkillResult.Error(message = "Не удалось сохранить диаграмму в `$path`")
        }
        return SkillResult.Success(
            message = "```${kind.fence}\n$code\n```\n\n📁 Исходник: `$path`",
            data = mapOf(
                // Не "path": DecisionEngine для одиночного шага показывает
                // data["path"] вместо message и пользователь увидел бы только путь.
                "file" to path,
                "type" to kind.name.lowercase(),
                "code" to code
            ),
            responseType = ResponseType.RICH_TEXT
        )
    }

    private fun kindOf(type: Any?, description: String, code: String? = null): DiagramKind {
        DiagramKind.from(type?.toString())?.let { return it }
        code?.let { DiagramSource.detectKind(it) }?.let { return it }
        val lower = description.lowercase()
        return when {
            "plantuml" in lower -> DiagramKind.PLANTUML
            "graphviz" in lower || "dot " in lower -> DiagramKind.GRAPHVIZ
            " d2" in lower -> DiagramKind.D2
            else -> DiagramKind.MERMAID
        }
    }

    private suspend fun generate(
        kind: DiagramKind,
        description: String,
        previous: String? = null,
        previousError: String? = null
    ): String {
        val prompt = buildString {
            appendLine("Create a ${kind.name.lowercase()} diagram for this request:")
            appendLine(description)
            appendLine()
            appendLine("Return ONLY diagram source code. No markdown fences, no explanation.")
            appendLine("Keep it compact: at most 20 nodes or participants.")
            appendLine("Use labels in the user's language.")
            when (kind) {
                DiagramKind.MERMAID -> appendLine(
                    "The first line must be `flowchart TD`, `flowchart LR` or `sequenceDiagram`. " +
                        "Quote labels that contain spaces or punctuation: A[\"Мой сервис\"]."
                )
                DiagramKind.PLANTUML -> appendLine("Wrap the source in @startuml ... @enduml.")
                DiagramKind.GRAPHVIZ -> appendLine("Start with `digraph G {` and close the brace.")
                DiagramKind.D2 -> appendLine("Use D2 syntax, for example: user -> agent: question")
            }
            if (previous != null) {
                appendLine()
                appendLine("The previous attempt was invalid: $previousError")
                appendLine("Previous source:")
                appendLine(previous)
                appendLine("Fix the syntax and return only the corrected source.")
            }
        }
        val response = aiRepository.sendMessage(
            messages = listOf(Message.createUserMessage("diagram", prompt)),
            systemPrompt = "You are a diagram compiler. Output only valid diagram source.",
            memoryContext = ""
        )
        return DiagramSource.normalize(response.getOrThrow().text)
    }
}
