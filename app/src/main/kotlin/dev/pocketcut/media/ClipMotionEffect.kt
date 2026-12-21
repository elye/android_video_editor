package dev.pocketcut.media

import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlMatrixTransformation
import dev.pocketcut.core.ClipMotionTimeline
import dev.pocketcut.core.MotionTransform
import dev.pocketcut.core.VideoClip

/** Transform the fitted canvas without changing its dimensions. Matrices are OpenGL column-major. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class ClipMotionEffect private constructor(private val atTimeUs: (Long) -> MotionTransform) : GlMatrixTransformation {
    override fun getGlMatrixArray(presentationTimeUs: Long): FloatArray {
        val pose = atTimeUs(presentationTimeUs)
        return floatArrayOf(
            pose.zoom, 0f, 0f, 0f,
            0f, pose.zoom, 0f, 0f,
            0f, 0f, 1f, 0f,
            pose.translateX, pose.translateY, 0f, 1f,
        )
    }

    companion object {
        fun forFilm(timeline: ClipMotionTimeline) = ClipMotionEffect { us -> timeline.atProjectMs(us / 1_000.0) }

        fun forInput(clip: VideoClip, startMs: Double) = ClipMotionEffect { us ->
            requireNotNull(clip.motion).atSourceMs(clip.trimStartMs + (us / 1_000.0 - startMs) * clip.speed)
        }

        fun forSelectedClip(clip: VideoClip): ClipMotionEffect {
            val motion = requireNotNull(clip.motion)
            val spanUs = clip.sourceSpanMs * 1_000L
            // ExoPlayer plays a single clipped item at its playback speed. GL timestamps advance
            // in clipped source time, NOT sped-up output time. A seamless repeat can continue the
            // renderer clock instead of zeroing it; each lap spans exactly the clipped source range.
            return ClipMotionEffect { us -> motion.atSourceMs(clip.trimStartMs + us.coerceAtLeast(0L) % spanUs / 1_000.0) }
        }
    }
}
