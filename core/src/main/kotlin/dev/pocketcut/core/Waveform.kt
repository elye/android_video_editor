package dev.pocketcut.core

import kotlin.math.abs

/** Peak magnitudes (0..32768) of the mono PCM in equal-width time bins. No PCM is retained. */
class WaveformEnvelope internal constructor(
    private val peaks: IntArray,
    val peakMagnitude: Int,
    /** Source time of the first largest sample, not the midpoint of its display bin. */
    val peakSourceMs: Long?,
) {
    val binCount: Int get() = peaks.size
    fun magnitudeAt(bin: Int): Int = peaks[bin]
}

/**
 * Consumes the decoder's already trimmed, gap-aligned mono PCM16 LE stream (16 kHz).
 * A short stream leaves the tail at zero; a resampler's extra tail never spills past the trim.
 */
class WaveformAccumulator(
    private val trimStartMs: Long,
    trimEndMs: Long,
    binCount: Int = 160,
) {
    companion object {
        const val MAX_DURATION_MS = 600_000L
        private const val FRAMES_PER_MS = 16
    }

    init {
        require(trimStartMs >= 0 && trimEndMs > trimStartMs)
        require(trimEndMs - trimStartMs <= MAX_DURATION_MS) { "Trim to 10 minutes or less to load a waveform." }
        require(binCount in 1..512)
    }

    private val frameCount = (trimEndMs - trimStartMs) * FRAMES_PER_MS
    private val peaks = IntArray(binCount)
    private var frame = 0L
    private var highest = 0
    private var highestAt: Long? = null

    fun accept(bytes: ByteArray, byteCount: Int) {
        require(byteCount in 0..bytes.size && byteCount % 2 == 0) { "Expected complete PCM16 samples" }
        var i = 0
        while (i < byteCount && frame < frameCount) {
            val sample = (bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xff)
            val magnitude = abs(sample) // Int also represents the magnitude of Short.MIN_VALUE.
            val bin = (frame * peaks.size / frameCount).toInt()
            if (magnitude > peaks[bin]) peaks[bin] = magnitude
            if (magnitude > highest) {
                highest = magnitude
                highestAt = trimStartMs + frame / FRAMES_PER_MS
            }
            frame++
            i += 2
        }
    }

    /** No frames is different from decoded, digitally silent frames. */
    fun finish(): WaveformEnvelope? = if (frame == 0L) null else WaveformEnvelope(peaks.copyOf(), highest, highestAt)
}
