package com.pai.android.agent.skills.home.device

import com.pai.android.agent.skills.home.identity.DeviceState
import com.pai.android.agent.skills.home.net.LanNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Контроллер для ламп Yeelight (Protocol.YEELIGHT).
 *
 * Протокол Yeelight (JSON-RPC over TCP):
 * - Порт: 55443
 * - Команды: JSON-RPC через TCP-сокет
 * - Формат: {"id":1,"method":"set_power","params":["on","smooth",500]}
 * - Ответ:  {"id":1,"result":["ok"]}
 *
 * Все методы thread-safe (каждый вызов создаёт свой сокет).
 * Yeelight поддерживает до 4 одновременных соединений — этого достаточно.
 */
@Singleton
class YeelightController @Inject constructor(
    private val lanNetwork: LanNetwork
) : StatefulController {

    override val protocol: String = "YEELIGHT"

    companion object {
        private const val DEFAULT_PORT = 55443
        private const val TIMEOUT_MS = 3000
        private const val EFFECT_SMOOTH = "smooth"
        private const val EFFECT_SUDDEN = "sudden"
        private const val DURATION_MS = 500
    }

    /** Счётчик ID для JSON-RCP запросов (потокобезопасный). */
    private var requestId = 0

    /**
     * Yeelight разрешает всего несколько одновременных TCP-подключений.
     * Сериализуем команды к одной лампе, чтобы не получать
     * «client quota exceeded» при параллельном status+control.
     */
    private val deviceLocks = ConcurrentHashMap<String, Mutex>()

    private fun lockFor(ip: String): Mutex =
        deviceLocks.getOrPut(ip) { Mutex() }

    override suspend fun turnOn(ip: String, port: Int): ControlResult {
        return sendCommand(ip, port, "set_power", listOf("on", EFFECT_SMOOTH, DURATION_MS))
    }

    override suspend fun turnOff(ip: String, port: Int): ControlResult {
        return sendCommand(ip, port, "set_power", listOf("off", EFFECT_SMOOTH, DURATION_MS))
    }

    override suspend fun setBrightness(ip: String, port: Int, level: Int): ControlResult {
        val clamped = level.coerceIn(1, 100)
        return sendCommand(ip, port, "set_bright", listOf(clamped, EFFECT_SMOOTH, DURATION_MS))
    }

    override suspend fun setColorTemp(ip: String, port: Int, temp: Int): ControlResult {
        // Yeelight: 1700..6500K
        val clamped = temp.coerceIn(1700, 6500)
        return sendCommand(ip, port, "set_ct_abx", listOf(clamped, EFFECT_SMOOTH, DURATION_MS))
    }

    override suspend fun setRGB(ip: String, port: Int, r: Int, g: Int, b: Int): ControlResult {
        val rgb = ((r.coerceIn(0, 255) shl 16) or
                (g.coerceIn(0, 255) shl 8) or
                b.coerceIn(0, 255))
        return sendCommand(ip, port, "set_rgb", listOf(rgb, EFFECT_SMOOTH, DURATION_MS))
    }

    override suspend fun ping(ip: String, port: Int): Boolean {
        return try {
            val result = sendCommand(ip, port, "get_prop", listOf("power"))
            result.success
        } catch (e: Exception) {
            false
        }
    }

    override suspend fun customCommand(ip: String, port: Int, command: String, params: Map<String, Any>): ControlResult {
        val jsonParams = params.map { (_, v) ->
            if (v is String) "\"$v\"" else v.toString()
        }
        return sendCommand(ip, port, command, jsonParams)
    }

    /**
     * Отправить JSON-RPC команду по TCP и получить подтверждение.
     *
     * Раньше первая строка ответа (часто unsolicited `props`-уведомление)
     * принималась за успех. Теперь ждём строку с нашим `id` и результатом.
     */
    private suspend fun sendCommand(
        ip: String,
        port: Int,
        method: String,
        params: List<Any>
    ): ControlResult = withContext(Dispatchers.IO) {
        lockFor(ip).withLock {
            var result = sendCommandOnce(ip, port, method, params)
            if (!result.success && result.error?.contains("quota", ignoreCase = true) == true) {
                // Yeelight иногда отдаёт квоту при параллельных подключениях.
                delay(400)
                result = sendCommandOnce(ip, port, method, params)
            }
            result
        }
    }

    private fun sendCommandOnce(
        ip: String,
        port: Int,
        method: String,
        params: List<Any>
    ): ControlResult {
        val effectivePort = if (port > 0) port else DEFAULT_PORT
        val id = synchronized(this) { ++requestId }

        val jsonParams = params.joinToString(",") { param ->
            when (param) {
                is String -> "\"$param\""
                is Int -> param.toString()
                is Boolean -> param.toString()
                else -> "\"$param\""
            }
        }
        val payload = """{"id":$id,"method":"$method","params":[$jsonParams]}"""
        val request = "$payload\r\n"

        var socket: Socket? = null
        return try {
            socket = Socket()
            lanNetwork.bind(socket)
            socket.connect(InetSocketAddress(ip, effectivePort), TIMEOUT_MS)
            socket.soTimeout = TIMEOUT_MS

            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            writer.write(request)
            writer.flush()

            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            var response: JSONObject? = null
            while (System.currentTimeMillis() < deadline) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                // `props`-уведомление приходит без id и не является ответом.
                if (!obj.has("id") && obj.has("method")) continue
                val responseId = if (obj.has("id")) obj.optInt("id", id) else id
                if (responseId != id) continue
                response = obj
                break
            }

            when {
                response == null -> ControlResult(
                    success = false,
                    error = "Нет подтверждения команды (таймаут ${TIMEOUT_MS}мс)"
                )
                response.has("result") -> ControlResult(success = true, message = "✅ OK")
                response.has("error") -> {
                    val msg = response.optJSONObject("error")
                        ?.optString("message")
                        ?.takeIf { it.isNotBlank() }
                        ?: extractErrorMessage(response.toString())
                    val friendly = if (msg.contains("quota", ignoreCase = true)) {
                        "Yeelight: исчерпан лимит подключений. Повтори позже или включи LAN Control в приложении лампы."
                    } else {
                        "Устройство вернуло ошибку: $msg"
                    }
                    ControlResult(success = false, error = friendly)
                }
                else -> ControlResult(
                    success = false,
                    error = "Неожиданный ответ Yeelight: ${response.toString().take(100)}"
                )
            }
        } catch (e: java.net.SocketTimeoutException) {
            ControlResult(success = false, error = "Таймаут — устройство не ответило за ${TIMEOUT_MS}мс")
        } catch (e: java.net.ConnectException) {
            ControlResult(success = false, error = "Не удалось подключиться к ${ip}:${effectivePort}")
        } catch (e: Exception) {
            ControlResult(success = false, error = e.message ?: "Неизвестная ошибка")
        } finally {
            try { socket?.close() } catch (_: Exception) { }
        }
    }

    /**
     * Извлечь сообщение ошибки из JSON-RPC ответа:
     * {"id":1,"error":{"code":-1,"message":"msg"}}
     */
    private fun extractErrorMessage(response: String): String {
        val msgRegex = """"message"\s*:\s*"([^"]+)"""".toRegex()
        return msgRegex.find(response)?.groupValues?.getOrNull(1) ?: "неизвестная ошибка"
    }

    // ================== Чтение состояния (StatefulController) ==================

    /**
     * get_prop отдаёт состояние и заодно имя/модель устройства.
     * Порядок значений в ответе = порядок в запросе.
     */
    override suspend fun readState(ip: String, port: Int): DeviceState? = withContext(Dispatchers.IO) {
        val array = readProps(ip, port) ?: return@withContext null
        fun value(index: Int): String? =
            if (index < array.length()) array.optString(index, null)?.takeIf { it.isNotBlank() } else null

        val rgbInt = value(3)?.toIntOrNull()
        DeviceState(
            power = value(0)?.equals("on", ignoreCase = true),
            brightness = value(1)?.toIntOrNull(),
            colorTempKelvin = value(2)?.toIntOrNull()?.takeIf { it in 1000..10000 },
            rgb = if (rgbInt != null && rgbInt > 0) {
                Triple((rgbInt shr 16) and 0xFF, (rgbInt shr 8) and 0xFF, rgbInt and 0xFF)
            } else null
        )
    }

    private suspend fun readProps(ip: String, port: Int): JSONArray? =
        withContext(Dispatchers.IO) {
            lockFor(ip).withLock {
                val effectivePort = if (port > 0) port else DEFAULT_PORT
                val id = synchronized(this@YeelightController) { ++requestId }
                val payload =
                    """{"id":$id,"method":"get_prop","params":["power","bright","ct","rgb","name","model"]}"""
                var socket: Socket? = null
                try {
                    socket = Socket()
                    lanNetwork.bind(socket)
                    socket.connect(InetSocketAddress(ip, effectivePort), TIMEOUT_MS)
                    socket.soTimeout = TIMEOUT_MS

                    val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
                    writer.write("$payload\r\n")
                    writer.flush()

                    val reader = BufferedReader(
                        InputStreamReader(socket.getInputStream(), Charsets.UTF_8)
                    )
                    val deadline = System.currentTimeMillis() + TIMEOUT_MS
                    while (System.currentTimeMillis() < deadline) {
                        val line = reader.readLine() ?: break
                        if (line.isBlank()) continue
                        val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                        if (!obj.has("id") && obj.has("method")) continue
                        val responseId = if (obj.has("id")) obj.optInt("id", id) else id
                        if (responseId != id) continue
                        return@withLock obj.optJSONArray("result")
                    }
                    null
                } catch (e: Exception) {
                    null
                } finally {
                    try { socket?.close() } catch (_: Exception) { }
                }
            }
        }
}
