package com.pai.android.agent.skills.home.device

/**
 * Разобранная команда управления устройством.
 */
data class ControlIntent(
    val action: String,        // "turn_on", "turn_off", "set_brightness", "set_color_temp", "set_rgb"
    val targetType: String?,   // "LIGHT", "VACUUM", null = любое manageable устройство
    val targetName: String?,   // конкретное имя устройства или null
    val targetRoom: String? = null, // «в коридоре», «на кухне»; нормализуется при фильтрации
    val params: Map<String, Any> = emptyMap()  // доп. параметры
)

/**
 * Парсит текстовую команду в ControlIntent.
 * Поддерживает русский и английский.
 */
object ControlIntentParser {

    /**
     * Разобрать запрос пользователя в ControlIntent.
     * Если распознать не удалось — возвращает null.
     */
    fun parse(query: String): ControlIntent? {
        val lower = query.lowercase().trim()

        // Определяем действие
        val action = detectAction(lower) ?: return null

        // Определяем тип устройства
        val targetType = detectTargetType(lower)

        // Определяем имя устройства (если указано)
        val targetName = detectTargetName(lower)

        // Определяем комнату (если указана): «в коридоре», «на кухне».
        val targetRoom = detectTargetRoom(lower)

        // Определяем параметры (яркость, температура и т.д.)
        val params = detectParams(lower)

        return ControlIntent(
            action = action,
            targetType = targetType,
            targetName = targetName,
            targetRoom = targetRoom,
            params = params
        )
    }

    private fun detectAction(query: String): String? {
        // Целевая температура: «поставь 22 градуса», «temperature 23»
        val temperatureNumber = Regex(
            "(?:температур\\w*|temperature)[^0-9-]{0,12}(-?\\d{1,2})",
            RegexOption.IGNORE_CASE
        ).find(query)
        if (temperatureNumber != null) return "set_temperature"

        // Влажность увлажнителя: «поставь влажность 50%» / «humidity 50»
        val humidityNumber = Regex(
            "(?:влажност\\w*|humidity)[^0-9]{0,15}(\\d{1,3})",
            RegexOption.IGNORE_CASE
        ).find(query)
        if (humidityNumber != null) return "set_humidity"

        if (query.contains("влажност") || query.contains("humidity")) {
            return if (query.contains("какая") || query.contains("какой") ||
                query.contains("сколько") || query.contains("уровень") ||
                query.contains("what") || query.contains("check")
            ) {
                "get_status"
            } else {
                "set_humidity"
            }
        }

        // Режим увлажнителя/устройства: «режим ночь», «mode auto»
        val modeWords = listOf(
            "авто", "ноч", "избран", "тих", "сон", "комфорт",
            "auto", "sleep", "night", "favorite", "low", "medium", "high", "turbo"
        )
        if (query.contains("режим") || query.contains("mode")) {
            if (modeWords.any { query.contains(it) }) return "set_mode"
            if (query.contains("какой") || query.contains("какая") || query.contains("what")) {
                return "get_status"
            }
        }

        // «увлажнитель на 40%» без слова «влажность»
        if ((query.contains("увлажнитель") || query.contains("humidifier")) &&
            query.contains("%")
        ) {
            return "set_humidity"
        }

        // Yandex-сценарии и громкость
        if (query.contains("сценари") || query.contains("scenario")) return "run_scenario"
        if (query.contains("громкость") || query.contains("volume")) return "set_volume"
        if (query.contains("без звука") || query.contains("mute") ||
            query.contains("звук") || query.contains("пауза") || query.contains("pause")
        ) {
            return "toggle"
        }

        return when {
            // Charge / return to base
            query.contains("на зарядк") || query.contains("на базу") ||
            query.contains("заряжайс") || query.contains("зарядить") ||
            query.contains("заряди") || query.contains("заряжа") ||
            query.contains("charge") || query.contains("return to base") ||
            query.contains("go home") || query.contains("dock") ->
                "charge"

            // Get status
            query.contains("статус") || query.contains("сколько заряда") ||
            (query.contains("что с") && query.contains("пылесос")) ||
            query.contains("проверь") || query.contains("status") ||
            query.contains("battery") || query.contains("check") ->
                "get_status"

            // Turn on
            query.contains("включи") || query.contains("включить") ||
            query.startsWith("turn on") || query.startsWith("on") ->
                "turn_on"

            // Turn off
            query.contains("выключи") || query.contains("выключить") ||
            query.startsWith("turn off") || query.contains("switch off") ||
            query.startsWith("off") ->
                "turn_off"

            // Brightness
            query.contains("яркость") || query.contains("ярче") ||
            query.contains("тусклее") || query.contains("%") ||
            query.contains("brightness") || query.contains("dim") ||
            query.contains("percent") ->
                "set_brightness"

            // Color temperature
            query.contains("теплее") || query.contains("холоднее") ||
            query.contains("цветовая температура") ||
            query.contains("тёплый свет") || query.contains("теплый свет") ||
            query.contains("холодный свет") ||
            query.contains("color temp") || query.contains("warmer") ||
            query.contains("cooler") || query.contains("warm light") ||
            query.contains("cold light") ->
                "set_color_temp"

            // RGB
            query.contains("цвет") || query.contains("color") ||
            query.contains("красный") || query.contains("синий") ||
            query.contains("зеленый") || query.contains("жёлтый") ||
            query.contains("set color") || query.contains("rgb") ->
                "set_rgb"

            else -> null
        }
    }

