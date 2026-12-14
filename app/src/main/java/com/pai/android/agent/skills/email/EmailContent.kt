package com.pai.android.agent.skills.email

import java.io.InputStream
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.internet.MimeUtility

/**
 * Разбор MIME-письма без потери альтернативных частей.
 *
 * JavaMail отдаёт HTML и вложения разными частями; простая конкатенация
 * `part.content` теряла структуру и превращала HTML в кашу. Здесь собираем
 * plain-text, HTML, метаданные вложений и ссылки на части для сохранения.
 */
object EmailContent {

    private const val MAX_DEPTH = 8
    private const val MAX_BODY_CHARS = 2_000_000

    data class Attachment(
        val index: Int,
        val fileName: String,
        val mimeType: String,
        val size: Long,
        val inline: Boolean
    )

    data class AttachmentPart(
        val attachment: Attachment,
        val part: Part
    )

    data class Inspection(
        val plain: String,
        val html: String,
        val attachments: List<AttachmentPart>
    ) {
        val attachmentInfo: List<Attachment> get() = attachments.map { it.attachment }
    }

    fun inspect(part: Part): Inspection {
        val plain = StringBuilder()
        val html = StringBuilder()
        val attachments = mutableListOf<AttachmentPart>()
        walk(part, plain, html, attachments, 0)
        return Inspection(
            plain = plain.toString().trim(),
            html = html.toString().trim(),
            attachments = attachments
        )
    }

    private fun walk(
        part: Part?,
        plain: StringBuilder,
        html: StringBuilder,
        attachments: MutableList<AttachmentPart>,
        depth: Int
    ) {
        if (part == null || depth > MAX_DEPTH) return
        val mimeType = contentMimeType(part)
        val fileName = decodeFileName(runCatching { part.fileName }.getOrNull())
        val disposition = runCatching { part.disposition }.getOrNull()
            ?.trim()?.lowercase().orEmpty()
        // Содержимое вложения не читаем: для IMAP это скачало бы весь файл.
        // Достаточно заголовков и размера; байты нужны только при сохранении.
        if (mimeType.startsWith("multipart/")) {
            val content = runCatching { part.content }.getOrNull()
            if (content is Multipart) {
                val count = runCatching { content.count }.getOrDefault(0)
                for (i in 0 until count) {
                    walk(
                        runCatching { content.getBodyPart(i) }.getOrNull(),
                        plain,
                        html,
                        attachments,
                        depth + 1
                    )
                }
            }
            return
        }

        val isAttachment = disposition == Part.ATTACHMENT.lowercase() ||
            (mimeType.isNotBlank() && mimeType !in BODY_MIME_TYPES)
        if (isAttachment) {
            attachments.add(
                AttachmentPart(
                    attachment = Attachment(
                        index = attachments.size,
                        fileName = fileName.ifBlank { "attachment-${attachments.size + 1}" },
                        mimeType = mimeType.ifBlank { "application/octet-stream" },
                        size = runCatching { part.size.toLong() }.getOrDefault(0L)
                            .coerceAtLeast(0L),
                        inline = disposition == Part.INLINE.lowercase()
                    ),
                    part = part
                )
            )
            return
        }

        val content = runCatching { part.content }.getOrNull()
        val text = when (content) {
            is String -> content
            is InputStream -> runCatching {
                content.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrDefault("")
            else -> ""
        }
        if (text.isBlank()) return
        val capped = text.take(MAX_BODY_CHARS)
        when (mimeType) {
            "text/html" -> {
                if (html.isNotEmpty()) html.append('\n')
                html.append(capped)
            }
            "text/plain", "" -> {
                if (plain.isNotEmpty()) plain.append('\n')
                plain.append(capped)
            }
        }
    }

    private val BODY_MIME_TYPES = setOf("text/plain", "text/html")

    private fun contentMimeType(part: Part): String =
        runCatching { part.contentType }
            .getOrNull()
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            .orEmpty()

    fun decodeFileName(raw: String?): String = try {
        MimeUtility.decodeText(raw.orEmpty()).trim()
    } catch (_: Exception) {
        raw.orEmpty().trim()
    }

    fun safeFileName(raw: String, fallback: String = "attachment.bin"): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .trim('.', ' ')
            .take(120)
        return cleaned.ifBlank { fallback }
    }

