package dev.pocketcut.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import dev.pocketcut.core.MusicGain
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Frame-based gain preserves channel alignment and continuity across music repeat boundaries. */
@androidx.annotation.OptIn(UnstableApi::class)
class EnvelopeVolumeProcessor private constructor(private val gainAt: (Double) -> Float) : BaseAudioProcessor() {
    constructor(envelope: MusicGain, offsetInBedMs: Long) : this({ position -> envelope.at(offsetInBedMs + position) }) {
        require(offsetInBedMs in 0 until envelope.durationMs)
    }

    /** setSpeed's preprocessing means PCM and seek offsets are already in output time. */
    constructor(entry: dev.pocketcut.core.FilmLayout.Entry, volume: Float) : this({ position ->
        volume * entry.gainAt(entry.startMs + position)
    })

    private var framesProcessed = 0L
    private var seekOffsetMs = 0.0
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
            val position = seekOffsetMs + framesProcessed * 1_000.0 / inputAudioFormat.sampleRate
            val gain = gainAt(position)
            repeat(channels) {
                output.putShort((inputBuffer.short * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
            }
            framesProcessed++
        }
        output.flip()
    }
}
