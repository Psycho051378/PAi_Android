package com.pai.android.agent.audio

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.SkillResult
import com.pai.android.data.service.VoiceRecognitionService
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
 * Для запуска положите короткую русскую запись в
 * /sdcard/Android/data/com.pai.android/files/workspace/audio/pai_sample.m4a
 * и выдайте RECORD_AUDIO. Если файла нет, тест пропускается.
 */
@RunWith(AndroidJUnit4::class)
class AudioFileTranscriptionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun sample(): File =
        File(context.getExternalFilesDir(null), "workspace/audio/pai_sample.m4a")

    @Test
    fun decodesM4aTo16kMonoPcm() {
        val input = sample()
        assumeTrue("no sample at ${input.absolutePath}", input.isFile)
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
                "decoded ${decoded.durationMs} ms vs source $expectedMs ms",
                expectedMs == 0L || abs(decoded.durationMs - expectedMs) < 1_500
            )
        } finally {
            output.delete()
        }
    }

    @Test
    fun transcribesSavedRecording() = runBlocking {
        val input = sample()
        assumeTrue("no sample at ${input.absolutePath}", input.isFile)
        val skill = AudioSkill(
            context,
            AudioRecorder(context),
            VoiceRecognitionService(context)
        )
        val result = skill.execute(
            mapOf(
                "command" to "transcribe_file",
                "path" to input.absolutePath,
                "language" to "ru-RU"
            )
        )
        assertTrue("result=$result", result is SkillResult.Success)
        val success = result as SkillResult.Success
        assertTrue(success.message, success.message.contains("Транскрипция готова"))
        assertTrue(
            "no transcript path in ${success.data}",
            success.data?.get("path")?.toString()?.contains("transcripts") == true
        )
    }
}
