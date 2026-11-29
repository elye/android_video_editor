package dev.pocketcut.core

import kotlin.math.ceil
import kotlin.math.roundToLong

/** Maps whole film milliseconds into a snapshot of sequential, trimmed clips. */
class FilmClock(clips: List<VideoClip>) {
    private val clips = clips.toList()
    private val boundaries = DoubleArray(clips.size + 1).also { times ->
        clips.forEachIndexed { i, clip -> times[i + 1] = times[i] + clip.outputDurationExactMs }
    }
    internal val durationExactMs: Double get() = boundaries.last()

    /** First integer film tick in this clip, never a tick in the preceding clip. */
    fun startMs(clipId: String): Long? {
        if (clipId.isBlank()) return null
        val i = clips.indexOfFirst { it.id == clipId }
        return if (i < 0) null else ceil(boundaries[i]).toLong()
    }

    /** Source milliseconds since trim start, only while the selected clip owns [filmMs]. */
    fun relativeSourceMs(clipId: String, filmMs: Long): Long? {
        if (clipId.isBlank()) return null
        return positionAt(filmMs)?.takeIf { it.clip.id == clipId }?.relativeSourceMs
    }

    /** The last frame stays on screen when the player reports the exclusive end tick. */
    fun displayedClip(filmMs: Long): VideoClip? = positionAt(filmMs)?.clip
        ?: clips.lastOrNull()?.takeIf { filmMs >= durationExactMs }

    internal data class Position(val clip: VideoClip, val clipIndex: Int, val relativeSourceMs: Long)

    internal fun positionAt(filmMs: Long): Position? {
        if (filmMs < 0 || filmMs >= durationExactMs) return null
        val result = boundaries.binarySearch(filmMs.toDouble())
        val i = if (result >= 0) result else -result - 2
        val clip = clips[i]
        val relative = ((filmMs - boundaries[i]) * clip.speed).roundToLong().coerceIn(0, clip.sourceSpanMs - 1)
        return Position(clip, i, relative)
    }
}
