package dev.pocketcut.core

import kotlin.math.roundToLong

/** A bounded viewport, never a bitmap or layout as wide as the complete film. */
class EditWindow(val durationMs: Long, requestedCenterMs: Long, val spanMs: Long) {
    init { require(durationMs >= 0 && spanMs > 0) }
    private val left = (requestedCenterMs - spanMs / 2.0).coerceIn(0.0, maxOf(0.0, (durationMs - spanMs).toDouble()))
    val centerMs = (left + spanMs / 2.0).roundToLong()
    /** Apply a pan in viewport widths. Clamp before adding so reversing at an edge works immediately. */
    fun pannedCenter(fromMs: Double, widths: Double): Double {
        val half = spanMs / 2.0
        val last = maxOf(half, durationMs - half)
        return (fromMs.coerceIn(half, last) + widths * spanMs).coerceIn(half, last)
    }
    /** Readable 1/2/5 ticks. At most five labels across even when viewing the complete film. */
    val tickStepMs: Long get() {
        val target = (spanMs + 3) / 4
        var unit = 1L
        while (unit <= target / 10) unit *= 10
        return when { unit >= target -> unit; 2 * unit >= target -> 2 * unit; 5 * unit >= target -> 5 * unit; else -> 10 * unit }
    }
    fun fraction(ms: Long): Float = ((ms - left) / spanMs).toFloat()
    fun timeAt(fraction: Float): Long = (left + fraction * spanMs.toDouble()).roundToLong().coerceIn(0, durationMs)
    fun visible(start: Long, end: Long): ClosedFloatingPointRange<Float>? {
        val a = fraction(start).coerceIn(0f, 1f); val b = fraction(end).coerceIn(0f, 1f)
        return if (b > a) a..b else null
    }
}

enum class SegmentAction { SPLIT, TRIM_START, TRIM_END, REMOVE, MOVE }
data class SegmentResult(val project: Project, val selectedId: String?, val positionMs: Long)

/** Resolve a visible film tick against this snapshot before doing any source-coordinate edit. */
class SegmentEditor(private val project: Project, id: String?, positionMs: Long, clock: FilmClock = FilmClock(project.clips)) {
    private val index = project.clips.indexOfFirst { it.id == id }
    private val clip = project.clips.getOrNull(index)
    private val source = clip?.let { c -> clock.relativeSourceMs(c.id, positionMs)?.plus(c.trimStartMs) }

    fun can(action: SegmentAction, toIndex: Int = -1): Boolean {
        val c = clip ?: return false
        return when (action) {
            SegmentAction.REMOVE -> true
            SegmentAction.MOVE -> toIndex in project.clips.indices && toIndex != index
            SegmentAction.SPLIT -> source != null && project.clips.size < 200 &&
                source - c.trimStartMs >= MIN_CLIP_MS && c.trimEndMs - source >= MIN_CLIP_MS
            SegmentAction.TRIM_START -> source != null && source > c.trimStartMs && c.trimEndMs - source >= MIN_CLIP_MS
            SegmentAction.TRIM_END -> source != null && source - c.trimStartMs >= MIN_CLIP_MS && source < c.trimEndMs
        }
    }

    fun apply(action: SegmentAction, toIndex: Int = -1): SegmentResult {
        require(can(action, toIndex)) { "Select a segment and place the playhead inside it for this edit" }
        val c = requireNotNull(clip)
        val next = when (action) {
            SegmentAction.SPLIT -> Timeline.split(project, c.id, requireNotNull(source))
            SegmentAction.TRIM_START -> Timeline.trim(project, c.id, requireNotNull(source), c.trimEndMs)
            SegmentAction.TRIM_END -> Timeline.trim(project, c.id, c.trimStartMs, requireNotNull(source))
            SegmentAction.REMOVE -> Timeline.remove(project, c.id)
            SegmentAction.MOVE -> Timeline.move(project, c.id, toIndex - index)
        }
        val selected = when (action) {
            SegmentAction.SPLIT -> next.clips[index + 1] // Ready for the next cut without reselecting.
            SegmentAction.REMOVE -> next.clips.getOrNull(index) ?: next.clips.lastOrNull()
            else -> c
        }
        val clock = FilmClock(next.clips)
        val start = selected?.let { clock.startMs(it.id) } ?: 0L
        val seek = if (action == SegmentAction.TRIM_END) {
            val after = next.clips.getOrNull(index + 1)?.let { clock.startMs(it.id) } ?: next.durationMs
            (after - 1).coerceAtLeast(start)
        } else start
        return SegmentResult(next, selected?.id, seek)
    }
}
