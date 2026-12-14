package com.pai.android.agent.skills

/**
 * Манифест внешнего навыка.
 */
data class SkillTestCase(
    val input: String,
    val expectedContains: String,
    /** JSON-объект с типизированными params для этого теста. */
    val paramsJson: String = ""
)

data class SkillManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val author: String = "",
    val instructions: String,
    val endpoint: String = "",  // URL для PHP-навыков
    val type: String = "php",  // "php" (HTTP) или "python" (локальный)
    val mainScript: String = "",  // имя .py файла для type=python
    val triggers: List<String> = emptyList(),  // ключевые слова для активации
    val skip_words: List<String> = emptyList(),  // слова для очистки из запроса
    val timeout: Int = 30,  // таймаут выполнения в секундах (по умолчанию 30)
    val params: Map<String, String> = emptyMap(),  // paramName -> type
    val enabled: Boolean = true,
    val sha256: String = "",  // SHA-256 скрипта
    val parametersSchema: String = "",  // JSON Schema входных params
    val tests: List<SkillTestCase> = emptyList(),  // проверки ввода/ожидаемого вывода
    val capabilities: List<String> = emptyList(),  // network, files
    val signature: String = ""  // HMAC-SHA256 манифеста ключом приложения
)

/**
 * Поля локального манифеста. Идентификатор обязан совпадать с именем файла:
 * по нему адаптер регистрируется как ext_<id>, а SkillStore удаляет файлы.
 * Старые манифесты могли не содержать id — тогда берём имя файла.
 */
object SkillManifestFields {
    fun resolveId(rawId: String?, fallback: String): String =
        rawId?.trim()?.takeIf { it.isNotBlank() } ?: fallback.trim()

    fun resolveName(rawName: String?, id: String): String =
        rawName?.trim()?.takeIf { it.isNotBlank() } ?: id
}

data class SkillIndex(
    val skills: List<SkillIndexEntry>
)

data class SkillIndexEntry(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val manifest_url: String
)
