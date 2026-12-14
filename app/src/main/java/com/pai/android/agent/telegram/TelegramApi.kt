package com.pai.android.agent.telegram

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Минимальный Telegram Bot API клиент на HttpURLConnection.
 *
 * Токен не логируется и не попадает в исключения: сообщения об ошибках
 * содержат только код/описание ответа Telegram.
 */
@Singleton
class TelegramApi @Inject constructor() {

    data class BotInfo(val id: Long, val username: String)

    data class Update(
        val updateId: Long,
        val chatId: Long,
        val text: String,
        val voiceFileId: String?,
        val fromName: String,
        val isGroup: Boolean
    )

    suspend fun getMe(token: String): Result<BotInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val root = request("$BASE/bot$token/getMe", timeoutMs = 20_000) ?: error("empty response")
            if (!root.optBoolean("ok")) error(root.optString("description", "Telegram error"))
            val result = root.getJSONObject("result")
            BotInfo(result.optLong("id"), result.optString("username"))
        }
    }

    suspend fun getUpdates(
        token: String,
        offset: Long,
        timeoutSeconds: Int = 25
    ): Result<List<Update>> = withContext(Dispatchers.IO) {
        runCatching {
            val allowed = URLEncoder.encode("[\"message\"]", "UTF-8")
            val root = request(
                "$BASE/bot$token/getUpdates?offset=$offset&timeout=$timeoutSeconds" +
                    "&allowed_updates=$allowed",
                timeoutMs = (timeoutSeconds + 15) * 1000
            ) ?: error("empty response")
            if (!root.optBoolean("ok")) error(root.optString("description", "Telegram error"))
            val array = root.optJSONArray("result") ?: return@runCatching emptyList()
            val updates = mutableListOf<Update>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val message = item.optJSONObject("message") ?: continue
                val chat = message.optJSONObject("chat") ?: continue
                val text = message.optString("text").trim()
                val voice = message.optJSONObject("voice")?.optString("file_id")
                    ?: message.optJSONObject("audio")?.optString("file_id")
                if (text.isBlank() && voice.isNullOrBlank()) continue
                val from = message.optJSONObject("from")
                updates += Update(
                    updateId = item.optLong("update_id"),
                    chatId = chat.optLong("id"),
                    text = text,
                    voiceFileId = voice?.takeIf { it.isNotBlank() },
                    fromName = from?.optString("first_name").orEmpty(),
                    isGroup = chat.optString("type") in setOf("group", "supergroup")
                )
            }
            updates
        }
    }

    suspend fun sendMessage(
        token: String,
        chatId: Long,
        text: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = "chat_id=$chatId&disable_web_page_preview=true&text=" +
                URLEncoder.encode(text, "UTF-8")
            val root = request(
                "$BASE/bot$token/sendMessage",
                timeoutMs = 20_000,
                method = "POST",
                body = body
            ) ?: error("empty response")
            if (!root.optBoolean("ok")) error(root.optString("description", "Telegram error"))
        }
    }

    suspend fun downloadFile(
        token: String,
        fileId: String,
        target: File
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val root = request(
                "$BASE/bot$token/getFile?file_id=" + URLEncoder.encode(fileId, "UTF-8"),
                timeoutMs = 30_000
            ) ?: error("empty response")
            if (!root.optBoolean("ok")) error(root.optString("description", "Telegram error"))
            val path = root.getJSONObject("result").optString("file_path")
            if (path.isBlank()) error("Telegram did not return file_path")
            val connection = (URL("$BASE_FILE/bot$token/$path").openConnection()
                as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
            }
            try {
                if (connection.responseCode !in 200..299) {
                    error("File download HTTP ${connection.responseCode}")
                }
                target.parentFile?.mkdirs()
                connection.inputStream.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            } finally {
                connection.disconnect()
            }
            target
        }
    }

    private fun request(
        url: String,
        timeoutMs: Int,
        method: String = "GET",
        body: String? = null
    ): JSONObject? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = timeoutMs
        }
        try {
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty(
                    "Content-Type",
                    "application/x-www-form-urlencoded"
                )
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val stream = if (connection.responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (raw.isBlank()) return null
            return JSONObject(raw)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val BASE = "https://api.telegram.org"
        private const val BASE_FILE = "https://api.telegram.org/file"
    }
}
