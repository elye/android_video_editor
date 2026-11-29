package dev.pocketcut.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

/** Fixed-scale film-time ruler. Cards still select even very short clips between sampled ticks. */
class ReviewRuler(clips: List<VideoClip>, zoom: Int) {
    private val clips = clips.toList()
    private val starts = DoubleArray(clips.size)
    private val totalMs: Double
    val stepMs: Long
    val count: Int
    init {
        require(zoom in listOf(1, 2, 4, 8))
        var time = 0.0
        clips.forEachIndexed { i, clip -> starts[i] = time; time += clip.outputDurationExactMs }
        totalMs = time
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
        val result = starts.binarySearch(film.toDouble())
        val i = if (result >= 0) result else -result - 2
        val clip = clips[i]
        val relative = ((film - starts[i]) * clip.speed).roundToLong().coerceIn(0, clip.sourceSpanMs - 1)
        return Mark(clip, i, film, clip.trimStartMs + relative, ((totalMs - film) / stepMs).coerceIn(0.0, 1.0).toFloat())
    }
    fun indexAt(filmMs: Long): Int = floor(filmMs.coerceAtLeast(0) / stepMs.toDouble()).toInt().coerceIn(0, maxOf(0, count - 1))
}
