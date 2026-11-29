package dev.pocketcut.speech

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Clip by source PTS, preserve gaps, downmix and resample to mono PCM16/16 kHz. */
@androidx.annotation.OptIn(UnstableApi::class)
class SpeechPcmAdapter(
    private val sampleRate: Int,
    private val channels: Int,
    private val floatPcm: Boolean,
    private val startUs: Long,
    endUs: Long,
    private val checkCancelled: () -> Unit,
    private val consume: (ByteArray, Int) -> Unit,
) {
    private val maxFrames = ceil((endUs - startUs) * sampleRate / 1_000_000.0).toLong()
    private var cursor = 0L
    private val mono = ByteBuffer.allocateDirect(8_192).order(ByteOrder.LITTLE_ENDIAN)
    private val bytes = ByteArray(8_192)
    private val sonic = SonicAudioProcessor().apply {
        setOutputSampleRateHz(16_000)
        configure(AudioProcessor.AudioFormat(sampleRate, 1, C.ENCODING_PCM_16BIT))
        flush(AudioProcessor.StreamMetadata.DEFAULT)
    }
    init {
        require(sampleRate in 8_000..192_000 && channels in 1..8)
        require(startUs >= 0 && endUs > startUs)
    }
    val hasAudio: Boolean get() = cursor > 0

    fun accept(input: ByteBuffer, presentationTimeUs: Long) {
        checkCancelled()
        val frameSize = channels * if (floatPcm) 4 else 2
        require(input.remaining() % frameSize == 0) { "Decoder returned incomplete PCM frames" }
        val buffer = input.slice().order(ByteOrder.LITTLE_ENDIAN)
        val frames = buffer.remaining() / frameSize
        val frameStart = ((presentationTimeUs - startUs) * sampleRate / 1_000_000.0).roundToLong()
        val from = maxOf(0L, -frameStart, cursor - frameStart).coerceAtMost(frames.toLong()).toInt()
        val until = minOf(frames.toLong(), maxFrames - frameStart).coerceAtLeast(0).toInt()
        if (until <= from) return
        while (cursor < frameStart + from) emit(0)
        for (frame in from until until) {
            var sum = 0.0
            repeat(channels) { channel ->
                val offset = frame * frameSize + channel * if (floatPcm) 4 else 2
                sum += if (floatPcm) {
                    val value = buffer.getFloat(offset)
                    require(value.isFinite()) { "Decoder returned non-finite audio samples" }
                    value.coerceIn(-1f, 1f) * 32767.0
                } else buffer.getShort(offset).toDouble()
            }
            emit((sum / channels).roundToInt().coerceIn(-32768, 32767).toShort())
        }
    }
    private fun emit(sample: Short) {
        mono.putShort(sample); cursor++
        if (!mono.hasRemaining()) flushMono()
    }
    private fun flushMono() {
        if (mono.position() == 0) return
        checkCancelled()
        mono.flip()
        if (sampleRate == 16_000) deliver(mono)
        else { sonic.queueInput(mono); drain() }
        mono.clear()
    }
    private fun deliver(buffer: ByteBuffer) {
        while (buffer.hasRemaining()) {
            checkCancelled()
            val count = minOf(bytes.size, buffer.remaining())
            buffer.get(bytes, 0, count)
            consume(bytes, count)
        }
    }
    private fun drain() { deliver(sonic.output) }
    fun finish() {
        flushMono()
        if (sampleRate != 16_000) {
            sonic.queueEndOfStream()
            while (!sonic.isEnded) { checkCancelled(); drain() }
        }
    }
    fun close() { sonic.reset() }
}
