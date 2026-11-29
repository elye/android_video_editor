package dev.pocketcut.core

import kotlinx.serialization.Serializable

/** Focus is a fraction of the available crop: -1 is left/top, +1 is right/bottom. */
@Serializable
data class MotionKeyframe(val sourceMs: Long, val zoom: Float = 1f, val focusX: Float = 0f, val focusY: Float = 0f) {
    internal fun validate(sourceDurationMs: Long) {
        require(sourceMs in 0..sourceDurationMs) { "Motion keyframes must be inside the source" }
        require(zoom in 1f..3f && focusX in -1f..1f && focusY in -1f..1f) { "Invalid motion zoom or focus" }
    }
}

@Serializable
enum class MotionCurve(val label: String) { LINEAR("Linear"), EASE_IN_OUT("Ease in/out") }

/** A uniform scale plus translation in normalized device coordinates (positive Y is up). */
data class MotionTransform(val zoom: Float = 1f, val translateX: Float = 0f, val translateY: Float = 0f) {
    companion object { val IDENTITY = MotionTransform() }
}

/** Keep the same source-time anchors through trims, splits, range deletion and speed changes. */
@Serializable
data class ClipMotion(val start: MotionKeyframe, val end: MotionKeyframe, val curve: MotionCurve = MotionCurve.LINEAR) {
    fun validate(sourceDurationMs: Long) {
        start.validate(sourceDurationMs); end.validate(sourceDurationMs)
        require(end.sourceMs > start.sourceMs) { "The last motion keyframe must follow the first" }
    }

    /** Outside the two anchors, hold the nearest keyframe. No frame history is needed for seeking. */
    fun atSourceMs(sourceMs: Double): MotionTransform {
        val progress = ((sourceMs - start.sourceMs) / (end.sourceMs - start.sourceMs)).coerceIn(0.0, 1.0)
        val t = when (curve) {
            MotionCurve.LINEAR -> progress
            MotionCurve.EASE_IN_OUT -> progress * progress * (3 - 2 * progress)
        }.toFloat()
        fun lerp(a: Float, b: Float) = a + (b - a) * t
        // Interpolate translations, not the product of interpolated zoom and focus. This gives
        // genuinely straight camera motion for LINEAR, and never exposes outside the fitted canvas.
        return MotionTransform(
            lerp(start.zoom, end.zoom),
            lerp((1 - start.zoom) * start.focusX, (1 - end.zoom) * end.focusX),
            lerp((start.zoom - 1) * start.focusY, (end.zoom - 1) * end.focusY),
        )
    }
}

enum class MotionPreset(val label: String) {
    ZOOM_IN("Zoom in"), ZOOM_OUT("Zoom out"), PAN_RIGHT("Pan right"), PAN_LEFT("Pan left");

    /** New presets span the *current* trim, not every future edit to the source. */
    fun on(clip: VideoClip): ClipMotion {
        val start = MotionKeyframe(clip.trimStartMs)
        val end = MotionKeyframe(clip.trimEndMs)
        return when (this) {
            ZOOM_IN -> ClipMotion(start, end.copy(zoom = 1.5f))
            ZOOM_OUT -> ClipMotion(start.copy(zoom = 1.5f), end)
            PAN_RIGHT -> ClipMotion(start.copy(zoom = 1.5f, focusX = -1f), end.copy(zoom = 1.5f, focusX = 1f))
            PAN_LEFT -> ClipMotion(start.copy(zoom = 1.5f, focusX = 1f), end.copy(zoom = 1.5f, focusX = -1f))
        }
    }
}

/** Film preview/export receive a single project clock *after* speed mapping, not per-item GL time. */
class ClipMotionTimeline(project: Project) {
    private val clips = project.clips
    private val startsMs = DoubleArray(clips.size)
    private val durationMs: Double
    init {
        var timeMs = 0.0
        clips.forEachIndexed { index, clip -> startsMs[index] = timeMs; timeMs += clip.outputDurationExactMs }
        durationMs = timeMs
    }

    fun clipIndexAtProjectMs(projectMs: Double): Int {
        if (projectMs < 0 || projectMs >= durationMs || !projectMs.isFinite()) return -1
        val result = startsMs.binarySearch(projectMs)
        return if (result >= 0) result else -result - 2
    }

    fun atProjectMs(projectMs: Double): MotionTransform {
        val index = clipIndexAtProjectMs(projectMs)
        val clip = clips.getOrNull(index) ?: return MotionTransform.IDENTITY
        return clip.motion?.atSourceMs(clip.trimStartMs + (projectMs - startsMs[index]) * clip.speed) ?: MotionTransform.IDENTITY
    }
}
