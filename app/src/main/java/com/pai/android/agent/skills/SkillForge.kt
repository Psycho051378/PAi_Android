package com.pai.android.agent.skills

import android.content.Context
import com.pai.android.agent.SkillRegistry
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Конвейер самосоздания навыка:
 * черновик -> статическая проверка -> smoke-прогон -> манифест с sha256 ->
 * регистрация. Опасность самого создания закрывает риск-политика рантайма
 * (skill_forge = CRITICAL, требует подтверждения).
 */
@Singleton
class SkillForge @Inject constructor(
    @ApplicationContext private val context: Context,
    private val aiRepository: AiRepository,
    private val pythonSkill: PythonSkill,
    private val skillRegistry: SkillRegistry
) {

    data class ForgeOutcome(
        val success: Boolean,
        val message: String,
        val skillName: String? = null,
        val manifestPath: String? = null
    )

    suspend fun forge(goal: String, nameHint: String? = null): ForgeOutcome = withContext(Dispatchers.IO) {
        if (goal.isBlank()) return@withContext ForgeOutcome(false, "Пустая цель навыка")
        if (!PythonSkill.enabled) {
            return@withContext ForgeOutcome(
                false,
                "Python выключен в разделе «Навыки». Включите его, чтобы создавать Python-навыки."
            )
        }

        val response = aiRepository.sendMessage(
            messages = listOf(Message.createUserMessage("skill_forge", buildPrompt(goal, nameHint))),
            systemPrompt = "You design small, safe Python skills. Return ONLY valid JSON.",
            memoryContext = ""
        )
        if (response.isFailure) {
            return@withContext ForgeOutcome(
                false,
                "Не удалось сгенерировать навык: ${response.exceptionOrNull()?.message}"
            )
        }

        val jsonText = extractJson(response.getOrThrow().text)
            ?: return@withContext ForgeOutcome(false, "Модель не вернула JSON манифеста")
        val json = runCatching { JSONObject(jsonText) }.getOrNull()
            ?: return@withContext ForgeOutcome(false, "Некорректный JSON манифеста")

        val id = sanitizeId(json.optString("id", nameHint ?: "forged_skill"))
        val name = json.optString("name", goal.take(60)).ifBlank { goal.take(60) }
        val description = json.optString("description", goal.take(160)).ifBlank { goal.take(160) }
        val code = json.optString("code", "")
        val smokeInput = json.optString("smoke_input", "test")
        val triggers = parseTriggers(json.optJSONArray("triggers"), goal)

        if (id.isBlank()) return@withContext ForgeOutcome(false, "Недопустимое имя навыка")
        if (code.isBlank()) return@withContext ForgeOutcome(false, "Модель не вернула код навыка")
        if (code.length > 20_000) return@withContext ForgeOutcome(false, "Код навыка слишком большой")
        forbiddenReason(code)?.let { return@withContext ForgeOutcome(false, it) }

        val syntax = PythonVerifier.checkSyntax(code)
        if (!syntax.ok) {
            return@withContext ForgeOutcome(false, "Синтаксис Python: ${PythonVerifier.describe(syntax)}")
        }
        val smoke = runCatching {
            withTimeout(20_000L) { PythonVerifier.smokeRun(code, smokeInput) }
        }.getOrElse { PythonVerifier.Result(false, "run", it.message ?: "timeout") }
        if (!smoke.ok) {
            return@withContext ForgeOutcome(false, "Smoke-прогон: ${PythonVerifier.describe(smoke)}")
        }

        // Тот же каталог, который сканирует ExternalSkillRepository при старте:
        // манифест <id>.json и скрипт <id>.py лежат рядом.
        val root = skillsRoot()
        if (!root.exists() && !root.mkdirs()) {
            return@withContext ForgeOutcome(false, "Не удалось создать каталог навыков")
        }
        val scriptFile = File(root, "$id.py")
        val manifestFile = File(root, "$id.json")
        scriptFile.writeText(code, Charsets.UTF_8)

        val manifest = SkillManifest(
            id = id,
            name = name,
            version = "1.0.0",
            description = description,
            author = "PAi self-forged",
            instructions = goal.take(2000),
            type = "python",
            mainScript = "$id.py",
            triggers = triggers,
            timeout = 30,
            enabled = true,
            sha256 = sha256(code)
        )
        manifestFile.writeText(manifestToJson(manifest).toString(2), Charsets.UTF_8)

        val adapter = ExternalSkillAdapter(manifest, pythonSkill, root.absolutePath)
        skillRegistry.register(adapter)

        ForgeOutcome(
            success = true,
            message = "✅ Навык '${manifest.name}' создан и зарегистрирован как ${adapter.name}. " +
                "Манифест: ${manifestFile.absolutePath}",
            skillName = adapter.name,
            manifestPath = manifestFile.absolutePath
        )
    }

    private fun buildPrompt(goal: String, nameHint: String?): String = """
        Create a small Python skill for an Android AI agent.
        Goal: "$goal"
        ${if (!nameHint.isNullOrBlank()) "Preferred id: $nameHint" else ""}

        The script runs with a global variable `query` (user request as a string).
        It must print the result to stdout and be self-contained.
        Forbidden: os.system, subprocess, ctypes, shutil.rmtree, eval, exec, __import__.
        Prefer standard library; network only if the goal explicitly requires it.

        Return ONLY JSON:
        {
          "id": "snake_case_id",
          "name": "human readable name",
          "description": "what it does",
          "triggers": ["keyword1", "keyword2"],
          "code": "python code using query and print(...)",
          "smoke_input": "sample query for a smoke test"
        }
    """.trimIndent()

    private fun forbiddenReason(code: String): String? {
        val forbidden = listOf(
            "os.system", "subprocess", "ctypes", "shutil.rmtree",
            "eval(", "exec(", "__import__"
        )
        val hit = forbidden.firstOrNull { code.contains(it, ignoreCase = true) }
        return hit?.let { "Код содержит запрещённую конструкцию: $it" }
    }

    private fun parseTriggers(array: JSONArray?, goal: String): List<String> {
        val fromModel = if (array != null) {
            (0 until array.length()).mapNotNull { i ->
                array.optString(i).takeIf { it.isNotBlank() }
            }
        } else {
            emptyList()
        }
        if (fromModel.isNotEmpty()) return fromModel.take(8).distinct()
        return goal.lowercase()
            .split(Regex("[^a-zA-Zа-яА-Я0-9_]+"))
            .filter { it.length > 3 }
            .distinct()
            .take(5)
    }

    private fun sanitizeId(raw: String): String {
        val cleaned = raw.lowercase()
            .replace(Regex("[^a-z0-9_]+"), "_")
            .trim('_')
            .trim()
        val withPrefix = if (cleaned.firstOrNull()?.isLetter() == true) cleaned else "forged_$cleaned"
        var candidate = withPrefix.take(40)
        var suffix = 2
        while (File(skillsRoot(), "$candidate.json").exists() ||
            File(skillsRoot(), "$candidate.py").exists()
        ) {
            candidate = withPrefix.take(35) + "_" + suffix
            suffix++
        }
        return candidate
    }

    private fun skillsRoot(): File = File(
        context.getExternalFilesDir(null) ?: context.filesDir,
        "workspace/skills"
    )

    private fun extractJson(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun manifestToJson(manifest: SkillManifest): JSONObject = JSONObject().apply {
        put("id", manifest.id)
        put("name", manifest.name)
        put("version", manifest.version)
        put("description", manifest.description)
        put("author", manifest.author)
        put("instructions", manifest.instructions)
        put("endpoint", manifest.endpoint)
        put("type", manifest.type)
        put("mainScript", manifest.mainScript)
        put("triggers", JSONArray(manifest.triggers))
        put("timeout", manifest.timeout)
        put("enabled", manifest.enabled)
        put("sha256", manifest.sha256)
    }
}