    private fun detectTargetType(query: String): String? {
        return when {
            query.contains("свет") || query.contains("ламп") || query.contains("люстр") ||
            query.contains("light") || query.contains("lamp") || query.contains("bulb") ->
                "LIGHT"

            query.contains("пылесос") || query.contains("vacuum") || query.contains("roborock") ->
                "VACUUM"

            query.contains("увлажнитель") || query.contains("humidifier") ||
            query.contains("влажност") || query.contains("humidity") ||
            ((query.contains("режим") || query.contains("mode")) &&
                (query.contains("ноч") || query.contains("сон") ||
                    query.contains("sleep") || query.contains("night"))) ->
                "HUMIDIFIER"

            query.contains("колонк") || query.contains("speaker") || query.contains("яндекс") ||
            query.contains("алиса") || query.contains("alice") || query.contains("yandex") ->
                "SPEAKER"

            query.contains("телевизор") || query.contains("tv") || query.contains("chromecast") ->
                "TV"

            query.contains("роутер") || query.contains("router") ->
                "ROUTER"

            query.contains("компьютер") || query.contains("computer") || query.contains("pc") ||
            query.contains("ноутбук") ->
                "COMPUTER"

            else -> null // любой manageable device
        }
    }

    private fun detectTargetName(query: String): String? {
        // «запусти сценарий Утро» → имя сценария
        Regex("(?:сценари[йя]|scenario)\\s+(.+)", RegexOption.IGNORE_CASE)
            .find(query)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.trim('"', '\'')
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        // Ищем "лампу 2" → "Lamp 2"
        val patterns = listOf(
            Regex("ламп[уаы]?\\s+(\\d+)", RegexOption.IGNORE_CASE),
            Regex("lamp\\s+(\\d+)", RegexOption.IGNORE_CASE),
            Regex("лампа\\s+(\\S+)", RegexOption.IGNORE_CASE),
            Regex("lamp\\s+(\\S+)", RegexOption.IGNORE_CASE),
            Regex("устройств[оа]\\s+(\\S+)", RegexOption.IGNORE_CASE),
            Regex("device\\s+(\\S+)", RegexOption.IGNORE_CASE)
        )

        for (pattern in patterns) {
            val match = pattern.find(query)
            if (match != null) {
                val num = match.groupValues[1]
                // Если число — конструируем имя "Lamp N"
                val digit = num.toIntOrNull()
                if (digit != null) {
                    // Определяем префикс по типу
                    val baseName = when {
                        query.contains("ламп") || query.contains("свет") ||
                        query.contains("lamp") || query.contains("light") -> "Lamp"
                        else -> "Device"
                    }
                    return "$baseName $digit"
                }
                return num
            }
        }

        return null
    }

    private val ROOM_PATTERN = Regex(
        "\\b(?:в|во|на)\\s+([а-яёa-z][а-яёa-z-]{1,30})",
        RegexOption.IGNORE_CASE
    )

    private val NON_ROOM_WORDS = setOf(
        "включи", "выключи", "свет", "лампу", "лампы", "ламп", "дом", "дома",
        "улице", "сейчас", "минуту", "минуты", "час", "часа", "течение",
        "общем", "целом", "конце", "начале", "этом", "этой", "моей", "своей",
        "свете", "столе", "стену", "стене", "потолок", "пол"
    )

    /**
     * «включи свет в коридоре» → «коридоре».
     * Если комната не указана — null, чтобы не сужать выбор устройств.
     */
    private fun detectTargetRoom(query: String): String? {
        for (match in ROOM_PATTERN.findAll(query)) {
            val value = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (value.isBlank()) continue
            if (value.lowercase() in NON_ROOM_WORDS) continue
            return value
        }
        return null
    }

