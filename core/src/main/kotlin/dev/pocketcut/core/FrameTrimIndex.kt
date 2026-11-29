package dev.pocketcut.core

/** Transient video sample index, not project state. Entries are in presentation (not decode) order. */
class FrameTrimIndex private constructor(private val ptsUs: LongArray, val sourceDurationMs: Long) {
    val size: Int get() = ptsUs.size
    fun presentationTimeUs(frame: Int): Long = ptsUs[frame]

    /** Frame shown at the source time, restricted to retained sample starts when possible. */
    fun inspectAt(sourceMs: Long, trimStartMs: Long, trimEndMs: Long): Int {
        require(trimStartMs >= 0 && trimEndMs <= sourceDurationMs && trimStartMs < trimEndMs)
        val at = sourceMs.coerceIn(trimStartMs, trimEndMs) * 1_000
        val displayed = (lowerBound(at + 1) - 1).coerceIn(ptsUs.indices)
        val firstKept = lowerBound(trimStartMs * 1_000)
        val afterLastKept = lowerBound(trimEndMs * 1_000)
        return if (firstKept < afterLastKept) displayed.coerceIn(firstKept, afterLastKept - 1) else displayed
    }

    private fun lowerBound(timeUs: Long): Int = ptsUs.binarySearch(timeUs).let { if (it >= 0) it else -it - 1 }

    // To keep frame i as the first, the millisecond cut must be > PTS[i-1] and <= PTS[i].
    // Flooring (not rounding or ceiling) is the nearest such cut, unless no integer ms exists.
    private fun before(frame: Int): Long? {
        val ms = ptsUs[frame] / 1_000
        return ms.takeIf { frame == 0 || ptsUs[frame - 1] < ms * 1_000 }
    }

    /** Inclusive start that keeps this exact sample. Null if indistinguishable or too short. */
    fun startMsFor(frame: Int, existingEndMs: Long): Long? = before(frame)?.takeIf {
        existingEndMs in 0..sourceDurationMs && existingEndMs - it >= MIN_CLIP_MS && ptsUs[frame] < existingEndMs * 1_000
    }

    /** Exclusive end *after* this sample: before the next presentation, or at source end. */
    fun endMsFor(frame: Int, existingStartMs: Long): Long? {
        if (existingStartMs !in 0..sourceDurationMs || ptsUs[frame] < existingStartMs * 1_000) return null
        val end = if (frame == ptsUs.lastIndex) sourceDurationMs else before(frame + 1) ?: return null
        return end.takeIf { it - existingStartMs >= MIN_CLIP_MS }
    }

    companion object {
        const val MAX_DURATION_MS = 30 * 60 * 1_000L
        const val MAX_SAMPLES = 100_000

        /** Reads only timestamp metadata. Never expose a partial index on EOF errors, limits or cancellation. */
        fun read(sourceDurationMs: Long, checkpoint: () -> Unit = {}, nextPtsUs: () -> Long?): FrameTrimIndex {
            require(sourceDurationMs in MIN_CLIP_MS..MAX_DURATION_MS) { "Frame trim supports sources from 0.1 seconds to 30 minutes." }
            var times = LongArray(256)
            var count = 0
            while (true) {
                checkpoint()
                val pts = nextPtsUs() ?: break
                require(count < MAX_SAMPLES) { "Frame trim supports at most 100,000 video samples." }
                require(pts >= 0 && pts < sourceDurationMs * 1_000) { "Video timestamps fall outside the source duration." }
                if (count == times.size) times = times.copyOf(minOf(times.size * 2, MAX_SAMPLES))
                times[count++] = pts
            }
            require(count > 0) { "No video samples to inspect." }
            val sorted = times.copyOf(count).apply { sort() }
            checkpoint()
            require((1 until count).none { sorted[it - 1] == sorted[it] }) { "Several video samples have the same timestamp; frame trim is unavailable." }
            return FrameTrimIndex(sorted, sourceDurationMs)
        }
    }
}
