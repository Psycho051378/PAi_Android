package com.pai.android.agent.runtime

/**
 * Детерминированное распознавание follow-up «сделай транскрипцию этой записи».
 *
 * Планировщик-модель иногда читает «транскрипцию» как «включи микрофон» и
 * запускает transcribe вместо обработки уже сохранённого файла. Если в
 * контексте есть аудиофайл из предыдущего шага, а запрос явно указывает на
 * него, собираем план без участия модели.
 */
object TranscribeIntent {

    private val transcribeVerb = Regex(
        "(?iu)(транскри[пб]|расшифр|transcri|speech[ -]to[ -]text|сделай текст|преврати.*текст)"
    )

    private val audioTarget = Regex(
        "(?iu)(запис|аудио|файл|голос|разговор|recording|audio|file|voice)"
    )

    private val followUp = Regex(
        "(?iu)(эт(от|а|у|ой|ого|ом|их|и|о)|последн|предыдущ|that|this|previous|the (recording|audio|file))"
    )

    private val audioPath = Regex(
        """((?:/storage/emulated/\d+/Android/data/[^/\s]+/files/workspace|/data/(?:user/\d+/|data/)[^/\s]+/files/workspace)/[^\n`]*?\.(?:m4a|mp3|wav|ogg|aac|flac|opus))""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Возвращает точный путь к аудио из блока [ФАЙЛЫ ИЗ ДИАЛОГА], если запрос
     * просит транскрибировать именно его. null — пусть решает обычный план.
     */
    fun audioPath(query: String, context: String): String? {
        if (!transcribeVerb.containsMatchIn(query)) return null
        if (!audioTarget.containsMatchIn(query)) return null
        if (!followUp.containsMatchIn(query)) return null
        val block = context.substringAfter("[ФАЙЛЫ ИЗ ДИАЛОГА]", "")
        val searchIn = block.ifBlank { context }
        return audioPath.findAll(searchIn)
            .firstOrNull()
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
    }
}
