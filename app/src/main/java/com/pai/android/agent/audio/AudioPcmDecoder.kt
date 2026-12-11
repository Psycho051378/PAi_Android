package com.pai.android.agent.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Декодирует сжатый аудиофайл (M4A/AAC/MP3/OGG) в сырой PCM 16 кГц, моно,
 * 16 бит — именно такой поток ожидает Android SpeechRecognizer, когда ему
 * передают готовый аудиофайл через RecognizerIntent.EXTRA_AUDIO_SOURCE.
 *
 * Это не «распознавание файла» само по себе, а подготовка входа для
 * системного распознавателя. Если сервис распознавания не поддерживает
 * файловый источник, навык честно сообщает об этом.
 */
object AudioPcmDecoder {

    const val TARGET_SAMPLE_RATE = 16_000
    const val TARGET_CHANNELS = 1
    private const val TARGET_BYTES_PER_SECOND = TARGET_SAMPLE_RATE * 2L

    data class Decoded(
        val file: File,
        val durationMs: Long,
        val bytes: Long,
        val outputRate: Int,
        val outputChannels: Int,
        val sourceFrames: Long
    )

    fun decodeTo16kMono(input: File, output: File): Decoded? {
        if (!input.isFile || input.length() == 0L) return null
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var writer: PcmWriter? = null
        return try {
            extractor = MediaExtractor().apply { setDataSource(input.absolutePath) }
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(trackIndex)

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            var sourceRate = format.intOr(MediaFormat.KEY_SAMPLE_RATE, 44_100)
            var sourceChannels = format.intOr(MediaFormat.KEY_CHANNEL_COUNT, 1)
            val pcmWriter = PcmWriter(output, sourceRate, sourceChannels)
            writer = pcmWriter
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val buffer = codec.getInputBuffer(inputIndex)
                        if (buffer == null) {
                            codec.queueInputBuffer(
                                inputIndex, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val sampleSize = extractor.readSampleData(buffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inputIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(
                                    inputIndex, 0, sampleSize,
                                    extractor.sampleTime.coerceAtLeast(0L),
                                    0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                when (val outputIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFormat = codec.outputFormat
                        sourceRate = outFormat.intOr(MediaFormat.KEY_SAMPLE_RATE, sourceRate)
                        sourceChannels = outFormat.intOr(MediaFormat.KEY_CHANNEL_COUNT, sourceChannels)
                        pcmWriter.update(sourceRate, sourceChannels)
                    }
                    else -> if (outputIndex >= 0) {
                        val buffer = codec.getOutputBuffer(outputIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            pcmWriter.write(buffer)
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            pcmWriter.finish()
            val bytes = output.length()
            if (bytes < 2) {
                output.delete()
                null
            } else {
                Decoded(
                    file = output,
                    durationMs = bytes * 1000L / TARGET_BYTES_PER_SECOND,
                    bytes = bytes,
                    outputRate = pcmWriter.sourceRateValue,
                    outputChannels = pcmWriter.sourceChannelsValue,
                    sourceFrames = pcmWriter.sourceFramesValue
                )
            }
        } catch (_: Exception) {
            output.delete()
            null
        } finally {
            runCatching { writer?.abort() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor?.release() }
        }
    }

    /**
     * Режет сырой PCM на куски по [seconds] секунд. Системный распознаватель
     * лучше переваривает короткие файлы, а длинную запись можно пройти
     * последовательно и склеить текст.
     */
    fun splitPcm(pcm: File, seconds: Int = 45): List<File> {
        if (!pcm.isFile || pcm.length() < 2) return emptyList()
        val chunkSize = max(2, seconds * TARGET_SAMPLE_RATE * 2)
        val dir = File(pcm.parentFile, pcm.nameWithoutExtension + "_chunks").apply { mkdirs() }
        val chunks = mutableListOf<File>()
        pcm.inputStream().buffered().use { input ->
            var index = 0
            while (true) {
                val chunk = File(dir, "chunk-${index.toString().padStart(3, '0')}.pcm")
                var written = 0
                val buffer = ByteArray(64 * 1024)
                var eof = false
                FileOutputStream(chunk).buffered().use { out ->
                    while (written < chunkSize) {
                        val read = input.read(buffer, 0, minOf(buffer.size, chunkSize - written))
                        if (read <= 0) {
                            eof = true
                            break
                        }
                        out.write(buffer, 0, read)
                        written += read
                    }
                }
                if (written > 0) {
                    chunks += chunk
                } else {
                    chunk.delete()
                }
                if (eof) break
                index++
            }
        }
        return chunks
    }

    fun deleteChunks(chunks: List<File>) {
        val parents = chunks.mapNotNull { it.parentFile }.distinct()
        chunks.forEach { runCatching { it.delete() } }
        parents.forEach { runCatching { it.delete() } }
    }

    private fun MediaFormat.intOr(key: String, fallback: Int): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(fallback) else fallback

    /**
     * Пишет поток PCM 16-bit little-endian. Исходный поток может быть
     * стерео и 44.1/48 кГц, поэтому каналы сводятся в моно, а частота
     * понижается усреднением соседних отсчётов.
     */
    private class PcmWriter(
        file: File,
        sourceRate: Int,
        sourceChannels: Int
    ) {
        private val out = BufferedOutputStream(FileOutputStream(file))
        private var rate = sourceRate
        private var channels = sourceChannels.coerceAtLeast(1)
        private var accumulator = 0.0
        private var accumulated = 0
        private var phase = 0.0
        private var closed = false

        val sourceRateValue: Int get() = rate
        val sourceChannelsValue: Int get() = channels
        var sourceFramesValue: Long = 0
            private set

        fun update(newRate: Int, newChannels: Int) {
            rate = newRate.coerceAtLeast(1)
            channels = newChannels.coerceAtLeast(1)
            accumulator = 0.0
            accumulated = 0
        }

        fun write(buffer: java.nio.ByteBuffer) {
            val shorts = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val frames = shorts.remaining() / channels
            if (frames <= 0) return
            sourceFramesValue += frames
            val step = rate.toDouble() / TARGET_SAMPLE_RATE
            for (frame in 0 until frames) {
                var sum = 0
                for (channel in 0 until channels) {
                    sum += shorts.get(frame * channels + channel)
                }
                val mono = sum.toDouble() / channels
                if (step >= 1.0) {
                    accumulator += mono
                    accumulated++
                    phase += 1.0
                    // Фаза дробная: при шаге 1.378 нельзя ждать двух целых
                    // отсчётов, иначе теряется четверть длительности.
                    if (phase >= step) {
                        val sample = (accumulator / accumulated)
                            .roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        writeShort(sample)
                        accumulator = 0.0
                        accumulated = 0
                        phase -= step
                    }
                } else {
                    // Редкий случай: источник ниже 16 кГц. Дублируем отсчёт.
                    val copies = (1.0 / step).roundToInt().coerceAtLeast(1)
                    repeat(copies) {
                        writeShort(mono.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()))
                    }
                }
            }
        }

        fun finish() {
            if (closed) return
            if (accumulated > 0) {
                writeShort(
                    (accumulator / accumulated).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                )
            }
            out.flush()
            out.close()
            closed = true
        }

        /** Закрывает поток при ошибке, не дописывая хвост. */
        fun abort() {
            if (closed) return
            runCatching { out.close() }
            closed = true
        }

        private fun writeShort(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
        }
    }
}
