package com.pai.android.agent.skills

import com.pai.android.data.repository.MemoryRepository
import com.pai.android.agent.SkillRegistry
import com.pai.android.agent.SkillTrust
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ExternalSkillRepository @Inject constructor(
    private val memoryRepository: MemoryRepository,
    private val signer: SkillSigner
) {
    var pythonSkill: com.pai.android.agent.Skill? = null
    var skillsDirectory: String = ""
    private var skillRegistry: SkillRegistry? = null
    
    fun attachRegistry(registry: SkillRegistry) {
        skillRegistry = registry
    }
    companion object {
        // Базовый URL репозитория навыков на сайте пользователя
        var repositoryBaseUrl: String = "https://pai.com.ru/skills"
        private const val LOCAL_URL = "http://10.0.2.2:8005/skills"
        private const val STORAGE_CATEGORY = "external_skills"
        private const val STORAGE_KEY = "installed"
    }

    /**
     * Загружает список доступных навыков из репозитория.
     */
    suspend fun fetchAvailableSkills(): List<SkillIndexEntry> = withContext(Dispatchers.IO) {
        // plaintext LAN-фолбэк убран (безопасность): только HTTPS-источник
        val urls = listOf("$repositoryBaseUrl/index.json")
        for (urlStr in urls) {
            try {
                val url = URL(urlStr)
                val conn = url.openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                val text = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(text)
                val arr = json.getJSONArray("skills")
                val result = (0 until arr.length()).map { i ->
                    val obj = arr.getJSONObject(i)
                    SkillIndexEntry(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        version = obj.getString("version"),
                        description = obj.optString("description", ""),
                        manifest_url = obj.getString("manifest_url")
                    )
                }
                return@withContext result
            } catch (e: Exception) {
                println("ExternalSkillRepo: fetch failed: $urlStr — ${e.message}")
            }
        }
        emptyList()
    }

    /**
     * Загружает манифест конкретного навыка.
     */
    suspend fun fetchManifest(manifestUrl: String): SkillManifest? = withContext(Dispatchers.IO) {
        // только исходный URL манифеста (HTTPS-источник)
        val urls = listOf(manifestUrl)
        for (urlStr in urls) {
            try {
                val url = URL(urlStr)
                val conn = url.openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                val text = conn.inputStream.bufferedReader().readText()
                val manifest = SkillManifestCodec.fromJson(text)
                    ?.takeIf { it.id.isNotBlank() }
                    ?: return@withContext null
                return@withContext manifest
            } catch (e: Exception) {
                println("ExternalSkillRepo: fetchManifest failed: $urlStr - ${e.message}")
            }
        }
        null
    }

    /**
     * Сохраняет установленный навык в постоянную память и перерегистрирует.
     */
    suspend fun saveInstalledSkill(manifest: SkillManifest) {
        rememberInstalledSkill(manifest)
        skillRegistry?.let { reloadExtSkills(it) }
    }

    /**
     * Сохраняет манифест без перерегистрации. Нужен forge: навык должен
     * появиться в «Навыках» выключенным, до просмотра кода.
     */
    suspend fun rememberInstalledSkill(manifest: SkillManifest) {
        val existing = getInstalledSkills().toMutableList()
        existing.removeAll { it.id == manifest.id }
        existing.add(manifest)
        saveInstalledList(existing)
    }

    /**
     * Удаляет навык — из памяти и физически (файлы .json и .py).
     */
    suspend fun removeInstalledSkill(skillId: String) {
        // 1. Удаляем из списка установленных
        val existing = getInstalledSkills().toMutableList()
        val removed = existing.find { it.id == skillId }
        existing.removeAll { it.id == skillId }
        saveInstalledList(existing)

        // 2. Удаляем физические файлы навыка с диска
        if (removed != null && skillsDirectory.isNotBlank()) {
            // Файлы называются по id. name — человекочитаемая подпись и может
            // содержать пробелы; пробуем оба варианта для старых установок.
            val bases = listOf(removed.id, removed.name)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            for (base in bases) {
                val jsonFile = java.io.File(skillsDirectory, "$base.json")
                val pyFile = java.io.File(skillsDirectory, "$base.py")
                try {
                    if (jsonFile.exists()) {
                        jsonFile.delete()
                        println("ExternalSkillRepo: deleted $jsonFile")
                    }
                    if (pyFile.exists()) {
                        pyFile.delete()
                        println("ExternalSkillRepo: deleted $pyFile")
                    }
                } catch (e: Exception) {
                    println("ExternalSkillRepo: error deleting files for '$base': ${e.message}")
                }
            }
        }

        // 3. Пересканируем директорию (без reloadExtSkills, чтобы не восстановить удалённое)
        skillRegistry?.let { registry ->
            val extSkills = registry.getAllSkills().filter { it.name.startsWith("ext_") }
            for (sk in extSkills) {
                val file = java.io.File(skillsDirectory, sk.name.removePrefix("ext_") + ".json")
                if (!file.exists()) {
                    registry.unregister(sk.name)
                    println("ExternalSkillRepo: unregistered missing skill '" + sk.name + "'")
                }
            }
            scanLocalSkills(registry)
        }
    }

    /**
     * Возвращает список установленных навыков.
     */
    suspend fun getInstalledSkills(): List<SkillManifest> {
        val fact = memoryRepository.getFactByCategoryAndKey(STORAGE_CATEGORY, STORAGE_KEY)
            ?: return emptyList()
        return try {
            val arr = JsonParser.parseString(fact.value).asJsonArray
            arr.mapNotNull { element ->
                element.takeIf { it.isJsonObject }?.asJsonObject?.let { obj ->
                    SkillManifestCodec.fromJsonObject(obj, "")
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private suspend fun saveInstalledList(skills: List<SkillManifest>) {
        val arr = JsonArray()
        skills.forEach { skill ->
            arr.add(SkillManifestCodec.toJsonObject(skill))
        }
        memoryRepository.savePermanentFactFull(
            category = STORAGE_CATEGORY,
            key = STORAGE_KEY,
            value = arr.toString(),
            confidence = 0.5f,
            scope = "user",
            tags = "skills"
        )
    }

    /**
     * Обновляет статус enabled для навыка.
     */
    suspend fun toggleSkill(skillId: String, enabled: Boolean) {
        val skills = getInstalledSkills().toMutableList()
        val idx = skills.indexOfFirst { it.id == skillId }
        if (idx >= 0) {
            skills[idx] = skills[idx].copy(enabled = enabled)
            saveInstalledList(skills)
        }
        skillRegistry?.let { reloadExtSkills(it) }
    }

    /** Сохраняет подпись в тот же локальный манифест, который читает скан. */
    private suspend fun writeManifestFile(skill: SkillManifest): Boolean =
        withContext(Dispatchers.IO) {
            if (skillsDirectory.isBlank()) return@withContext false
            val candidates = listOf(skill.id, skill.name)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .map { java.io.File(skillsDirectory, "$it.json") }
            val target = candidates.firstOrNull { it.isFile } ?: return@withContext false
            runCatching {
                target.writeText(SkillManifestCodec.toJson(skill), Charsets.UTF_8)
                true
            }.getOrDefault(false)
        }

    /** Код локального Python-навыка для экрана проверки. */
    suspend fun readSkillCode(skill: SkillManifest): String? = withContext(Dispatchers.IO) {
        if (skill.type != "python" || skill.mainScript.isBlank() || skillsDirectory.isBlank()) {
            return@withContext null
        }
        val file = java.io.File(skillsDirectory, skill.mainScript)
        if (!file.exists() || !file.isFile) return@withContext null
        runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    /**
     * Выполняет сгенерированные проверки. Вызывается только после того, как
     * пользователь открыл код и нажал «Включить».
     */
    suspend fun runSkillTests(skill: SkillManifest): List<SkillTestResult> =
        withContext(Dispatchers.IO) {
            if (skill.type != "python" || skill.tests.isEmpty()) return@withContext emptyList()
            val code = readSkillCode(skill)
                ?: return@withContext listOf(
                    SkillTestResult(
                        input = "",
                        expectedContains = "",
                        output = "",
                        error = "Файл навыка не найден: ${skill.mainScript}",
                        passed = false
                    )
                )
            skill.tests.map { test ->
                val run = PythonVerifier.runWithOutput(
                    code = code,
                    input = test.input,
                    paramsJson = test.paramsJson
                )
                SkillTestEvaluator.evaluate(test, run.ok, run.output, run.error)
            }
        }

    data class EnableResult(
        val success: Boolean,
        val message: String,
        val tests: List<SkillTestResult> = emptyList()
    )

    /**
     * Включает навык после просмотра кода: проверяет подпись, при наличии
     * тестов исполняет их и только при успехе регистрирует навык.
     */
    suspend fun reviewAndEnable(skillId: String): EnableResult = withContext(Dispatchers.IO) {
        val skill = getInstalledSkills().find { it.id == skillId }
            ?: return@withContext EnableResult(false, "Навык не найден: $skillId")
        if (skill.signature.isNotBlank()) {
            val valid = runCatching { signer.verify(skill) }.getOrDefault(false)
            if (!valid) {
                return@withContext EnableResult(
                    false,
                    "Подпись манифеста не совпадает. Навык не включён."
                )
            }
        }
        val warnings = mutableListOf<String>()
        val needsSignature = skill.signature.isBlank()
        if (needsSignature) {
            warnings.add("Старый навык без подписи: после проверки он будет подписан ключом приложения.")
        }
        if (skill.type == "python" && !PythonSkill.enabled) {
            return@withContext EnableResult(
                false,
                "Python выключен в разделе «Навыки». Сначала включите Python."
            )
        }
        if (skill.type == "python") {
            val code = readSkillCode(skill)
                ?: return@withContext EnableResult(
                    false,
                    "Файл навыка не найден: ${skill.mainScript}"
                )
            val policy = PythonVerifier.checkPolicy(
                code = code,
                allowNetwork = "network" in skill.capabilities,
                allowFileWrite = "files" in skill.capabilities
            )
            if (!policy.ok) {
                val findings = policy.findings.ifEmpty {
                    listOfNotNull(policy.error?.takeIf { it.isNotBlank() })
                }
                return@withContext EnableResult(
                    false,
                    "Статическая проверка не пройдена: " +
                        findings.take(3).joinToString("; ").ifBlank { "неизвестная ошибка" }
                )
            }
        }
        val tests = if (skill.type == "python") runSkillTests(skill) else emptyList()
        val failed = tests.filter { !it.passed }
        if (failed.isNotEmpty()) {
            val first = failed.first()
            val detail = first.error
                ?: "получено: ${first.output.take(200).ifBlank { "(пусто)" }}"
            return@withContext EnableResult(
                false,
                "Проверка не пройдена (input=${first.input.take(80)}): $detail",
                tests
            )
        }
        if (skill.type == "python" && skill.tests.isEmpty()) {
            warnings.add("У навыка нет проверок; включён после просмотра кода.")
        }

        var reviewed = skill.copy(enabled = true)
        if (needsSignature) {
            val signature = runCatching { signer.sign(reviewed) }.getOrElse { error ->
                return@withContext EnableResult(
                    false,
                    "Навык проверен, но подписать его не удалось: " +
                        (error.message ?: "ошибка Keystore")
                )
            }
            reviewed = reviewed.copy(signature = signature)
            if (!writeManifestFile(reviewed)) {
                return@withContext EnableResult(
                    false,
                    "Не удалось записать подпись в манифест навыка."
                )
            }
        }
        val updated = getInstalledSkills().toMutableList()
        val index = updated.indexOfFirst { it.id == skill.id }
        if (index < 0) return@withContext EnableResult(false, "Навык исчез из списка")
        updated[index] = reviewed
        saveInstalledList(updated)
        val registry = skillRegistry
        if (registry != null) {
            runCatching { reloadExtSkills(registry) }
                .onFailure { warnings.add("Навык сохранён, но регистрация не удалась: ${it.message}") }
        }
        val passedText = if (tests.isEmpty()) "без проверок" else "проверок: ${tests.size}, все пройдены"
        EnableResult(
            success = true,
            message = buildString {
                append("Навык «${skill.name}» включён ($passedText).")
                warnings.forEach { append("\n⚠️ $it") }
            },
            tests = tests
        )
    }

    suspend fun registerInstalledSkills(skillRegistry: SkillRegistry) {
        val installed = getInstalledSkills()
        for (manifest in installed) {
            if (!manifest.enabled) continue
            // Локальные файлы проходит только scanLocalSkills: он проверяет
            // подпись/хеш. Иначе манифест из installed-списка обходил бы trust.
            val hasLocalManifest = skillsDirectory.isNotBlank() &&
                listOf(manifest.id, manifest.name)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .any { java.io.File(skillsDirectory, "$it.json").exists() }
            if (hasLocalManifest) continue
            try {
                val adapter = ExternalSkillAdapter(manifest, pythonSkill, skillsDirectory)
                skillRegistry.register(adapter)
                println("ExternalSkillRepo: registered '${adapter.name}' from PC")
            } catch (e: Exception) {
                println("ExternalSkillRepo: register '${manifest.name}' failed: ${e.message}")
            }
        }
        scanLocalSkills(skillRegistry)
    }
    
    /** Re-scan local skills (called from UI or after file changes) */
    suspend fun refreshLocalSkills() {
        try {
            println("refreshLocalSkills: skillsDirectory='" + skillsDirectory + "'")
            val registry = skillRegistry
            if (registry == null) { println("refreshLocalSkills: skillRegistry is null"); return }
            println("refreshLocalSkills: registry available")
            // Unregister local skills whose files were deleted
            val localSkills = registry.getAllSkills().filter { it.name.startsWith("ext_") }
            println("refreshLocalSkills: found " + localSkills.size + " ext_ skills in registry")
            for (sk in localSkills) {
                val file = java.io.File(skillsDirectory, sk.name.removePrefix("ext_") + ".json")
                if (!file.exists()) {
                    registry.unregister(sk.name)
                    println("refreshLocalSkills: unregistered missing skill '" + sk.name + "'")
                }
            }
            scanLocalSkills(registry)
        } catch (e: Exception) {
            println("refreshLocalSkills error: " + e.message)
        }
    }

    /** Scan workspace\/skills\/ for local .json manifests */
    private suspend fun scanLocalSkills(skillRegistry: SkillRegistry) {
        if (skillsDirectory.isBlank()) { println("scanLocalSkills: skillsDirectory is blank"); return }
        println("scanLocalSkills: scanning " + skillsDirectory)
        try {
            val dir = java.io.File(skillsDirectory)
            if (!dir.exists() || !dir.isDirectory) { println("scanLocalSkills: directory not found: " + skillsDirectory); return }
            dir.listFiles { f -> f.extension == "json" }?.forEach { file ->
                try {
                    val manifest = SkillManifestCodec.fromJson(
                        file.readText(),
                        file.nameWithoutExtension
                    ) ?: run {
                        println("ExternalSkillRepo: некорректный манифест " + file.name)
                        return@forEach
                    }
                    if (manifest.id != file.nameWithoutExtension) {
                        println(
                            "ExternalSkillRepo: id '${manifest.id}' не совпадает с именем файла " +
                                file.name + " — пропускаю"
                        )
                        return@forEach
                    }
                    if (manifest.type == "python" && manifest.mainScript.isBlank()) {
                        println("ExternalSkillRepo: у Python-навыка '${manifest.name}' нет mainScript")
                        return@forEach
                    }
                    val scriptFile = manifest.mainScript
                        .takeIf { it.isNotBlank() }
                        ?.let { java.io.File(skillsDirectory, it) }
                    if (manifest.type == "python" && (scriptFile == null || !scriptFile.exists())) {
                        println("ExternalSkillRepo: скрипт навыка '${manifest.name}' не найден")
                        return@forEach
                    }
                    // SHA-256 подтверждает целостность, HMAC — авторство.
                    val shaOk = manifest.sha256.isBlank() ||
                        (scriptFile?.exists() == true &&
                            SkillTrust.verify(scriptFile.readBytes(), manifest.sha256))
                    val signatureState: Boolean? = when {
                        !shaOk -> false
                        manifest.signature.isBlank() -> null
                        else -> runCatching { signer.verify(manifest) }.getOrDefault(false)
                    }
                    if (signatureState == false) {
                        println(
                            "ExternalSkillRepo: ⛔ подпись/хеш навыка '" + manifest.name +
                                "' не подтверждены — навык НЕ регистрирую"
                        )
                        val disabled = manifest.copy(enabled = false)
                        skillRegistry.unregister("ext_${disabled.id}")
                        val existing = getInstalledSkills().toMutableList()
                        existing.removeAll { it.id == disabled.id }
                        existing.add(disabled)
                        saveInstalledList(existing)
                        return@forEach
                    }

                    // Локальный навык включается только явным действием
                    // пользователя в «Навыках». Поле enabled в самом файле
                    // недостаточно: иначе правка JSON обходила бы ревью.
                    val savedState = getInstalledSkills().find { it.id == manifest.id }?.enabled
                    // Старые локальные навыки без HMAC-подписи требуют
                    // повторного ревью: одного прошлого enabled недостаточно,
                    // иначе манифест можно подменить на диске.
                    val finalEnabled = SkillTrust.localSkillEnabled(savedState, signatureState)
                    val effectiveManifest = manifest.copy(enabled = finalEnabled)
                    val existing = getInstalledSkills().toMutableList()
                    existing.removeAll { it.id == effectiveManifest.id }
                    existing.add(effectiveManifest)
                    saveInstalledList(existing)
                    if (effectiveManifest.enabled) {
                        val localAdapter = ExternalSkillAdapter(
                            effectiveManifest,
                            pythonSkill,
                            skillsDirectory
                        )
                        skillRegistry.register(localAdapter)
                        println("ExternalSkillRepo: registered local '" + localAdapter.name + "'")
                    } else {
                        skillRegistry.unregister("ext_${effectiveManifest.id}")
                        println(
                            "ExternalSkillRepo: '" + effectiveManifest.name +
                                "' сохранён, но ОТКЛЮЧЁН (ждёт проверки)"
                        )
                    }
                } catch (e: Exception) {
                    println("ExternalSkillRepo: scan local failed for " + file.name + ": " + e.message)
                }
            }
        } catch (e: Exception) {
            println("ExternalSkillRepo: scanLocalSkills error: " + e.message)
        }
    }
    
    suspend fun reloadExtSkills(skillRegistry: SkillRegistry) {
        // Unregister all existing ext_ skills
        val extSkills = skillRegistry.getAllSkills().filter { it.name.startsWith("ext_") }
        for (skill in extSkills) {
            skillRegistry.unregister(skill.name)
        }
        // Re-register from PC
        registerInstalledSkills(skillRegistry)
    }

}



