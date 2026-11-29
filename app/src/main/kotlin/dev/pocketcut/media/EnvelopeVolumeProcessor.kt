package dev.pocketcut.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import dev.pocketcut.core.AudioEnvelope
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Frame-based gain preserves channel alignment and continuity across music repeat boundaries. */
@androidx.annotation.OptIn(UnstableApi::class)
class EnvelopeVolumeProcessor(
    private val volume: Float,
    private val durationMs: Long,
    private val offsetInBedMs: Long,
    private val fadeInMs: Long,
    private val fadeOutMs: Long,
) : BaseAudioProcessor() {
    private var framesProcessed = 0L
    private var seekOffsetMs = 0.0
    init {
        require(volume.isFinite() && volume in 0f..1f)
        require(durationMs > 0 && offsetInBedMs in 0 until durationMs)
        require(fadeInMs >= 0 && fadeOutMs >= 0)
    }
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount <= 0 || inputAudioFormat.sampleRate <= 0) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        seekOffsetMs = streamMetadata.positionOffsetUs / 1_000.0
        framesProcessed = 0
    }
    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount
        require(inputBuffer.remaining() % (channels * 2) == 0) { "PCM input must contain complete frames" }
        inputBuffer.order(ByteOrder.nativeOrder())
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
        while (inputBuffer.hasRemaining()) {
            val position = offsetInBedMs + seekOffsetMs + framesProcessed * 1_000.0 / inputAudioFormat.sampleRate
            val gain = AudioEnvelope.gainAt(position, durationMs, volume, fadeInMs, fadeOutMs)
            repeat(channels) {
                output.putShort((inputBuffer.short * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
            }
            framesProcessed++
        }
        output.flip()
    }
}
