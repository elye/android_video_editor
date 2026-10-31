package dev.pocketcut.media

import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix
import dev.pocketcut.core.TransitionTimeline

/** Composition effects receive output time; ExoPlayer preview receives clipped source time. */
@androidx.annotation.OptIn(UnstableApi::class)
class TransitionEffect(
    private val timeline: TransitionTimeline,
    private val clipStartMs: Double = 0.0,
    private val previewSpeed: Float = 1f,
) : RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        val blend = timeline.blendAt(clipStartMs + presentationTimeUs / 1_000.0 / previewSpeed)
        return floatArrayOf(
            blend.retain, 0f, 0f, 0f,
            0f, blend.retain, 0f, 0f,
            0f, 0f, blend.retain, 0f,
            blend.whiteOffset, blend.whiteOffset, blend.whiteOffset, 1f,
        )
    }
}
