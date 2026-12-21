package dev.pocketcut.core

import kotlin.math.ceil
import kotlin.math.roundToLong

/** Maps film time into trimmed source intervals, including both inputs of a dissolve. */
class FilmClock(clips: List<VideoClip>) {
    private val clips = clips.toList()
    private val layout = FilmLayout(clips)
    internal val durationExactMs: Double get() = layout.durationExactMs

    /** First integer film tick in this clip, never a tick in the preceding clip. */
    fun startMs(clipId: String): Long? {
        if (clipId.isBlank()) return null
        val i = clips.indexOfFirst { it.id == clipId }
        return if (i < 0) null else ceil(layout.entries[i].startMs).toLong()
    }

    /** Source milliseconds since trim start while the selected clip contributes at [filmMs]. */
    fun relativeSourceMs(clipId: String, filmMs: Long): Long? {
        if (clipId.isBlank()) return null
        val index = clips.indexOfFirst { it.id == clipId }
        val entry = layout.entries.getOrNull(index)?.takeIf { it.contains(filmMs.toDouble()) } ?: return null
        return relativeSourceMs(entry, filmMs)
    }

    /** The last frame stays on screen when the player reports the exclusive end tick. */
    fun displayedClip(filmMs: Long): VideoClip? = positionAt(filmMs)?.clip
        ?: clips.lastOrNull()?.takeIf { filmMs >= durationExactMs }

    internal data class Position(val clip: VideoClip, val clipIndex: Int, val relativeSourceMs: Long)

    internal fun positionAt(filmMs: Long): Position? {
        val entry = layout.entryAt(filmMs.toDouble()) ?: return null
        return Position(clips[entry.clipIndex], entry.clipIndex, relativeSourceMs(entry, filmMs))
    }

    private fun relativeSourceMs(entry: FilmLayout.Entry, filmMs: Long): Long {
        val clip = clips[entry.clipIndex]
        return ((filmMs - entry.startMs) * clip.speed).roundToLong().coerceIn(0, clip.sourceSpanMs - 1)
    }
}