    fun formatSize(bytes: Long): String = when {
        bytes <= 0 -> "размер неизвестен"
        bytes < 1024 -> "$bytes Б"
        bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
        else -> String.format(java.util.Locale.ROOT, "%.1f МБ", bytes / 1024.0 / 1024.0)
    }

    /**
     * HTML без исполняемых элементов. Это именно превью, а не рендер
     * недоверенного письма в WebView с полными возможностями.
     */
    fun sanitizeHtml(raw: String): String {
        var html = raw
            .replace(Regex("(?is)<!--.*?-->"), " ")
            .replace(
                Regex("(?is)<(script|style|iframe|object|embed|form|textarea|button|select)[^>]*>.*?</\\1>"),
                " "
            )
            .replace(
                Regex("(?is)<(script|style|iframe|object|embed|form|textarea|button|select|link|meta|input)[^>]*/?>"),
                " "
            )
            .replace(
                Regex("(?i)\\s+on[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)"),
                ""
            )
            .replace(
                Regex("(?i)(href|src)\\s*=\\s*(\"|')\\s*javascript:[^\"']*\\2"),
                "$1=\"#\""
            )
            // Не подгружаем удалённые картинки/пиксели при открытии превью.
            .replace(
                Regex("(?i)src\\s*=\\s*(\"|')https?://[^\"']*\\1"),
                "data-blocked-src=\"\""
            )
        html = html.trim()
        if (!html.contains("<html", ignoreCase = true)) {
            html = "<!doctype html><html><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
                "</head><body>$html</body></html>"
        } else if (!html.contains("charset", ignoreCase = true)) {
            html = html.replaceFirst(
                Regex("(?i)<head[^>]*>"),
                "$0<meta charset=\"utf-8\">"
            )
        }
        return html
    }

    fun htmlToText(raw: String): String {
        if (raw.isBlank()) return ""
        var text = raw
            .replace(Regex("(?is)<!--.*?-->"), " ")
            .replace(
                Regex("(?is)<(script|style|head|iframe|object|embed|form)[^>]*>.*?</\\1>"),
                " "
            )
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)<li[^>]*>"), "\n• ")
            .replace(Regex("(?i)</(p|div|tr|h[1-6]|blockquote|table|section|article)>"), "\n")
            .replace(Regex("(?i)</t[dh]>"), " ")
            .replace(Regex("(?s)<[^>]+>"), " ")
        text = decodeEntities(text)
        return text.lines()
            .map { line ->
                line.replace(Regex("[ \\t\\u00A0\\u2000-\\u200A\\u202F\\u205F\\u3000]+"), " ")
                    .trim()
            }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private val NAMED_ENTITIES = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
        "ndash" to "–",
        "mdash" to "—",
        "laquo" to "«",
        "raquo" to "»",
        "hellip" to "…",
        "copy" to "©",
        "reg" to "®",
        "trade" to "™",
        "euro" to "€",
        "pound" to "£",
        "yen" to "¥",
        "times" to "×",
        "middot" to "·",
        "bull" to "•",
        "rarr" to "→",
        "larr" to "←"
    )

    fun decodeEntities(raw: String): String =
        raw.replace(Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);")) { match ->
            val value = match.groupValues[1]
            when {
                value.startsWith("#x", ignoreCase = true) -> {
                    val code = value.drop(2).toIntOrNull(16)
                    codePoint(code) ?: match.value
                }
                value.startsWith("#") -> {
                    val code = value.drop(1).toIntOrNull()
                    codePoint(code) ?: match.value
                }
                else -> NAMED_ENTITIES[value.lowercase()] ?: match.value
            }
        }

    private fun codePoint(code: Int?): String? {
        if (code == null || code < 0 || code > 0x10FFFF) return null
        return runCatching { String(Character.toChars(code)) }.getOrNull()
    }
}
