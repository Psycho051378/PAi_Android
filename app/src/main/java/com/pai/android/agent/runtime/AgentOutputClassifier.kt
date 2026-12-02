package com.pai.android.agent.runtime

import com.pai.android.agent.AgentAnswerQuality
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Семантическая проверка «это готовый текст или исходник».
 *
 * Быстрый детерминированный признак используется как pre-filter. Если он
 * не даёт ответа, а текст длинный/похож на код, спрашиваем модель одним
 * коротким запросом. Это дороже regex, но не зависит от формулировок.
 */
@Singleton
class AgentOutputClassifier @Inject constructor(
    private val gateway: HybridModelGateway
) {

    suspend fun isCode(
        userQuery: String,
        answer: String,
        forceSemantic: Boolean = false
    ): Boolean {
        if (answer.isBlank()) return false
        // Явный код не трактуем семантикой: это опаснее, чем пропустить.
        if (AgentAnswerQuality.looksLikeCodeAnswer(answer)) return true

        val needsSemantic = forceSemantic || looksAmbiguous(answer)
        if (!needsSemantic) return false

        val prompt = buildString {
            appendLine("Запрос пользователя:")
            appendLine(userQuery.take(800))
            appendLine()
            appendLine("Ответ агента:")
            appendLine(answer.take(3000))
            appendLine()
            appendLine(
                "Это готовый текстовый ответ пользователю или исходный код/скрипт? " +
                    "Небольшой пример кода внутри объяснения считается TEXT. " +
                    "Если основное содержание — программа, скрипт или HTML — CODE."
            )
        }
        val system = "Ты классификатор ответов. Ответь ровно одним словом: TEXT или CODE."

        val cloud = gateway.runCloud(prompt, system, maxTokens = 8)
        classify(cloud.getOrNull())?.let { return it }

        if (gateway.localAvailable()) {
            val local = gateway.runLocal(prompt, system, maxTokens = 8)
            classify(local.getOrNull())?.let { return it }
        }
        // Модель-классификатор недоступна: не блокируем корректный текст,
        // но явный код уже отсечён выше.
        return false
    }

    private fun looksAmbiguous(answer: String): Boolean {
        if (answer.length >= 500) return true
        val lower = answer.lowercase()
        val signals = listOf(
            "```", "pathlib", "write_text", "def ", "class ", "import ",
            "function ", "console.log", "<html", "<script", "print("
        )
        return signals.any { lower.contains(it) }
    }

    private fun classify(raw: String?): Boolean? {
        val text = raw?.trim()?.uppercase().orEmpty()
        if (text.isBlank()) return null
        if (text == "CODE") return true
        if (text == "TEXT") return false
        if (text.contains("CODE")) return true
        if (text.contains("TEXT")) return false
        return null
    }
}
