package dev.pocketcut.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import dev.pocketcut.core.MusicGain
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class EnvelopeVolumeProcessorTest {
    private fun processor(offset: Long = 0, channels: Int = 1, fadeIn: Long = 2, fadeOut: Long = 2) =
        EnvelopeVolumeProcessor(MusicGain(10, 1f, fadeIn, fadeOut), offset).apply {
            configure(AudioProcessor.AudioFormat(1_000, channels, C.ENCODING_PCM_16BIT)); flush()
        }
    private fun run(p: EnvelopeVolumeProcessor, samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it) }; input.flip()
        p.queueInput(input)
        assertEquals(0, input.remaining())
        val output = p.output.order(ByteOrder.nativeOrder())
        return ShortArray(output.remaining() / 2) { output.short }
    }
    @Test fun sourceClipOverlapEnvelopeUsesSpeedAdjustedPcmAndSeekPosition() {
        val entry = dev.pocketcut.core.FilmLayout.Entry(1, 5.0, 15.0, 2.5, 2.5, 1)
        val p = EnvelopeVolumeProcessor(entry, 0.5f).apply {
            configure(AudioProcessor.AudioFormat(1_000, 2, C.ENCODING_PCM_16BIT)); flush()
        }
        assertArrayEquals(shortArrayOf(0, 0, 2_000, -2_000, 4_000, -4_000),
            run(p, shortArrayOf(10_000, -10_000, 10_000, -10_000, 10_000, -10_000)))
        p.flush(AudioProcessor.StreamMetadata(9_000))
        assertArrayEquals(shortArrayOf(2_000, -2_000), run(p, shortArrayOf(10_000, -10_000)))
        p.flush(AudioProcessor.StreamMetadata(1_000))
        assertArrayEquals(shortArrayOf(2_000, -2_000), run(p, shortArrayOf(10_000, -10_000)))
    }

    @Test fun fadeInAndOutAreSampleAccurate() {
        assertArrayEquals(shortArrayOf(0, 5_000, 10_000, 10_000, 10_000, 10_000, 10_000, 10_000, 10_000, 5_000),
            run(processor(), ShortArray(10) { 10_000 }))
    }
    @Test fun buffersContinueRatherThanRestartingFade() {
        val p = processor()
        assertArrayEquals(shortArrayOf(0), run(p, shortArrayOf(10_000)))
        assertArrayEquals(shortArrayOf(5_000, 10_000), run(p, shortArrayOf(10_000, 10_000)))
    }
    @Test fun stereoChannelsHaveIdenticalGainPerFrame() {
        assertArrayEquals(shortArrayOf(0, 0, 5_000, -5_000, 10_000, -10_000),
            run(processor(channels = 2), shortArrayOf(10_000, -10_000, 10_000, -10_000, 10_000, -10_000)))
    }
    @Test fun repeatedSegmentsStartAtTheirPlaceInWholeBed() {
        assertArrayEquals(shortArrayOf(10_000, 5_000, 0), run(processor(offset = 8), shortArrayOf(10_000, 10_000, 10_000)))
    }
    @Test fun previewSeekAppliesOffsetWithinRepeatToWholeBedFade() {
        val p = processor(offset = 5)
        p.flush(AudioProcessor.StreamMetadata(3_000))
        assertArrayEquals(shortArrayOf(10_000, 5_000), run(p, shortArrayOf(10_000, 10_000)))
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertArrayEquals(shortArrayOf(10_000), run(p, shortArrayOf(10_000)))
    }
    @Test fun flushResetsSamplePosition() {
        val p = processor(); run(p, shortArrayOf(10_000, 10_000)); p.flush()
        assertArrayEquals(shortArrayOf(0, 5_000), run(p, shortArrayOf(10_000, 10_000)))
    }
    @Test fun emptyBufferIsSafe() { assertArrayEquals(shortArrayOf(), run(processor(), shortArrayOf())) }
    @Test(expected = IllegalArgumentException::class)
    fun partialFrameFailsRatherThanDroppingSamples() { run(processor(channels = 2), shortArrayOf(100)) }
    @Test(expected = AudioProcessor.UnhandledAudioFormatException::class)
    fun floatEncodingIsExplicitlyUnsupported() {
        EnvelopeVolumeProcessor(MusicGain(10, 1f, 0, 0), 0).configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
    }
    @Test fun noFadePreservesGainAndMuteWorks() {
        assertArrayEquals(shortArrayOf(-32768, 32767), run(processor(fadeIn = 0, fadeOut = 0), shortArrayOf(-32768, 32767)))
        val p = EnvelopeVolumeProcessor(MusicGain(10, 0f, 0, 0), 0).apply { configure(AudioProcessor.AudioFormat(1_000, 1, C.ENCODING_PCM_16BIT)); flush() }
        assertArrayEquals(shortArrayOf(0, 0), run(p, shortArrayOf(-32768, 32767)))
    }
}
