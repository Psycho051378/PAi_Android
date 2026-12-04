package com.pai.android.agent.skills

import android.content.Context
import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.help.AppHelpCatalog
import com.pai.android.agent.tools.LocaleManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Встроенная справка по приложению.
 *
 * Навык отвечает по единой базе [AppHelpCatalog], а не по памяти LLM:
 * так пути меню, scopes и ограничения не расходятся с реальным UI.
 */
@Singleton
class AppHelpSkill @Inject constructor(
    @ApplicationContext private val context: Context
) : Skill {

    override val name: String = "app_help"

    override val description: String =
        "Встроенная справка PAI: как настроить Yandex Smart Home, где взять токен Xiaomi, " +
            "провайдеры, память, планировщик, разрешения, Дом, роутер, голос и диагностика. " +
            "Используй для любых вопросов «как настроить…», «где взять…», «что ты умеешь»."

    override fun getToolSchema(): String = """
{
  "type": "object",
  "properties": {
    "command": {
      "type": "string",
      "enum": ["help_search", "help_article", "help_list"],
      "description": "help_search — найти инструкцию по запросу; help_article — открыть статью по id; help_list — показать все темы."
    },
    "query": {
      "type": "string",
      "description": "Исходный вопрос пользователя целиком. Не переводи и не сокращай."
    },
    "topic": {
      "type": "string",
      "description": "id статьи для help_article: quick_start, capabilities, yandex, xiaomi, home_screen, router, home_assistant, ai_providers, memory, scheduler, proactive, permissions, voice, skills, appearance, troubleshooting, security"
    }
  },
  "required": ["command"]
}
""".trimIndent()

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        val command = params["command"] as? String
        if (command != null && command in COMMANDS) return true
        return AppHelpCatalog.looksLikeHelpQuery(query)
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = (params["command"] as? String)?.lowercase().orEmpty()
        val query = listOf("query", "q", "text")
            .firstNotNullOfOrNull { key ->
                params[key]?.toString()?.trim()?.takeIf { it.isNotBlank() }
            }
            .orEmpty()
        val topic = (params["topic"] as? String)?.trim().orEmpty()
        val lang = detectLanguage(query)

        return when (command) {
            "help_list", "help_topics", "list" -> {
                SkillResult.Success(AppHelpCatalog.listText(lang), responseType = ResponseType.RICH_TEXT)
            }
            "help_article", "article", "help_get" -> {
                val article = AppHelpCatalog.byId(topic)
                    ?: AppHelpCatalog.search(topic.ifBlank { query }, lang, limit = 1).firstOrNull()
                if (article == null) {
                    SkillResult.Success(
                        AppHelpCatalog.notFoundText(topic.ifBlank { query }, lang),
                        responseType = ResponseType.RICH_TEXT
                    )
                } else {
                    SkillResult.Success(
                        AppHelpCatalog.format(article, lang),
                        data = mapOf("topic" to article.id, "route" to (article.route ?: "")),
                        responseType = ResponseType.RICH_TEXT
                    )
                }
            }
            else -> {
                // help_search и пустая команда — основной путь.
                if (query.isBlank() && topic.isBlank()) {
                    return SkillResult.Success(
                        AppHelpCatalog.listText(lang),
                        responseType = ResponseType.RICH_TEXT
                    )
                }
                val matches = AppHelpCatalog.search(
                    query = query.ifBlank { topic },
                    lang = lang,
                    limit = 2
                )
                if (matches.isEmpty()) {
                    SkillResult.Success(
                        AppHelpCatalog.notFoundText(query.ifBlank { topic }, lang),
                        responseType = ResponseType.RICH_TEXT
                    )
                } else {
                    SkillResult.Success(
                        matches.joinToString("\n\n---\n\n") {
                            AppHelpCatalog.format(it, lang)
                        },
                        data = mapOf("topics" to matches.joinToString(",") { it.id }),
                        responseType = ResponseType.RICH_TEXT
                    )
                }
            }
        }
    }

    /**
     * Язык ответа: сначала по тексту вопроса, затем по настройке приложения.
     */
    private fun detectLanguage(query: String): String {
        if (query.any { it in 'А'..'я' || it == 'ё' || it == 'Ё' }) return "ru"
        if (query.any { it.isLetter() }) return "en"
        return runCatching { LocaleManager(context).getCurrentLang() }.getOrDefault("ru")
    }

    private companion object {
        val COMMANDS = setOf(
            "help_search", "help_article", "help_list", "help_topics", "help_get"
        )
    }
}
