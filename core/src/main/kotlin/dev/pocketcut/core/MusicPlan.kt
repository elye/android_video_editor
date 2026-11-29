package dev.pocketcut.core

/** Finite, explicitly clipped repeats keep music from extending the video and avoid per-loop fades. */
data class MusicSegment(val sourceStartMs: Long, val sourceEndMs: Long, val offsetInBedMs: Long) {
    val durationMs: Long get() = sourceEndMs - sourceStartMs
}

data class MusicPlan(val startAtMs: Long, val durationMs: Long, val segments: List<MusicSegment>) {
    companion object {
        const val MAX_SEGMENTS = 1_000
        /** Single-clip convenience; playback timing always comes from the same playlist planner. */
        fun create(music: MusicTrack, projectDurationMs: Long): MusicPlan =
            MusicTimeline.create(listOf(music), projectDurationMs).single().plan
    }
}

data class PlacedMusic(val track: MusicTrack, val plan: MusicPlan, val envelope: MusicGain)

/** Clip fades follow the audible duration; transition ramps stay anchored to the source trim.
 * Cutting the film in the middle of a join truncates playback, not the join's time base.
 */
data class MusicGain(val durationMs: Long, val volume: Float, val fadeInMs: Long, val fadeOutMs: Long,
    val overlapInMs: Long = 0, val overlapOutMs: Long = 0, val trimSpanMs: Long = durationMs) {
    init {
        require(volume.isFinite() && volume in 0f..1f && durationMs >= 0)
        require(fadeInMs >= 0 && fadeOutMs >= 0 && overlapInMs >= 0 && overlapOutMs >= 0)
    }
    fun at(positionMs: Double): Float {
        val gain = AudioEnvelope.gainAt(positionMs, durationMs, volume, fadeInMs, fadeOutMs)
        val incoming = if (overlapInMs == 0L) 1.0 else (positionMs / overlapInMs).coerceIn(0.0, 1.0)
        val outgoing = if (overlapOutMs == 0L) 1.0 else ((trimSpanMs - positionMs) / overlapOutMs).coerceIn(0.0, 1.0)
        return (gain * minOf(incoming, outgoing)).toFloat()
    }
}

/**
 * One placement per clip, in input order. A gap is relative to the preceding natural trim end;
 * clipping the film never collapses later off-film placements onto its end. Only the last clip
 * may repeat. Segment offsets and fade positions are relative to the clip's entire audible bed.
 *
 * A zero-gap join can overlap by at most half of either trim, independent of the film length.
 * The two linear transition ramps are complementary before each clip's own gain/fades are
 * applied. Only rendering is cropped to the film. All playback intervals are half-open.
 */
object MusicTimeline {
    fun create(tracks: List<MusicTrack>, filmDurationMs: Long): List<PlacedMusic> {
        require(filmDurationMs >= 0) { "Film duration cannot be negative" }
        tracks.validateMusicTracks()
        val spans = tracks.map {
            requireNotNull(it.trimEndMs) { "Reopen or replace the music to read its duration" } - it.trimStartMs
        }
        var nextBaseMs = 0L
        var incomingMs = 0L
        var segmentBudget = MusicPlan.MAX_SEGMENTS
        return tracks.mapIndexed { i, track ->
            val start = nextBaseMs + track.startAtMs
            val span = spans[i]
            val end = start + span
            val remaining = (filmDurationMs - start).coerceAtLeast(0)
            val duration = if (i == tracks.lastIndex && track.loop) remaining else minOf(span, remaining)
            val outgoingMs = if (i < tracks.lastIndex && tracks[i + 1].startAtMs == 0L) {
                minOf(track.crossfadeToNextMs, span / 2, spans[i + 1] / 2)
            } else 0L

            val count = if (duration == 0L) 0L else (duration - 1) / span + 1
            require(count <= segmentBudget) {
                "Music exceeds ${MusicPlan.MAX_SEGMENTS} segments. Choose a longer music range or turn off looping."
            }
            segmentBudget -= count.toInt()
            val segments = List(count.toInt()) { n ->
                val offset = n * span
                MusicSegment(track.trimStartMs, track.trimStartMs + minOf(span, duration - offset), offset)
            }
            val plan = MusicPlan(start, duration, segments)
            // Ceil to whole ms: AudioEnvelope applies the exact half-ms cap for odd lengths.
            val half = duration / 2 + duration % 2
            val envelope = MusicGain(duration, track.volume, minOf(track.fadeInMs, half), minOf(track.fadeOutMs, half),
                incomingMs, outgoingMs, span)
            incomingMs = outgoingMs
            nextBaseMs = end - outgoingMs
            PlacedMusic(track, plan, envelope)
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
