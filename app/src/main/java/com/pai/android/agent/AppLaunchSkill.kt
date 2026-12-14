package com.pai.android.agent

import android.content.Context
import android.content.Intent as AndroidIntent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.pai.android.agent.device.DeviceUiController
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Поиск, запуск и управление установленными приложениями.
 *
 * Поиск локальный: подпись, пакет, транслитерация. Если запрос — естественная
 * формулировка («сфоткай меня»), навык один раз спрашивает модель, как
 * называется приложение, и повторяет локальный поиск. Списка фраз нет.
 *
 * Управление ограничено тем, что разрешает Android: открыть настройки
 * приложения, системный экран удаления и страницу магазина. Force stop и
 * очистка данных требуют действия пользователя в системных настройках.
 */
class AppLaunchSkill(
    private val context: Context,
    private val aiRepository: AiRepository? = null
) : Skill {

    override val name: String = "app_launch"
    override val description: String =
        "Search, launch, inspect and manage Android apps: list/search installed apps, open app settings, uninstall, open store page. Force stop/clear data are done by the user in app settings."

    companion object {
        private val COMMANDS = setOf(
            "launch", "open", "list", "search", "info", "settings",
            "uninstall", "delete", "store", "play_store"
        )

        /**
         * Быстрые подсказки для популярных системных приложений. Это не
         * основной механизм поиска, а fallback, если PackageManager не отдал
         * подпись или пакет переименован вендором.
         */
        private val KNOWN_PACKAGES = mapOf(
            "настройки" to listOf("com.android.settings"),
            "settings" to listOf("com.android.settings"),
            "калькулятор" to listOf("com.android.calculator2", "com.sec.android.app.popupcalculator", "com.google.android.calculator"),
            "calculator" to listOf("com.android.calculator2", "com.sec.android.app.popupcalculator", "com.google.android.calculator"),
            "камера" to listOf("com.android.camera", "com.sec.android.camera", "com.google.android.apps.camera"),
            "camera" to listOf("com.android.camera", "com.sec.android.camera", "com.google.android.apps.camera"),
            "часы" to listOf("com.android.deskclock", "com.sec.android.app.clockpackage", "com.google.android.deskclock"),
            "clock" to listOf("com.android.deskclock", "com.sec.android.app.clockpackage", "com.google.android.deskclock"),
            "контакты" to listOf("com.android.contacts", "com.samsung.android.app.contacts"),
            "contacts" to listOf("com.android.contacts", "com.samsung.android.app.contacts"),
            "телефон" to listOf("com.android.dialer", "com.samsung.android.dialer"),
            "phone" to listOf("com.android.dialer", "com.samsung.android.dialer"),
            "хром" to listOf("com.android.chrome", "com.chrome.beta", "org.chromium.chrome"),
            "chrome" to listOf("com.android.chrome", "com.chrome.beta", "org.chromium.chrome"),
            "браузер" to listOf("com.android.chrome", "com.android.browser", "com.sec.android.app.sbrowser", "com.chrome.beta"),
            "browser" to listOf("com.android.chrome", "com.android.browser", "com.sec.android.app.sbrowser"),
            "календарь" to listOf("com.android.calendar", "com.samsung.android.calendar", "com.google.android.calendar"),
            "calendar" to listOf("com.android.calendar", "com.samsung.android.calendar", "com.google.android.calendar"),
            "галерея" to listOf("com.android.gallery3d", "com.sec.android.gallery3d", "com.google.android.apps.photos"),
            "gallery" to listOf("com.android.gallery3d", "com.sec.android.gallery3d", "com.google.android.apps.photos"),
            "файлы" to listOf("com.android.documentsui", "com.sec.android.app.myfiles"),
            "files" to listOf("com.android.documentsui", "com.sec.android.app.myfiles"),
            "youtube" to listOf("com.google.android.youtube", "com.vanced.android.youtube"),
            "плей маркет" to listOf("com.android.vending"),
            "play store" to listOf("com.android.vending"),
            "сообщения" to listOf("com.android.mms", "com.samsung.android.messaging", "com.google.android.apps.messaging"),
            "messages" to listOf("com.android.mms", "com.samsung.android.messaging", "com.google.android.apps.messaging"),
            "заметки" to listOf("com.android.notes", "com.samsung.android.app.notes", "com.google.android.keep"),
            "notes" to listOf("com.android.notes", "com.samsung.android.app.notes", "com.google.android.keep"),
            "музыка" to listOf("com.android.music", "com.sec.android.app.music", "com.google.android.music"),
            "music" to listOf("com.android.music", "com.sec.android.app.music", "com.google.android.music"),
            "карты" to listOf("com.google.android.apps.maps"),
            "maps" to listOf("com.google.android.apps.maps")
        )
    }

    override fun getToolSchema(): String = """
{
  "type": "object",
  "properties": {
    "command": {
      "type": "string",
      "enum": ["launch", "list", "search", "info", "settings", "uninstall", "store"],
      "description": "launch — open an app; list/search — find installed apps; info — package/version/install info; settings — open Android app settings (force stop/clear data are available there); uninstall — open the system uninstall confirmation; store — open the app store page."
    },
    "app_name": {
      "type": "string",
      "description": "App name in any language, or package name."
    },
    "package_name": {
      "type": "string",
      "description": "Android package name, e.g. com.android.settings."
    },
    "query": {
      "type": "string",
      "description": "Original user request or search term. Used when command=list/search or when no app_name is given."
    },
    "limit": {
      "type": "integer",
      "description": "Maximum results for list/search (default 40)."
    }
  },
  "required": ["command"]
}
""".trimIndent()

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = params["command"]?.toString()?.lowercase(Locale.ROOT).orEmpty()
        return intent == Intent.APP_LAUNCH || command in COMMANDS
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        return try {
            val command = (params["command"] as? String)?.lowercase(Locale.ROOT) ?: "launch"
            val raw = firstNonBlank(
                params["app_name"],
                params["package_name"],
                params["app"],
                params["query"]
            )
            val limit = (params["limit"] as? Number)?.toInt()?.coerceIn(1, 200) ?: 40

            when (command) {
                "list", "search" -> listApps(raw, limit)
                "info", "app_info" -> appInfo(raw)
                "settings", "app_settings", "open_settings" -> openAppSettings(raw)
                "uninstall", "delete" -> uninstall(raw)
                "store", "play_store" -> openStore(raw)
                else -> launch(raw)
            }
        } catch (e: Exception) {
            println("❌ AppLaunchSkill ошибка: ${e.message}")
            SkillResult.Error(
                message = "Ошибка при работе с приложениями",
                details = e.message
            )
        }
    }

    data class AppInfo(
        val displayName: String,
        val packageName: String,
        val launchIntent: AndroidIntent?,
        val isSystem: Boolean,
        val versionName: String,
        val versionCode: Long,
        val firstInstallTime: Long,
        val lastUpdateTime: Long
    )

    private data class ScoredApp(val app: AppInfo, val score: Int)

    private fun firstNonBlank(vararg values: Any?): String =
        values.mapNotNull { it?.toString()?.trim() }.firstOrNull { it.isNotBlank() }.orEmpty()

    private fun looksLikePackage(value: String): Boolean =
        value.isNotBlank() && value.contains(".") && !value.contains(" ") &&
            value.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+"))

    private fun loadApps(launchableOnly: Boolean): List<AppInfo> {
        val pm = context.packageManager
        val result = mutableListOf<AppInfo>()
        try {
            val packages = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            for (app in packages) {
                val launchIntent = pm.getLaunchIntentForPackage(app.packageName)
                if (launchableOnly && launchIntent == null) continue
                val label = runCatching {
                    pm.getApplicationLabel(app).toString()
                }.getOrDefault(app.packageName)
                val pkgInfo = runCatching {
                    pm.getPackageInfo(app.packageName, 0)
                }.getOrNull()
                val versionCode = if (pkgInfo == null) 0L else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        pkgInfo.longVersionCode
                    } else {
                        @Suppress("DEPRECATION")
                        pkgInfo.versionCode.toLong()
                    }
                }
                result += AppInfo(
                    displayName = label,
                    packageName = app.packageName,
                    launchIntent = launchIntent,
                    isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    versionName = pkgInfo?.versionName.orEmpty(),
                    versionCode = versionCode,
                    firstInstallTime = pkgInfo?.firstInstallTime ?: 0L,
                    lastUpdateTime = pkgInfo?.lastUpdateTime ?: 0L
                )
            }
        } catch (e: Exception) {
            println("⚠️ AppLaunchSkill: getInstalledApplications ошибка: ${e.message}")
        }
        return result.sortedBy { it.displayName.lowercase(Locale.ROOT) }
    }

    private fun resolve(query: String, apps: List<AppInfo>): List<ScoredApp> {
        if (query.isBlank()) return emptyList()
        val lower = query.lowercase(Locale.ROOT).trim()

        if (looksLikePackage(lower)) {
            val exact = apps.filter { it.packageName.equals(lower, ignoreCase = true) }
            if (exact.isNotEmpty()) return exact.map { ScoredApp(it, 100) }
        }

        val known = KNOWN_PACKAGES[lower] ?: KNOWN_PACKAGES.entries
            .firstOrNull { lower.contains(it.key) }?.value
        if (known != null) {
            val installed = apps.filter { it.packageName in known }
            if (installed.isNotEmpty()) {
                return installed.map { ScoredApp(it, 100) }
            }
        }

        return apps.mapNotNull { app ->
            val score = AppMatcher.score(lower, app.displayName, app.packageName)
            if (score > 0) ScoredApp(app, score) else null
        }
            .sortedWith(
                compareByDescending<ScoredApp> { it.score }
                    .thenBy { it.app.displayName.lowercase(Locale.ROOT) }
            )
    }

    private suspend fun launch(raw: String): SkillResult {
        if (raw.isBlank()) return SkillResult.Error("Не указано приложение для запуска.")
        var query = raw
        var apps = loadApps(launchableOnly = true)
        var matches = resolve(query, apps)

        if (matches.isEmpty() && aiRepository != null) {
            val extracted = extractAppNameWithAI(query)
            if (extracted.isNotBlank() && !extracted.equals(query, ignoreCase = true)) {
                query = extracted
                apps = loadApps(launchableOnly = true)
                matches = resolve(query, apps)
            }
        }

        val chosen = chooseOne(matches)
            ?: return ambiguityOrNotFound(query, matches)
        val app = chosen.app
        val intent = app.launchIntent
            ?: return SkillResult.Error("У приложения «${app.displayName}» нет экрана запуска.")
        return try {
            intent.addFlags(AndroidIntent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            DeviceUiController.noteLaunchedPackage(app.packageName)
            var foreground = false
            if (DeviceUiController.isConnected()) {
                var attempt = 0
                while (!foreground && attempt < 12) {
                    delay(300)
                    val active = DeviceUiController.activePackage()
                    if (active.equals(app.packageName, ignoreCase = true)) {
                        foreground = true
                    }
                    attempt++
                }
            }
            val active = DeviceUiController.activePackage()
            val message = if (DeviceUiController.isConnected() && !foreground) {
                "✅ Запущено: ${app.displayName}, но активное окно сейчас " +
                    (active ?: "недоступно") + ". Возможно, система показала диалог."
            } else {
                "✅ **Запущено:** ${app.displayName}"
            }
            SkillResult.Success(
                message = message,
                data = mapOf(
                    "app_name" to app.displayName,
                    "package_name" to app.packageName,
                    "launched" to true,
                    "foreground" to foreground,
                    "active_package" to (active ?: "")
                )
            )
        } catch (e: Exception) {
            SkillResult.Error(
                message = "Не удалось запустить «${app.displayName}»",
                details = e.message
            )
        }
    }

    private suspend fun listApps(query: String, limit: Int): SkillResult {
        val apps = loadApps(launchableOnly = true)
        val matched = if (query.isBlank()) apps else resolve(query, apps).map { it.app }
        if (matched.isEmpty()) {
            return SkillResult.Error(
                if (query.isBlank()) "Не удалось получить список приложений."
                else "Приложение «$query» не найдено."
            )
        }
        val shown = matched.take(limit)
        val text = buildString {
            appendLine("📱 Найдено приложений: ${matched.size}")
            shown.forEach { app ->
                appendLine("- ${app.displayName} — ${app.packageName}")
            }
            if (matched.size > shown.size) appendLine("… и ещё ${matched.size - shown.size}")
        }.trim()
        return SkillResult.Success(
            message = text,
            data = mapOf(
                "apps" to shown.map {
                    mapOf(
                        "name" to it.displayName,
                        "package" to it.packageName,
                        "version" to it.versionName
                    )
                }
            )
        )
    }

    private suspend fun appInfo(raw: String): SkillResult {
        val matches = resolve(raw, loadApps(launchableOnly = false))
        val app = chooseOne(matches)?.app
            ?: return ambiguityOrNotFound(raw, matches)
        val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        val text = buildString {
            appendLine("📱 **${app.displayName}**")
            appendLine("Пакет: `${app.packageName}`")
            appendLine("Версия: ${app.versionName.ifBlank { "?" }} (${app.versionCode})")
            appendLine(if (app.isSystem) "Системное приложение" else "Пользовательское приложение")
            appendLine("Запускается: ${if (app.launchIntent != null) "да" else "нет"}")
            if (app.firstInstallTime > 0) appendLine("Установлено: ${date.format(Date(app.firstInstallTime))}")
            if (app.lastUpdateTime > 0) appendLine("Обновлено: ${date.format(Date(app.lastUpdateTime))}")
        }.trim()
        return SkillResult.Success(
            message = text,
            data = mapOf(
                "package" to app.packageName,
                "version" to app.versionName,
                "version_code" to app.versionCode,
                "system" to app.isSystem
            )
        )
    }

    private suspend fun openAppSettings(raw: String): SkillResult {
        val matches = resolve(raw, loadApps(launchableOnly = false))
        val app = chooseOne(matches)?.app
            ?: return ambiguityOrNotFound(raw, matches)
        return try {
            val intent = AndroidIntent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${app.packageName}")
                addFlags(AndroidIntent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            SkillResult.Success(
                "Открыты настройки приложения «${app.displayName}». Здесь можно остановить его или очистить данные."
            )
        } catch (e: Exception) {
            SkillResult.Error("Не удалось открыть настройки «${app.displayName}»", e.message)
        }
    }

    private suspend fun uninstall(raw: String): SkillResult {
        val matches = resolve(raw, loadApps(launchableOnly = false))
        val app = chooseOne(matches)?.app
            ?: return ambiguityOrNotFound(raw, matches)
        if (app.packageName == context.packageName) {
            return SkillResult.Error("Нельзя удалить само приложение Pai.")
        }
        return try {
            val intent = AndroidIntent(AndroidIntent.ACTION_DELETE).apply {
                data = Uri.parse("package:${app.packageName}")
                addFlags(AndroidIntent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            SkillResult.Success(
                "Открыто системное подтверждение удаления «${app.displayName}». " +
                    "Удаление завершится только после подтверждения в Android."
            )
        } catch (e: Exception) {
            SkillResult.Error("Не удалось открыть удаление «${app.displayName}»", e.message)
        }
    }

    private suspend fun openStore(raw: String): SkillResult {
        val matches = resolve(raw, loadApps(launchableOnly = false))
        val app = chooseOne(matches)?.app
            ?: return ambiguityOrNotFound(raw, matches)
        return try {
            val market = AndroidIntent(AndroidIntent.ACTION_VIEW, Uri.parse("market://details?id=${app.packageName}"))
                .addFlags(AndroidIntent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(market)
            } catch (_: Exception) {
                context.startActivity(
                    AndroidIntent(
                        AndroidIntent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=${app.packageName}")
                    ).addFlags(AndroidIntent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            SkillResult.Success("Открыта страница «${app.displayName}» в магазине.")
        } catch (e: Exception) {
            SkillResult.Error("Не удалось открыть магазин для «${app.displayName}»", e.message)
        }
    }

    private fun chooseOne(matches: List<ScoredApp>): ScoredApp? {
        if (matches.isEmpty()) return null
        val top = matches.first()
        val second = matches.getOrNull(1)
        return if (second == null || top.score - second.score >= 20 || top.score >= 95) {
            top
        } else {
            null
        }
    }

    private fun ambiguityOrNotFound(query: String, matches: List<ScoredApp>): SkillResult {
        if (matches.isEmpty()) {
            return SkillResult.Error(
                "Приложение «$query» не найдено.",
                "Уточните название или проверьте, установлено ли оно."
            )
        }
        val top = matches.take(6)
        val names = top.joinToString("; ") {
            "${it.app.displayName} (${it.app.packageName})"
        }
        return SkillResult.Error(
            "Найдено несколько приложений: $names.",
            "Уточните название или укажите package_name."
        )
    }

    private suspend fun extractAppNameWithAI(query: String): String {
        val ai = aiRepository ?: return query
        return try {
            val response = ai.sendMessage(
                messages = listOf(
                    Message.createUserMessage(
                        chatId = "app_launch_skill",
                        content = """
                            Extract the Android app name from the user request. Return ONLY the app name.
                            The request may be in any language; resolve descriptions like "take a photo" to the app that performs it.
                            Examples:
                            "запусти калькулятор" -> Калькулятор
                            "take a photo" -> Camera
                            "open settings" -> Settings
                            "напиши заметку" -> Notes
                            Request: "$query"
                            App name:
                        """.trimIndent()
                    )
                ),
                systemPrompt = "Return only an app name.",
                memoryContext = ""
            )
            response.getOrNull()?.text?.trim()?.takeIf { it.isNotBlank() && it.length < 80 } ?: query
        } catch (e: Exception) {
            println("⚠️ AppLaunchSkill: AI не сработал: ${e.message}")
            query
        }
    }
}
