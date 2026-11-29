package dev.pocketcut.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.*
import org.junit.Test

class WaveformAccumulatorTest {
    private fun samples(n: Int, at: (Int) -> Int): ByteArray = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
        repeat(n) { putShort(at(it).toShort()) }
    }.array()

    @Test fun `signed peaks belong to half open bins in source time`() {
        val bins = WaveformAccumulator(52_010, 52_014, 4) // 64 frames, 16 per bin.
        val pcm = samples(64) { when (it) {
            15 -> 32767; 16 -> -32768; 31 -> -32; 32 -> 258; 63 -> -500; else -> 0
        } }
        // Split a bin across chunks. The supplied length, not reuse-buffer capacity, is authoritative.
        bins.accept(pcm, 30)
        pcm.copyOfRange(30, pcm.size).let { bins.accept(it, it.size) }
        val result = assertNotNull(bins.finish())
        assertEquals(listOf(32767, 32768, 258, 500), (0 until result.binCount).map(result::magnitudeAt))
        assertEquals(32768, result.peakMagnitude)
        assertEquals(52_011L, result.peakSourceMs)
    }

    @Test fun `resampler tail cannot become peak or appear beyond the trim`() {
        val bins = WaveformAccumulator(500, 502, 2)
        val pcm = samples(45) { if (it >= 32) -32768 else if (it == 0 || it == 16) -79 else 0 }
        bins.accept(pcm, pcm.size)
        val result = assertNotNull(bins.finish())
        assertEquals(79, result.peakMagnitude)
        assertEquals(500L, result.peakSourceMs) // A tie keeps the earliest occurrence.
        assertEquals(79, result.magnitudeAt(1))
    }

    @Test fun `short stream is not stretched and empty input differs from digital silence`() {
        val bins = WaveformAccumulator(0, 4, 4)
        bins.accept(byteArrayOf(), 0)
        assertNull(bins.finish())
        bins.accept(ByteArray(32), 32)
        val silent = assertNotNull(bins.finish())
        assertNull(silent.peakSourceMs)
        assertEquals(0, silent.peakMagnitude)
        val oneMs = samples(16) { 257 }
        bins.accept(oneMs, oneMs.size)
        val result = assertNotNull(bins.finish())
        assertEquals(listOf(0, 257, 0, 0), (0 until result.binCount).map(result::magnitudeAt))
        assertEquals(0, silent.magnitudeAt(1)) // Published results keep no mutable accumulator storage.
    }

    @Test fun `size limits and incomplete PCM fail before a misleading result`() {
        assertFailsWith<IllegalArgumentException> { WaveformAccumulator(1, 1) }
        assertFailsWith<IllegalArgumentException> { WaveformAccumulator(-1, 499) }
        assertFailsWith<IllegalArgumentException> { WaveformAccumulator(1_000, 601_001) }
        assertFailsWith<IllegalArgumentException> { WaveformAccumulator(0, 500, Int.MAX_VALUE) }
        val bins = WaveformAccumulator(1_000, 601_000)
        assertFailsWith<IllegalArgumentException> { bins.accept(byteArrayOf(1), 1) }
        assertFailsWith<IllegalArgumentException> { bins.accept(ByteArray(2), 4) }
        assertNull(bins.finish())
    }
}
