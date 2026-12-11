package com.pai.android.agent.skills

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Одноразовые Python-скрипты: написать, запустить, поправить, посмотреть
 * результат, удалить или закрепить как навык. Это не постоянный навык и не
 * замена device_ui; только вычисления, парсинг и работа с данными.
 */
@Singleton
class PythonScratchSkill @Inject constructor(
    @ApplicationContext private val context: Context,
    private val skillForge: SkillForge
) : Skill {

    override val name: String = "python_scratch"

    override val description: String =
        "Temporary Python scratchpad for tasks without a dedicated tool. Commands: " +
            "write (id, code), run (id or code, query, allow_network, allow_files), " +
            "fix (same as write), inspect (id), list, discard (id), promote (id, goal, " +
            "name, description, test_input, expected_contains). Write small scripts, run " +
            "them, inspect stdout/errors, fix and rerun; then discard or promote into a " +
            "review-gated skill. Never use it for UI control when device_ui applies."

    data class ScratchEntry(
        val id: String,
        val path: String,
        val updatedAt: Long,
        val size: Long
    )

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"])?.toString()?.lowercase()
        return command == name || command in COMMANDS
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "command": {
              "enum": ["write", "run", "fix", "inspect", "list", "discard", "promote"],
              "description": "write/fix = save code; run = execute saved or supplied code; inspect = last output; list = scratch files; discard = delete; promote = save as a signed disabled skill"
            },
            "id": {"type": "string", "description": "Scratch script id (snake_case)"},
            "code": {"type": "string", "description": "Python code for write/fix/run"},
            "query": {"type": "string", "description": "Value passed to the script as global query"},
            "allow_network": {"type": "boolean", "description": "Allow network imports when explicitly needed"},
            "allow_files": {"type": "boolean", "description": "Allow file writes when explicitly needed"},
            "goal": {"type": "string", "description": "What the promoted skill should do"},
            "name": {"type": "string", "description": "Human name for the promoted skill"},
            "description": {"type": "string", "description": "Description for the promoted skill"},
            "parameters_json": {"type": "string", "description": "Promote: JSON Schema object for the skill params"},
            "test_input": {"type": "string", "description": "Promote: test input"},
            "expected_contains": {"type": "string", "description": "Promote: expected output fragment"},
            "tests_json": {"type": "string", "description": "Promote: JSON array of {input, expected_contains}"}
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult = withContext(Dispatchers.IO) {
        val command = (params["command"] ?: params["action"])?.toString()?.trim()?.lowercase()
            ?: return@withContext SkillResult.Error("Укажите команду python_scratch")
        when (command) {
            "write", "fix" -> write(params)
            "run", "execute" -> run(params)
            "inspect", "output" -> inspect(params)
            "list" -> list()
            "discard", "delete" -> discard(params)
            "promote", "save_skill" -> promote(params)
            else -> SkillResult.Error("Неизвестная команда python_scratch: $command")
        }
    }

    private fun write(params: Map<String, Any>): SkillResult {
        val code = params["code"]?.toString()
            ?: return SkillResult.Error("Укажите code")
        if (code.isBlank()) return SkillResult.Error("Пустой код не записывается")
        if (code.length > 20_000) return SkillResult.Error("Код слишком большой")
        val id = sanitizeId(params["id"]?.toString().orEmpty())
        val file = scriptFile(id)
        return try {
            root().mkdirs()
            file.writeText(code, Charsets.UTF_8)
            SkillResult.Success(
                "📝 Scratch-скрипт сохранён: $id\n${file.absolutePath}",
                data = mapOf("id" to id, "path" to file.absolutePath)
            )
        } catch (e: Exception) {
            SkillResult.Error("Не удалось записать scratch-скрипт: ${e.message}")
        }
    }

    private fun run(params: Map<String, Any>): SkillResult {
        if (!PythonSkill.enabled) {
            return SkillResult.Error("Python выключен в разделе «Навыки»")
        }
        val supplied = params["code"]?.toString()
        val id = sanitizeId(params["id"]?.toString().orEmpty())
        if (supplied == null && params["id"]?.toString().isNullOrBlank()) {
            return SkillResult.Error("Укажите id сохранённого скрипта или code")
        }
        return try {
            val code = if (supplied != null) supplied else readCode(id)
                ?: return SkillResult.Error("Scratch-скрипт не найден: $id")
            val allowNetwork = boolParam(params, "allow_network")
            val allowFiles = boolParam(params, "allow_files")
            val policy = PythonVerifier.checkPolicy(code, allowNetwork, allowFiles)
            if (!policy.ok) {
                val findings = policy.findings.ifEmpty { listOfNotNull(policy.error) }
                return SkillResult.Error(
                    "Статическая проверка scratch-кода не пройдена: " +
                        findings.take(3).joinToString("; ")
                )
            }
            if (supplied != null) {
                root().mkdirs()
                scriptFile(id).writeText(supplied, Charsets.UTF_8)
            }
            val query = params["query"]?.toString().orEmpty()
            val run = PythonVerifier.runWithOutput(code, query)
            saveResult(id, query, run)
            val body = if (run.ok) {
                run.output.ifBlank { "(пустой вывод)" }
            } else {
                "ошибка: ${run.error}"
            }
            val message = buildString {
                appendLine(if (run.ok) "✅ scratch $id" else "❌ scratch $id")
                appendLine(body.take(4_000))
                if (run.ok) appendLine("Продолжите: inspect, fix/run или promote/discard.")
            }.trimEnd()
            if (run.ok) {
                SkillResult.Success(
                    message,
                    data = mapOf("id" to id, "output" to run.output, "ok" to true)
                )
            } else {
                SkillResult.Error(message, details = run.error)
            }
        } catch (e: Exception) {
            SkillResult.Error("Scratch run failed: ${e.message}")
        }
    }

    private fun inspect(params: Map<String, Any>): SkillResult {
        val id = sanitizeId(params["id"]?.toString().orEmpty())
        val result = resultFile(id)
        if (!result.exists()) {
            return SkillResult.Error("Нет сохранённого результата для $id")
        }
        return try {
            val json = JsonParser.parseString(result.readText()).asJsonObject
            val ok = json.get("ok")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val output = json.string("output")
            val error = json.string("error")
            SkillResult.Success(
                buildString {
                    appendLine((if (ok) "✅" else "❌") + " scratch $id")
                    appendLine(if (ok) output.ifBlank { "(пустой вывод)" } else error)
                    appendLine("Запуск: " + json.string("at"))
                }.trimEnd(),
                data = mapOf("id" to id, "ok" to ok)
            )
        } catch (e: Exception) {
            SkillResult.Error("Не удалось прочитать результат: ${e.message}")
        }
    }

    suspend fun entries(): List<ScratchEntry> = withContext(Dispatchers.IO) {
        root().listFiles { file -> file.isFile && file.extension == "py" }
            ?.map { file ->
                ScratchEntry(
                    id = file.nameWithoutExtension,
                    path = file.absolutePath,
                    updatedAt = file.lastModified(),
                    size = file.length()
                )
            }
            ?.sortedByDescending { it.updatedAt }
            .orEmpty()
    }

    suspend fun read(id: String): String? = withContext(Dispatchers.IO) {
        readCode(sanitizeId(id))
    }

    suspend fun discardById(id: String): Boolean = withContext(Dispatchers.IO) {
        val safe = sanitizeId(id)
        val script = scriptFile(safe)
        val result = resultFile(safe)
        val existed = script.exists() || result.exists()
        script.delete()
        result.delete()
        existed
    }

    private fun list(): SkillResult {
        // list() вызывается из execute на IO; entries() использует withContext(IO),
        // но здесь нужен синхронный результат, поэтому читаем файлы напрямую.
        val files = root().listFiles { file -> file.isFile && file.extension == "py" }
            ?.map { file ->
                ScratchEntry(
                    id = file.nameWithoutExtension,
                    path = file.absolutePath,
                    updatedAt = file.lastModified(),
                    size = file.length()
                )
            }
            ?.sortedByDescending { it.updatedAt }
            .orEmpty()
        if (files.isEmpty()) {
            return SkillResult.Success("Черновиков Python нет.")
        }
        return SkillResult.Success(
            buildString {
                appendLine("🐍 Scratch-скрипты: ${files.size}")
                files.take(20).forEach { entry ->
                    appendLine("• ${entry.id} · ${entry.size} B · ${entry.path}")
                }
            }.trimEnd(),
            data = mapOf("count" to files.size)
        )
    }

    private fun discard(params: Map<String, Any>): SkillResult {
        val id = sanitizeId(params["id"]?.toString().orEmpty())
        val script = scriptFile(id)
        val result = resultFile(id)
        val existed = script.exists() || result.exists()
        script.delete()
        result.delete()
        return if (existed) {
            SkillResult.Success("🗑 Scratch $id удалён.")
        } else {
            SkillResult.Error("Scratch-скрипт не найден: $id")
        }
    }

    private suspend fun promote(params: Map<String, Any>): SkillResult {
        val id = sanitizeId(params["id"]?.toString().orEmpty())
        val code = readCode(id)
            ?: return SkillResult.Error("Scratch-скрипт не найден: $id")
        val goal = listOf("goal", "description", "name")
            .firstNotNullOfOrNull { key -> params[key]?.toString()?.trim()?.takeIf { it.isNotBlank() } }
            ?: id
        val name = params["name"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val tests = parseTests(params)
        val capabilities = buildList {
            if (boolParam(params, "allow_network")) add("network")
            if (boolParam(params, "allow_files")) add("files")
        }
        val outcome = skillForge.promote(
            goal = goal,
            code = code,
            nameHint = name,
            tests = tests,
            capabilities = capabilities,
            parametersSchema = params["parameters_json"]?.toString().orEmpty()
        )
        return if (outcome.success) {
            SkillResult.Success(
                outcome.message,
                data = mapOf("skill" to outcome.skillName.orEmpty(), "manifest" to outcome.manifestPath.orEmpty())
            )
        } else {
            SkillResult.Error(outcome.message)
        }
    }

    private fun parseTests(params: Map<String, Any>): List<SkillTestCase> {
        val raw = params["tests_json"]?.toString()
        if (!raw.isNullOrBlank()) {
            return runCatching {
                JsonParser.parseString(raw).asJsonArray.mapNotNull { element ->
                    val obj = element.takeIf { it.isJsonObject }?.asJsonObject
                        ?: return@mapNotNull null
                    val input = obj.string("input").trim()
                    val expected = obj.string("expected_contains")
                        .ifBlank { obj.string("expectedContains") }
                        .trim()
                    val paramsJson = obj.get("params")
                        ?.takeIf { it.isJsonObject }
                        ?.asJsonObject
                        ?.toString()
                        .orEmpty()
                    if (input.isBlank() || expected.isBlank()) {
                        null
                    } else {
                        SkillTestCase(input, expected, paramsJson)
                    }
                }.take(5)
            }.getOrDefault(emptyList())
        }
        val input = params["test_input"]?.toString()?.trim().orEmpty()
        val expected = params["expected_contains"]?.toString()?.trim().orEmpty()
        return if (input.isNotBlank() && expected.isNotBlank()) {
            listOf(SkillTestCase(input, expected))
        } else {
            emptyList()
        }
    }

    private fun saveResult(id: String, query: String, run: PythonVerifier.RunResult) {
        val json = JsonObject().apply {
            addProperty("id", id)
            addProperty("query", query)
            addProperty("ok", run.ok)
            addProperty("output", run.output)
            addProperty("error", run.error)
            addProperty("at", System.currentTimeMillis().toString())
        }
        runCatching { resultFile(id).writeText(json.toString(), Charsets.UTF_8) }
    }

    private fun readCode(id: String): String? {
        val file = scriptFile(id)
        return if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    private fun scriptFile(id: String): File = File(root(), "$id.py")

    private fun resultFile(id: String): File = File(root(), "$id.result.json")

    private fun root(): File = File(
        context.getExternalFilesDir(null) ?: context.filesDir,
        "workspace/scratch"
    )

    private fun sanitizeId(raw: String): String {
        val cleaned = raw.lowercase()
            .replace(Regex("[^a-z0-9_]+"), "_")
            .trim('_')
            .take(40)
        return cleaned.ifBlank { "scratch_${System.currentTimeMillis()}" }
    }

    private fun boolParam(params: Map<String, Any>, key: String): Boolean = when (val value = params[key]) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        else -> value?.toString()?.trim()?.lowercase() in setOf("true", "1", "yes", "on")
    }

    private fun JsonObject.string(key: String): String =
        get(key)?.takeIf { !it.isJsonNull }?.asString ?: ""

    companion object {
        private val COMMANDS = setOf(
            "write", "run", "execute", "fix", "inspect", "output", "list",
            "discard", "delete", "promote", "save_skill"
        )
    }
}
