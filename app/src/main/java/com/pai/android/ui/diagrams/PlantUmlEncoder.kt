package com.pai.android.ui.diagrams

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Кодировщик PlantUML для URL по официальной схеме.
 *
 * PlantUML не использует обычный Base64. После raw-deflate байты пакуются
 * по 6 бит в собственный алфавит `0-9A-Za-z-_`. Если применить стандартный
 * Base64, сервер принимает URL за HUFFMAN-кодирование и возвращает картинку
 * с ошибкой «The plugin you are using seems to generated a bad URL».
 */
object PlantUmlEncoder {

    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz-_"

    /**
     * Кодирует текст PlantUML для использования в URL.
     */
    fun encode(text: String): String {
        val compressed = deflate(text.toByteArray(Charsets.UTF_8))
        val result = StringBuilder((compressed.size * 4 + 2) / 3)
        var index = 0
        while (index < compressed.size) {
            val b1 = compressed[index].toInt() and 0xFF
            result.append(encode6bit(b1 shr 2))
            if (index + 1 < compressed.size) {
                val b2 = compressed[index + 1].toInt() and 0xFF
                result.append(encode6bit(((b1 and 0x03) shl 4) or (b2 shr 4)))
                if (index + 2 < compressed.size) {
                    val b3 = compressed[index + 2].toInt() and 0xFF
                    result.append(encode6bit(((b2 and 0x0F) shl 2) or (b3 shr 6)))
                    result.append(encode6bit(b3))
                } else {
                    result.append(encode6bit((b2 and 0x0F) shl 2))
                }
            } else {
                result.append(encode6bit((b1 and 0x03) shl 4))
            }
            index += 3
        }
        return result.toString()
    }

    /**
     * Декодирует текст PlantUML (обратная операция, для тестов и отладки).
     */
    fun decode(encoded: String): String {
        val compressed = ByteArrayOutputStream()
        var index = 0
        while (index < encoded.length) {
            val c1 = decode6bit(encoded[index])
            val c2 = if (index + 1 < encoded.length) decode6bit(encoded[index + 1]) else 0
            compressed.write((c1 shl 2) or (c2 shr 4))
            if (index + 2 < encoded.length) {
                val c3 = decode6bit(encoded[index + 2])
                compressed.write(((c2 and 0x0F) shl 4) or (c3 shr 2))
                if (index + 3 < encoded.length) {
                    val c4 = decode6bit(encoded[index + 3])
                    compressed.write(((c3 and 0x03) shl 6) or c4)
                }
            }
            index += 4
        }
        return String(inflate(compressed.toByteArray()), Charsets.UTF_8)
    }

    /**
     * Создает полный URL для PlantUML сервера.
     */
    fun createPlantUmlUrl(code: String, format: String = "svg"): String {
        val encoded = encode(code)
        return "https://www.plantuml.com/plantuml/$format/$encoded"
    }

    /**
     * Создает URL для рендеринга через PlantUML сервер с темой.
     */
    fun createPlantUmlUrlWithTheme(code: String, format: String = "svg", theme: String? = null): String {
        val encoded = encode(code)
        val themeParam = if (theme != null) "?theme=$theme" else ""
        return "https://www.plantuml.com/plantuml/$format/$encoded$themeParam"
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        return try {
            deflater.setInput(bytes)
            deflater.finish()
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                if (count > 0) output.write(buffer, 0, count)
            }
            output.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(bytes: ByteArray): ByteArray {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(bytes)
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                if (count > 0) output.write(buffer, 0, count)
            }
            output.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun encode6bit(value: Int): Char {
        val index = value and 0x3F
        return ALPHABET[index]
    }

    private fun decode6bit(char: Char): Int {
        val index = ALPHABET.indexOf(char)
        return if (index >= 0) index else 0
    }
}
