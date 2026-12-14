package com.pai.android.agent.vision

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.pai.android.PaiApplication
import com.pai.android.agent.Intent as AgentIntent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.device.DeviceUiController
import com.pai.android.data.model.Attachment
import com.pai.android.data.model.Message
import com.pai.android.data.model.MessageRole
import com.pai.android.data.repository.AiRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Зрение агента: снимок с камеры, анализ изображения, OCR и перевод.
 *
 * Камера открывается видимым экраном с кнопкой съёмки — скрытой фоновой
 * съёмки нет. Изображение уходит только выбранному AI-провайдеру.
 */
@Singleton
class VisionSkill @Inject constructor(
    @ApplicationContext private val context: Context,
    private val aiRepository: AiRepository,
    private val localOcr: LocalOcr
) : Skill {

    override val name: String = "vision"
    override val description: String =
        "Image understanding: capture a photo with the visible camera screen, analyze an image " +
            "from the workspace, extract text (OCR) or translate visible text. ocr_local runs " +
            "Tesseract on the device and does not send the image anywhere; ocr sends the image " +
            "to the configured AI provider. Screenshot the current screen through Screen " +
            "control and analyze it."

    override fun canHandle(intent: AgentIntent, query: String, params: Map<String, Any>): Boolean {
        val command = (params["command"] ?: params["action"])?.toString()?.lowercase()
        return command == name || command in COMMANDS
    }

    override fun getToolSchema(): String = """
        {
          "type": "object",
          "properties": {
            "command": {"enum": ["status", "capture", "analyze", "ocr", "ocr_local", "translate", "screenshot"]},
            "path": {"type": "string", "description": "Image path in the workspace or an app file path."},
            "prompt": {"type": "string", "description": "Question or instruction for analyze/capture."},
            "language": {"type": "string", "description": "Target language for translate, e.g. Russian."},
            "max_chars": {"type": "integer", "description": "Optional response length limit."}
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = (params["command"] ?: params["action"])?.toString()?.trim()?.lowercase()
            ?: return SkillResult.Error("Укажите command для vision")
        return when (command) {
            name, "status" -> status()
            "capture" -> capture(params)
            "analyze" -> analyzePath(params, mode = "analyze")
            "ocr" -> analyzePath(params, mode = "ocr")
            "ocr_local" -> localOcr(params)
            "translate" -> analyzePath(params, mode = "translate")
            "screenshot" -> screenshot(params)
            else -> SkillResult.Error("Неизвестное действие vision: $command")
        }
    }

    private fun status(): SkillResult {
        val screenshotReady = DeviceUiController.isConnected()
        return SkillResult.Success(
            "Зрение: камера (видимый экран), анализ файла, OCR, перевод, скриншот экрана.\n" +
                "Скриншот через «Управление экраном»: ${if (screenshotReady) "доступен" else "выключен"}.",
            mapOf(
                "camera" to true,
                "screenshot" to screenshotReady,
                "provider" to "configured AI provider"
            ),
            ResponseType.TEXT
        )
    }

    private suspend fun capture(params: Map<String, Any>): SkillResult {
        val deferred = CameraCaptureController.begin()
        val intent = Intent(context, CameraCaptureActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        var launched = false
        if (PaiApplication.isForeground) {
            try {
                context.startActivity(intent)
                launched = true
            } catch (_: Exception) {
                launched = false
            }
        }
        if (!launched) postCameraNotification(intent)
        val outcome = withTimeoutOrNull(90_000L) { deferred.await() }
            ?: run {
                CameraCaptureController.cancelPending("Таймаут камеры")
                return SkillResult.Error(
                    "Камера не вернула снимок за 90 секунд. Откройте уведомление «PAI Camera» и сделайте снимок."
                )
            }
        val path = outcome.path
            ?: return SkillResult.Error(outcome.error ?: "Съёмка отменена")
        val prompt = stringParam(params, "prompt")
        if (prompt.isNullOrBlank()) {
            return SkillResult.Success(
                "Снимок сохранён: $path",
                mapOf("path" to path, "command" to "capture"),
                ResponseType.TEXT
            )
        }
        return analyzeFile(path, prompt, mode = "analyze", maxChars = intParam(params, "max_chars"))
    }

    private suspend fun localOcr(params: Map<String, Any>): SkillResult {
        val path = stringParam(params, "path")
            ?: return SkillResult.Error("Укажите path к изображению")
        val file = resolveImage(path)
            ?: return SkillResult.Error("Изображение не найдено в рабочей папке: $path")
        if (file.length() > MAX_IMAGE_BYTES) {
            return SkillResult.Error("Изображение больше 10 МБ: ${file.length()} байт")
        }
        val language = stringParam(params, "language") ?: "ru"
        val text = localOcr.recognize(file, language)
            ?: return SkillResult.Error(
                "Локальный OCR не распознал текст.",
                details = "Tesseract работает без сети; проверьте, что на изображении есть текст " +
                    "и модель языка установлена."
            )
        return SkillResult.Success(
            "🔎 Локальный OCR (Tesseract, без отправки в сеть):\n\n$text",
            mapOf(
                "path" to file.absolutePath,
                "text" to text,
                "language" to language,
                "engine" to "tesseract"
            ),
            ResponseType.TEXT
        )
    }

    private suspend fun analyzePath(params: Map<String, Any>, mode: String): SkillResult {
        val path = stringParam(params, "path")
            ?: return SkillResult.Error("Укажите path к изображению")
        val file = resolveImage(path)
            ?: return SkillResult.Error("Изображение не найдено в рабочей папке: $path")
        val prompt = when (mode) {
            "ocr" -> stringParam(params, "prompt")
                ?: "Extract all text from the image exactly as written. Preserve line breaks and table structure where possible. If there is no text, say so."
            "translate" -> {
                val language = stringParam(params, "language") ?: "Russian"
                "Extract all text from the image and translate it to $language. Return the original text and the translation."
            }
            else -> stringParam(params, "prompt")
                ?: "Analyze the image in detail: describe what is shown, read all visible text and explain anything important."
        }
        return analyzeFile(
            file.absolutePath,
            prompt,
            mode,
            intParam(params, "max_chars")
        )
    }

    private suspend fun screenshot(params: Map<String, Any>): SkillResult {
        if (!DeviceUiController.isConnected()) {
            return SkillResult.Error(
                "Для скриншота включите «Управление экраном» в Специальных возможностях."
            )
        }
        val shot = DeviceUiController.screenshot(context)
        if (!shot.ok) return SkillResult.Error(shot.message)
        val path = shot.data["path"]?.toString()
            ?: return SkillResult.Error("Скриншот не вернул путь к файлу")
        val prompt = stringParam(params, "prompt")
            ?: "Analyze this phone screenshot: describe the screen, read visible text and explain the state."
        return analyzeFile(path, prompt, mode = "screenshot", maxChars = intParam(params, "max_chars"))
    }

    private suspend fun analyzeFile(
        path: String,
        prompt: String,
        mode: String,
        maxChars: Int?
    ): SkillResult {
        val file = resolveImage(path)
            ?: return SkillResult.Error("Изображение не найдено: $path")
        if (file.length() > MAX_IMAGE_BYTES) {
            return SkillResult.Error("Изображение больше 10 МБ: ${file.length()} байт")
        }
        val mime = mimeFor(file)
            ?: return SkillResult.Error("Неподдерживаемый формат изображения: ${file.extension}")
        val base64 = try {
            Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        } catch (e: Exception) {
            return SkillResult.Error("Не удалось прочитать изображение: ${e.message}")
        }
        val attachment = Attachment.createImageAttachment(
            messageId = "vision_${System.currentTimeMillis()}",
            fileName = file.name,
            mimeType = mime,
            contentBase64 = base64
        )
        val message = Message(
            chatId = "",
            role = MessageRole.USER,
            content = if (maxChars != null && maxChars > 0) {
                "$prompt\n\nReply in at most $maxChars characters."
            } else {
                prompt
            }
        )
        val result = try {
            aiRepository.sendMessageWithAttachments(
                messages = listOf(message),
                attachments = listOf(attachment),
                systemPrompt = "You are a vision assistant. Analyze the image accurately, read all " +
                    "visible text and answer in the user's language. Never invent details that are " +
                    "not visible."
            )
        } catch (e: Exception) {
            return SkillResult.Error("Ошибка vision-модели: ${e.message}")
        }
        if (result.isFailure) {
            return SkillResult.Error(
                "Vision-модель недоступна: ${result.exceptionOrNull()?.message ?: "неизвестная ошибка"}",
                details = "Проверьте, что выбранный провайдер поддерживает изображения."
            )
        }
        val text = result.getOrThrow().text.ifBlank { "(пустой ответ)" }
        return SkillResult.Success(
            text,
            mapOf(
                "path" to file.absolutePath,
                "mode" to mode,
                "mime" to mime,
                "text" to text
            ),
            ResponseType.TEXT
        )
    }

    private fun resolveImage(raw: String): File? {
        val value = raw.trim()
        if (value.isBlank()) return null
        val direct = File(value)
        val roots = buildList {
            context.filesDir?.let { add(it) }
            context.getExternalFilesDir(null)?.let { add(it) }
        }
        val candidates = buildList {
            add(direct)
            roots.forEach { root ->
                add(File(root, value))
                add(File(root, "workspace/$value"))
            }
        }
        return candidates.firstOrNull { file ->
            file.isFile && roots.any { root ->
                file.canonicalPath.startsWith(root.canonicalPath + File.separator) ||
                    file.canonicalPath == root.canonicalPath
            }
        }
    }

    private fun mimeFor(file: File): String? = when (file.extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "heic", "heif" -> "image/heic"
        else -> null
    }

    private fun postCameraNotification(intent: Intent) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CAMERA_CHANNEL) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CAMERA_CHANNEL,
                    "PAI Camera",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val pending = PendingIntent.getActivity(
            context,
            7201,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CAMERA_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("PAI Camera")
            .setContentText("Откройте камеру и сделайте снимок для агента")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(CAMERA_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted; direct launch remains the only path.
        }
    }

    private fun stringParam(params: Map<String, Any>, key: String): String? =
        params[key]?.toString()?.trim()?.takeIf { it.isNotBlank() }

    private fun intParam(params: Map<String, Any>, key: String): Int? = when (val value = params[key]) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull()
        else -> null
    }

    companion object {
        private const val MAX_IMAGE_BYTES = 10L * 1024 * 1024
        private const val CAMERA_CHANNEL = "camera_capture"
        private const val CAMERA_NOTIFICATION_ID = 7201
        private val COMMANDS = setOf("status", "capture", "analyze", "ocr", "translate", "screenshot")
    }
}
