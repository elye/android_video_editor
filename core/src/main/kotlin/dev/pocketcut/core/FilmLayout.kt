package dev.pocketcut.core

import kotlin.math.roundToLong

/** The authoritative output-time placement. Trims remain in source milliseconds. */
class FilmLayout(clips: List<VideoClip>) {
    data class Entry(
        val clipIndex: Int,
        val startMs: Double,
        val endMs: Double,
        val incomingOverlapMs: Double,
        val outgoingOverlapMs: Double,
        val lane: Int,
    ) {
        fun contains(timeMs: Double) = timeMs >= startMs && timeMs < endMs
        fun gainAt(timeMs: Double): Float {
            if (!contains(timeMs)) return 0f
            val fadeIn = if (incomingOverlapMs > 0) (timeMs - startMs) / incomingOverlapMs else 1.0
            val fadeOut = if (outgoingOverlapMs > 0) (endMs - timeMs) / outgoingOverlapMs else 1.0
            return minOf(fadeIn, fadeOut, 1.0).coerceAtLeast(0.0).toFloat()
        }
    }

    val entries: List<Entry>
    val durationExactMs: Double
    val durationMs: Long get() = durationExactMs.roundToLong()
    val hasOverlaps: Boolean get() = entries.any { it.outgoingOverlapMs > 0 }

    init {
        val overlaps = clips.zipWithNext { left, right ->
            val transition = left.transitionToNext
            transition.validate()
            if (transition.kind == TransitionKind.CROSS_DISSOLVE)
                minOf(transition.durationMs.toDouble(), left.outputDurationExactMs / 2, right.outputDurationExactMs / 2)
            else 0.0
        }
        var start = 0.0
        var lane = 0
        entries = clips.mapIndexed { index, clip ->
            val incoming = overlaps.getOrElse(index - 1) { 0.0 }
            val outgoing = overlaps.getOrElse(index) { 0.0 }
            start -= incoming
            if (incoming > 0) lane = 1 - lane
            Entry(index, start, start + clip.outputDurationExactMs, incoming, outgoing, lane).also { start = it.endMs }
        }
        durationExactMs = entries.lastOrNull()?.endMs ?: 0.0
    }

    /** The incoming clip owns selection/thumbnail sampling during an overlap; both remain editable. */
    fun entryAt(timeMs: Double): Entry? = entries.lastOrNull { it.contains(timeMs) }
}
