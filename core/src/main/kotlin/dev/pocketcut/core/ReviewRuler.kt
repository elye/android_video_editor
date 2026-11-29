package dev.pocketcut.core

import kotlin.math.ceil
import kotlin.math.floor

/** Fixed-scale film-time ruler. Cards still select even very short clips between sampled ticks. */
class ReviewRuler(clips: List<VideoClip>, zoom: Int) {
    private val clock = FilmClock(clips)
    private val totalMs = clock.durationExactMs
    val stepMs: Long
    val count: Int
    init {
        require(zoom in listOf(1, 2, 4, 8))
        // Ordinary projects: 8s per four cells at 1×. Very long films use coarser bins;
        // never allocate per frame or create millions of lazy-list items.
        val baseline = maxOf(8L, minOf(2_000L, ceil(totalMs / 4 / 8).toLong() * 8), ceil(totalMs / 2_048 / 8).toLong() * 8)
        stepMs = baseline / zoom
        count = ceil(totalMs / stepMs).toInt()
    }
    data class Mark(val clip: VideoClip, val clipIndex: Int, val filmMs: Long, val sourceMs: Long, val widthFraction: Float)
    fun mark(index: Int): Mark {
        require(index in 0 until count)
        val film = index * stepMs
        val (clip, clipIndex, relative) = checkNotNull(clock.positionAt(film))
        return Mark(clip, clipIndex, film, clip.trimStartMs + relative, ((totalMs - film) / stepMs).coerceIn(0.0, 1.0).toFloat())
    }
    fun indexAt(filmMs: Long): Int = floor(filmMs.coerceAtLeast(0) / stepMs.toDouble()).toInt().coerceIn(0, maxOf(0, count - 1))
}