    private fun detectParams(query: String): Map<String, Any> {
        val params = mutableMapOf<String, Any>()

        // Целевая температура
        Regex(
            "(?:температур\\w*|temperature)[^0-9-]{0,12}(-?\\d{1,2})",
            RegexOption.IGNORE_CASE
        ).find(query)?.groupValues?.get(1)?.toIntOrNull()?.let {
            params["level"] = it
        }

        // Целевая влажность: «влажность 50», «humidity 50»
        val humidityPattern = Regex(
            "(?:влажност\\w*|humidity)[^0-9]{0,15}(\\d{1,3})",
            RegexOption.IGNORE_CASE
        )
        humidityPattern.find(query)?.groupValues?.get(1)?.toIntOrNull()?.let {
            params["level"] = it.coerceIn(0, 100)
        }

        // «увлажнитель на 40%» — процент относится к влажности, не к яркости
        if (!params.containsKey("level") &&
            (query.contains("увлажнитель") || query.contains("humidifier"))
        ) {
            Regex("(\\d{1,3})\\s*%").find(query)
                ?.groupValues?.get(1)?.toIntOrNull()
                ?.let { params["level"] = it.coerceIn(0, 100) }
        }

        // Режим: «режим ночь», «mode auto»
        val modeMatch = Regex(
            "(?:режим|mode)\\s*[:=]?\\s*(?:(?:to|на|в)\\s+)?([\\wа-яё-]+)",
            RegexOption.IGNORE_CASE
        ).find(query)
        modeMatch?.groupValues?.get(1)?.lowercase()?.let { raw ->
            params["mode"] = when {
                raw.startsWith("ноч") || raw.startsWith("сон") ||
                    raw.contains("sleep") || raw.contains("night") -> "sleep"
                raw.contains("избран") || raw.contains("favor") ||
                    raw.contains("комфорт") -> "favorite"
                raw.contains("авто") || raw.contains("auto") -> "auto"
                else -> raw
            }
        }

        // Громкость
        Regex("(?:громкость|volume)\\s*(\\d{1,3})", RegexOption.IGNORE_CASE)
            .find(query)
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()
            ?.let { params["level"] = it.coerceIn(0, 100) }

        // Mute / пауза
        when {
            query.contains("без звука") || query.contains("mute") || query.contains("звук") -> {
                params["instance"] = "mute"
                params["value"] = !query.contains("включи") || query.contains("выключи")
            }
            query.contains("пауза") || query.contains("pause") -> {
                params["instance"] = "pause"
                params["value"] = true
            }
        }

        // Цветовая температура: «теплее» / «холоднее» / «тёплый свет»
        when {
            query.contains("тёплый свет") || query.contains("теплый свет") ||
                query.contains("warm light") -> params["temp"] = 2700
            query.contains("холодный свет") || query.contains("cold light") -> params["temp"] = 6500
            query.contains("теплее") || query.contains("warmer") -> params["temp"] = 3000
            query.contains("холоднее") || query.contains("cooler") -> params["temp"] = 5500
        }

        // Яркость: "50%" или "яркость 50" или "уровень 75"
        val brightnessPattern = Regex("(?:яркость|уровень|brightness|dim|percent)\\s*(?:в\\s*)?(\\d+)%?", RegexOption.IGNORE_CASE)
        val match = brightnessPattern.find(query)
        if (match != null) {
            val level = match.groupValues[1].toIntOrNull()
            if (level != null) params["level"] = level.coerceIn(0, 100)
        }

        // Процент в конце: "включи на 50%"
        if (!params.containsKey("level")) {
            val percentPattern = Regex("на\\s+(\\d+)\\s*%", RegexOption.IGNORE_CASE)
            val pMatch = percentPattern.find(query)
            if (pMatch != null) {
                val level = pMatch.groupValues[1].toIntOrNull()
                if (level != null) params["level"] = level.coerceIn(0, 100)
            }
        }

        // Число без единиц как яркость (если в контексте управления светом)
        if (!params.containsKey("level") && (query.contains("свет") || query.contains("lamp") || query.contains("light"))) {
            val numPattern = Regex("(\\d+)")
            val nums = numPattern.findAll(query).map { it.groupValues[1].toIntOrNull() }.filterNotNull().toList()
            val brightness = nums.firstOrNull { it in 1..100 }
            if (brightness != null) params["level"] = brightness
        }

        return params
    }
}
