package com.pai.android.agent.skills.home

import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Семантический выбор действия Home Network.
 *
 * Нужен только для старых вызовов, где пришёл текст без типизированной
 * команды. Основной путь планировщика передаёт home_scan/home_status/
 * home_control напрямую, поэтому здесь нет списков фраз и язык запроса
 * не важен — решение принимает модель.
 */
@Singleton
class HomeRequestResolver @Inject constructor(
    private val aiRepository: AiRepository
) {

    enum class Command(val wire: String) {
        SCAN("home_scan"),
        STATUS("home_status"),
        CONTROL("home_control")
    }

    private val cache = ConcurrentHashMap<String, Command>()

    suspend fun resolve(query: String): Command? {
        val key = query.trim().lowercase(Locale.ROOT)
        if (key.isBlank()) return null
        cache[key]?.let { return it }

        val prompt = """
            You route a user's request to the local network / smart-home tool.
            Choose exactly one action by meaning, in any language:
            - home_scan: discover devices on the local Wi-Fi/LAN (scan the network, find unknown devices, what is connected).
            - home_status: show devices that are already saved, or the last scan status.
            - home_control: operate or query one concrete home device (light, vacuum, socket, brightness, color, status).

            Examples:
            "просканируй сеть" -> home_scan
            "what devices are on my Wi-Fi?" -> home_scan
            "zeige die gespeicherten Geräte" -> home_status
            "apaga la luz de la cocina" -> home_control
            "扫地机器人回充" -> home_control

            Return ONLY JSON: {"command":"home_scan|home_status|home_control"}
            Request: "$query"
        """.trimIndent()

        val result = runCatching {
            aiRepository.sendMessage(
                messages = listOf(Message.createUserMessage("home_intent", prompt)),
                systemPrompt = "Return only valid JSON.",
                memoryContext = ""
            )
        }.getOrNull()?.getOrNull() ?: return null

        val command = parse(result.text) ?: return null
        if (cache.size > 256) cache.clear()
        cache[key] = command
        return command
    }

    companion object {
        fun parse(text: String): Command? {
            val raw = Regex("\"command\"\\s*:\\s*\"([^\"]+)\"")
                .find(text)
                ?.groupValues
                ?.getOrNull(1)
                ?: return null
            return when (raw.lowercase(Locale.ROOT)) {
                "home_scan", "scan" -> Command.SCAN
                "home_status", "status", "list" -> Command.STATUS
                "home_control", "control" -> Command.CONTROL
                else -> null
            }
        }
    }
}
