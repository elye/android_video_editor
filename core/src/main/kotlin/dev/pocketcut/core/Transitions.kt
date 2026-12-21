package dev.pocketcut.core

import kotlinx.serialization.Serializable

@Serializable
enum class TransitionKind(val label: String) {
    NONE("Cut"), FADE_BLACK("Fade through black"), FADE_WHITE("Fade through white"), CROSS_DISSOLVE("Cross dissolve"),
}

@Serializable
data class TransitionSpec(val kind: TransitionKind = TransitionKind.NONE, val durationMs: Long = 600) {
    fun validate() { require(durationMs in 100..3_000L) { "Transition duration must be between 0.1 and 3 seconds" } }
}

/** Linear-light color mix: output RGB = input RGB * retain + whiteOffset. */
data class TransitionBlend(val retain: Float = 1f, val whiteOffset: Float = 0f)
data class TransitionWindow(val centerMs: Double, val halfDurationMs: Double, val kind: TransitionKind)

/** Dips do not overlap clips or alter film duration. At most half of either clip is faded. */
class TransitionTimeline(project: Project) {
    val clipStartsMs: List<Double>
    val windows: List<TransitionWindow>
    init {
        clipStartsMs = FilmLayout(project.clips).entries.map { it.startMs }
        windows = project.clips.zipWithNext().mapIndexedNotNull { index, (left, right) ->
            val spec = left.transitionToNext
            spec.validate()
            if (spec.kind == TransitionKind.NONE || spec.kind == TransitionKind.CROSS_DISSOLVE) null else TransitionWindow(
                centerMs = clipStartsMs[index + 1],
                halfDurationMs = minOf(spec.durationMs / 2.0, left.outputDurationExactMs / 2, right.outputDurationExactMs / 2),
                kind = spec.kind,
            )
        }
    }

    fun blendAt(projectPositionMs: Double): TransitionBlend {
        val window = windows.firstOrNull { projectPositionMs >= it.centerMs - it.halfDurationMs && projectPositionMs <= it.centerMs + it.halfDurationMs }
            ?: return TransitionBlend()
        val amount = (1.0 - kotlin.math.abs(projectPositionMs - window.centerMs) / window.halfDurationMs).coerceIn(0.0, 1.0).toFloat()
        val whiteOffset = when (window.kind) {
            TransitionKind.FADE_BLACK -> 0f
            TransitionKind.FADE_WHITE -> amount
            TransitionKind.NONE, TransitionKind.CROSS_DISSOLVE -> error("Only color dips have fade windows")
        }
        return TransitionBlend(1f - amount, whiteOffset)
    }
}
