package com.pai.android.agent.skills.home.mqtt

/**
 * Чистые преобразования MQTT-команд: нормализация хоста и payload.
 * Вынесены из контроллера/стора, чтобы покрывать тестами без Android.
 */
object MqttCommandCodec {

    const val DEFAULT_BRIGHTNESS_PAYLOAD = """{"brightness":{value}}"""

    /**
     * Убирает схему, путь и порт из пользовательского ввода.
     * Порт задаётся отдельным полем, иначе получилось бы `host:1883:1883`.
     */
    fun normalizeHost(raw: String): String {
        val authority = raw.trim()
            .removePrefix("tcp://")
            .removePrefix("ssl://")
            .substringBefore('/')
            .trim()
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            return if (close > 0) authority.substring(0, close + 1) else authority
        }
        val colon = authority.lastIndexOf(':')
        return if (colon > 0 && authority.indexOf(':') == colon &&
            authority.substring(colon + 1).toIntOrNull() != null
        ) {
            authority.substring(0, colon)
        } else {
            authority
        }
    }

    /**
     * Подставляет яркость в шаблон. `{value}` заменяется на 0–100,
     * пустой шаблон даёт `{"brightness":N}`.
     */
    fun brightnessPayload(template: String, level: Int): String {
        val source = template.ifBlank { DEFAULT_BRIGHTNESS_PAYLOAD }
        return source.replace("{value}", level.coerceIn(0, 100).toString())
    }
}
