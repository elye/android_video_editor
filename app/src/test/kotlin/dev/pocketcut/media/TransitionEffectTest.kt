package dev.pocketcut.media

import androidx.media3.common.util.UnstableApi
import dev.pocketcut.core.*
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class TransitionEffectTest {
    private fun project(kind: TransitionKind = TransitionKind.FADE_BLACK) = Project(clips = listOf(
        VideoClip(uri = "content://video/1", name = "First", sourceDurationMs = 10_000,
            trimStartMs = 2_000, trimEndMs = 6_000, speed = 2f, transitionToNext = TransitionSpec(kind, 1_000)),
        VideoClip(uri = "content://video/2", name = "Second", sourceDurationMs = 10_000),
    ))
    @Test fun blackMatrixPreservesAlphaAndZeroesColorAtBoundary() {
        val matrix = TransitionEffect(TransitionTimeline(project())).getMatrix(2_000_000, false)
        assertEquals(0f, matrix[0], 0f); assertEquals(0f, matrix[5], 0f); assertEquals(0f, matrix[10], 0f)
        assertEquals(0f, matrix[12], 0f); assertEquals(1f, matrix[15], 0f)
    }
    @Test fun whiteMatrixUsesCorrectColumnMajorOffsets() {
        val matrix = TransitionEffect(TransitionTimeline(project(TransitionKind.FADE_WHITE))).getMatrix(2_000_000, false)
        assertEquals(0f, matrix[0], 0f)
        assertEquals(1f, matrix[12], 0f); assertEquals(1f, matrix[13], 0f); assertEquals(1f, matrix[14], 0f)
        assertEquals(1f, matrix[15], 0f)
    }
    @Test fun previewSourceTimeMapsToSameOutputFrameAtSpeed() {
        val timeline = TransitionTimeline(project())
        val export = TransitionEffect(timeline)
        val preview = TransitionEffect(timeline, timeline.clipStartsMs[0], previewSpeed = 2f)
        assertArrayEquals(export.getMatrix(1_750_000, false), preview.getMatrix(3_500_000, false), 0f)
    }
    @Test fun secondClipPreviewUsesItsProjectOffsetAndSupportsSeeking() {
        val timeline = TransitionTimeline(project())
        val preview = TransitionEffect(timeline, timeline.clipStartsMs[1])
        assertEquals(0.5f, preview.getMatrix(250_000, false)[0], 0f)
        assertEquals(1f, preview.getMatrix(5_000_000, false)[0], 0f)
        assertEquals(0f, preview.getMatrix(0, false)[0], 0f)
    }
}
