package com.pai.android.agent.audio

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pai.android.agent.SkillResult
import com.pai.android.data.service.VoiceRecognitionService
import com.pai.android.data.service.VoskModelStore
import com.pai.android.data.service.VoskTranscriber
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверяет декодирование M4A и транскрипцию уже сохранённого файла.
 *
 * Синтетическая русская фраза лежит в assets тестового APK, поэтому тест
 * не зависит от adb push и внешнего хранилища. Нужен RECORD_AUDIO и
 * сервис распознавания речи на устройстве.
 */
@RunWith(AndroidJUnit4::class)
class AudioFileTranscriptionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun sample(): File {
        val out = File(context.cacheDir, "pai_sample.m4a")
        if (!out.isFile) {
            val assets = InstrumentationRegistry.getInstrumentation().context.assets
            assets.open("pai_sample.m4a").use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return out
    }

    @Test
    fun decodesM4aTo16kMonoPcm() {
        val input = sample()
        val output = File(context.cacheDir, "audio-test-${System.currentTimeMillis()}.pcm")
        val decoded = AudioPcmDecoder.decodeTo16kMono(input, output)
        try {
            assertTrue("decode returned null", decoded != null)
            assertTrue("empty pcm", decoded!!.bytes > 16_000)
            assertTrue(
                "unexpected duration ${decoded.durationMs}",
                decoded.durationMs in 1_000..120_000
            )
            val retriever = MediaMetadataRetriever()
            val expectedMs = try {
                retriever.setDataSource(input.absolutePath)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
            } finally {
                runCatching { retriever.release() }
            }
            assertTrue(
                "decoded ${decoded.durationMs} ms vs source $expectedMs ms " +
                    "(rate=${decoded.outputRate}, channels=${decoded.outputChannels}, " +
                    "frames=${decoded.sourceFrames}, bytes=${decoded.bytes})",
                expectedMs == 0L || abs(decoded.durationMs - expectedMs) < 1_500
            )
        } finally {
            output.delete()
        }
    }

    @Test
    fun transcribesSavedRecording() = runBlocking {
        val input = sample()
        val voiceSession = VoiceSessionCoordinator(context)
        val skill = AudioSkill(
            context,
            AudioRecorder(context, voiceSession),
            VoiceRecognitionService(context, voiceSession),
            VoskTranscriber(VoskModelStore(context)),
            object : MeetingProtocolProcessor {
                override suspend fun extract(
                    markdown: String,
                    language: String
                ): MeetingProtocolProcessor.Protocol? = null

                override fun appendToMarkdown(
                    markdown: String,
                    protocol: MeetingProtocolProcessor.Protocol,
                    language: String
                ): String = markdown

                override suspend fun enrichFile(path: String, language: String): String? = null

                override suspend fun apply(
                    protocol: MeetingProtocolProcessor.Protocol,
                    notePath: String,
                    createCalendar: Boolean,
                    language: String
                ): MeetingProtocolProcessor.Applied = MeetingProtocolProcessor.Applied()

                override fun formatApplied(
                    applied: MeetingProtocolProcessor.Applied,
                    language: String
                ): String = ""
            },
            voiceSession
        )
        val result = skill.execute(
            mapOf(
                "command" to "transcribe_file",
                "path" to input.absolutePath,
                "language" to "ru-RU"
            )
        )
        if (result is SkillResult.Error &&
            result.details?.contains("модель Vosk не загружена") == true
        ) {
            // Нет ни системного файлового распознавания, ни сети для модели —
            // это ограничение окружения, а не ошибка кода.
            assumeTrue("Vosk model unavailable in this environment", false)
        }
        assertTrue("result=$result", result is SkillResult.Success)
        val success = result as SkillResult.Success
        assertTrue(success.message, success.message.contains("Транскрипция готова"))
        val transcript = success.data?.get("path")?.toString()
        assertTrue(
            "no transcript path in ${success.data}",
            transcript?.contains("transcripts") == true
        )
        assertTrue("transcript missing: $transcript", File(transcript!!).isFile)
    }
}
