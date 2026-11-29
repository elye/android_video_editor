package dev.pocketcut.media

import androidx.media3.common.util.UnstableApi
import dev.pocketcut.core.*
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class ClipMotionEffectTest {
    private val clip = VideoClip(uri = "content://fixture/a", name = "A", sourceDurationMs = 5_000,
        trimStartMs = 1_000, trimEndMs = 3_000, speed = 2f,
        motion = ClipMotion(MotionKeyframe(1_000), MotionKeyframe(3_000, 3f, 1f, 0.5f)))

    @Test fun selectedAndGlobalClockProduceTheSameColumnMajorMatrixAfterAClip() {
        val lead = clip.copy(id = "lead", trimEndMs = 2_501, motion = null) // exactly 750.5ms of output
        val film = ClipMotionEffect.forFilm(ClipMotionTimeline(Project(clips = listOf(lead, clip))))
        val preview = ClipMotionEffect.forSelectedClip(clip)
        for (us in listOf(0L, 1_500_000L, 300_000L, 1_999_998L)) {
            assertArrayEquals(film.getGlMatrixArray(750_500L + us / 2), preview.getGlMatrixArray(us), 0.00001f)
        }
        val expected = floatArrayOf(2f,0f,0f,0f, 0f,2f,0f,0f, 0f,0f,1f,0f, -1f,0.5f,0f,1f)
        assertArrayEquals(expected, preview.getGlMatrixArray(1_000_000L), 0f)
        assertEquals(1f, film.getGlMatrixArray(750_499L)[0], 0f)
    }

    @Test fun repeatedClipUsesTheSameSourceFramesRatherThanHoldingTheEnd() {
        val preview = ClipMotionEffect.forSelectedClip(clip)
        assertArrayEquals(preview.getGlMatrixArray(100_000), preview.getGlMatrixArray(4_100_000), 0f)
    }
}
