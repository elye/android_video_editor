package dev.pocketcut.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class VolumeProcessorTest {
    private fun process(volume: Float, samples: ShortArray): ShortArray {
        val processor = VolumeProcessor(volume)
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it) }
        input.flip()
        processor.queueInput(input)
        assertEquals(0, input.remaining())
        val output = processor.output.order(ByteOrder.nativeOrder())
        return ShortArray(output.remaining() / 2) { output.short }
    }

    @Test fun unityPreservesSamples() {
        val samples = shortArrayOf(-32768, -1234, 0, 1234, 32767)
        assertArrayEquals(samples, process(1f, samples))
    }
    @Test fun muteProducesSilence() {
        assertArrayEquals(shortArrayOf(0, 0, 0, 0), process(0f, shortArrayOf(-32768, 123, -123, 32767)))
    }
    @Test fun gainAppliesToEveryInterleavedChannel() {
        assertArrayEquals(shortArrayOf(-16000, 16000, -1000, 1000), process(0.5f, shortArrayOf(-32000, 32000, -2000, 2000)))
    }
    @Test fun emptyBufferProducesEmptyOutput() { assertArrayEquals(shortArrayOf(), process(1f, shortArrayOf())) }
    @Test(expected = AudioProcessor.UnhandledAudioFormatException::class)
    fun unsupportedEncodingFailsExplicitly() {
        VolumeProcessor(1f).configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
    }
    @Test(expected = IllegalArgumentException::class)
    fun invalidGainIsRejected() { VolumeProcessor(Float.NaN) }
}
