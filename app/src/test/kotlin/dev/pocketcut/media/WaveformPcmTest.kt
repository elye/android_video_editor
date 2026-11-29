package dev.pocketcut.media

import dev.pocketcut.core.WaveformAccumulator
import dev.pocketcut.speech.SpeechPcmAdapter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class WaveformPcmTest {
    private fun mono(count: Int, sample: (Int) -> Int) = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
        repeat(count) { putShort(sample(it).toShort()) }; flip()
    }

    @Test fun prerollAndPostrollAreExcludedAndTimestampGapStaysInItsOwnBin() {
        val bins = WaveformAccumulator(1_000, 1_004, 4)
        val pcm = SpeechPcmAdapter(16_000, 1, false, 1_000_000, 1_004_000, {}, bins::accept)
        try {
            pcm.accept(mono(32) { if (it < 16) 32000 else -300 }, 999_000)
            pcm.accept(mono(48) { when (it) { in 0..15 -> -1300; in 16..31 -> 721; else -> -32768 } }, 1_002_000)
            pcm.finish()
        } finally { pcm.close() }
        val result = requireNotNull(bins.finish())
        assertEquals(listOf(300, 0, 1300, 721), (0 until result.binCount).map(result::magnitudeAt))
        assertEquals(1_002L, requireNotNull(result.peakSourceMs))
    }
}
