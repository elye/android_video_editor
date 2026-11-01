package dev.pocketcut.speech

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class SpeechPcmAdapterTest {
    private fun pcm(vararg samples: Short): ByteBuffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
        samples.forEach { putShort(it) }; flip()
    }
    private fun shorts(bytes: ByteArray): ShortArray {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(bytes.size / 2) { buffer.short }
    }
    @Test fun monoPassesThroughExactly() {
        val output = ByteArrayOutputStream()
        val p = SpeechPcmAdapter(16_000, 1, false, 0, 1_000_000, {}, { b, n -> output.write(b, 0, n) })
        p.accept(pcm(-32768, 0, 123, 32767), 0); p.finish(); p.close()
        assertArrayEquals(shortArrayOf(-32768, 0, 123, 32767), shorts(output.toByteArray()))
    }
    @Test fun stereoDownmixUsesEachFrameNotEachChannelAsTime() {
        val output = ByteArrayOutputStream()
        val p = SpeechPcmAdapter(16_000, 2, false, 0, 1_000_000, {}, { b, n -> output.write(b, 0, n) })
        p.accept(pcm(1000, 3000, -1000, 1000), 0); p.finish(); p.close()
        assertArrayEquals(shortArrayOf(2000, 0), shorts(output.toByteArray()))
    }
    @Test fun trimDiscardsPrerollAndStopsAtEnd() {
        val output = ByteArrayOutputStream()
        val p = SpeechPcmAdapter(16_000, 1, false, 125, 250, {}, { b, n -> output.write(b, 0, n) })
        p.accept(pcm(1, 2, 3, 4, 5, 6), 0); p.finish(); p.close()
        assertArrayEquals(shortArrayOf(3, 4), shorts(output.toByteArray()))
    }
    @Test fun missingAudioTimeIsPreservedAsSilenceAndOverlapsAreDropped() {
        val output = ByteArrayOutputStream()
        val p = SpeechPcmAdapter(16_000, 1, false, 0, 1_000_000, {}, { b, n -> output.write(b, 0, n) })
        p.accept(pcm(10, 20), 125)
        p.accept(pcm(20, 30), 188)
        p.finish(); p.close()
        assertArrayEquals(shortArrayOf(0, 0, 10, 20, 30), shorts(output.toByteArray()))
    }
    @Test fun floatPcmIsClampedAndConverted() {
        val output = ByteArrayOutputStream()
        val p = SpeechPcmAdapter(16_000, 1, true, 0, 1_000_000, {}, { b, n -> output.write(b, 0, n) })
        val buffer = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply { putFloat(-2f); putFloat(0f); putFloat(1f); flip() }
        p.accept(buffer, 0); p.finish(); p.close()
        assertArrayEquals(shortArrayOf(-32767, 0, 32767), shorts(output.toByteArray()))
    }
    @Test fun commonSampleRatesResampleToSixteenKilohertz() {
        for (rate in listOf(8_000, 44_100, 48_000)) {
            val output = ByteArrayOutputStream()
            val p = SpeechPcmAdapter(rate, 1, false, 0, 1_000_000, {}, { b, n -> output.write(b, 0, n) })
            p.accept(ByteBuffer.allocate(rate * 2).order(ByteOrder.LITTLE_ENDIAN), 0)
            p.finish(); p.close()
            assertTrue("$rate -> ${output.size() / 2} samples", kotlin.math.abs(output.size() / 2 - 16_000) <= 2)
        }
    }
    @Test fun cancellationIsCheckedDuringProcessing() {
        val p = SpeechPcmAdapter(16_000, 1, false, 0, 1_000_000, { throw CancellationException() }, { _, _ -> fail("Must not deliver") })
        try { p.accept(pcm(100), 0); fail("Must cancel") } catch (_: CancellationException) { } finally { p.close() }
    }
    @Test fun malformedPcmFailsInsteadOfLosingChannelAlignment() {
        val p = SpeechPcmAdapter(16_000, 2, false, 0, 1_000_000, {}, { _, _ -> })
        try { p.accept(pcm(100), 0); fail("Must reject partial frame") } catch (_: IllegalArgumentException) { } finally { p.close() }
    }
    @Test fun dataOutsideTrimProducesNoAudio() {
        val p = SpeechPcmAdapter(16_000, 1, false, 1_000_000, 2_000_000, {}, { _, _ -> fail("No samples expected") })
        p.accept(pcm(1, 2), 0); p.accept(pcm(1, 2), 3_000_000); p.finish()
        assertFalse(p.hasAudio); p.close()
    }
}
