package com.pai.android.agent.mcp

import android.content.Context
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Сохраняет изображения из MCP-ответов в приватный cache приложения.
 * В чат отдаётся только локальный путь, base64 в контекст агента не попадает.
 */
@Singleton
class McpImageStore @Inject constructor(
    @ApplicationContext private val context: Context
) {

    companion object {
        private const val MAX_IMAGE_BYTES = 8 * 1024 * 1024
        private const val MAX_IMAGES = 8
    }

    fun save(images: List<McpImageBlock>): List<File> {
        if (images.isEmpty()) return emptyList()
        val dir = File(context.cacheDir, "mcp-images")
        if (!dir.exists() && !dir.mkdirs()) return emptyList()
        val result = mutableListOf<File>()
        for (image in images.take(MAX_IMAGES)) {
            val bytes = runCatching {
                Base64.decode(image.data, Base64.DEFAULT)
            }.getOrNull() ?: continue
            if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) continue
            val extension = extensionOf(image.mimeType) ?: continue
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
                .take(32)
            val file = File(dir, "$hash.$extension")
            if (!file.exists()) {
                val written = runCatching { file.writeBytes(bytes) }.isSuccess
                if (!written) continue
            }
            if (file.exists()) result += file
        }
        return result
    }

    private fun extensionOf(mimeType: String): String? = when (
        mimeType.substringBefore(';').trim().lowercase()
    ) {
        "image/png" -> "png"
        "image/jpeg", "image/jpg" -> "jpg"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/svg+xml" -> "svg"
        "image/bmp" -> "bmp"
        else -> null
    }
}
