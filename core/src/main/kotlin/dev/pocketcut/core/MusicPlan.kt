package dev.pocketcut.core

/** Finite, explicitly clipped repeats keep music from extending the video and avoid per-loop fades. */
data class MusicSegment(val sourceStartMs: Long, val sourceEndMs: Long, val offsetInBedMs: Long) {
    val durationMs: Long get() = sourceEndMs - sourceStartMs
}

data class MusicPlan(val startAtMs: Long, val durationMs: Long, val segments: List<MusicSegment>) {
    companion object {
        const val MAX_SEGMENTS = 1_000
        fun create(music: MusicTrack, projectDurationMs: Long): MusicPlan {
            music.validate()
            val end = requireNotNull(music.trimEndMs) { "Reopen or replace the music to read its duration" }
            val span = end - music.trimStartMs
            val remaining = (projectDurationMs - music.startAtMs).coerceAtLeast(0)
            val duration = if (music.loop) remaining else minOf(remaining, span)
            val count = if (duration == 0L) 0 else (duration - 1) / span + 1
            require(count <= MAX_SEGMENTS) { "Music would repeat more than $MAX_SEGMENTS times. Choose a longer music range or turn off looping." }
            var offset = 0L
            val segments = buildList {
                repeat(count.toInt()) {
                    val segmentDuration = minOf(span, duration - offset)
                    add(MusicSegment(music.trimStartMs, music.trimStartMs + segmentDuration, offset))
                    offset += segmentDuration
                }
            }
            return MusicPlan(music.startAtMs, duration, segments)
        }
    }
}

/** Shared DSP/preview math. Long fades are independently shortened to half of the audible bed. */
object AudioEnvelope {
    fun gainAt(positionMs: Double, durationMs: Long, volume: Float, fadeInMs: Long, fadeOutMs: Long): Float {
        if (durationMs <= 0 || positionMs < 0 || positionMs >= durationMs) return 0f
        val fadeIn = minOf(fadeInMs.toDouble(), durationMs / 2.0)
        val fadeOut = minOf(fadeOutMs.toDouble(), durationMs / 2.0)
        val inGain = if (fadeIn == 0.0) 1.0 else (positionMs / fadeIn).coerceIn(0.0, 1.0)
        val outGain = if (fadeOut == 0.0) 1.0 else ((durationMs - positionMs) / fadeOut).coerceIn(0.0, 1.0)
        return (volume * minOf(inGain, outGain)).toFloat()
    }
}

/** Exact millisecond entry; decimal seconds, at most three fractional digits. */
object TimeInput {
    fun parseSeconds(value: String): Long? {
        val text = value.trim()
        if (!text.matches(Regex("[0-9]{1,9}(\\.[0-9]{1,3})?"))) return null
        return runCatching { text.toBigDecimal().movePointRight(3).longValueExact() }.getOrNull()
    }
    fun seconds(ms: Long): String = java.math.BigDecimal.valueOf(ms, 3).stripTrailingZeros().toPlainString()
}
