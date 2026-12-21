package dev.pocketcut.media

import androidx.media3.common.util.UnstableApi
import dev.pocketcut.core.*
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class DissolveCompositorSettingsTest {
    private val clips = List(3) { index -> VideoClip(uri = "content://fixture/$index", name = "$index", sourceDurationMs = 4_000,
        transitionToNext = TransitionSpec(TransitionKind.CROSS_DISSOLVE, 1_000)) }
    private val layout = FilmLayout(clips)
    private val compositor = DissolveCompositorSettings(layout, OutputSettings())

    @Test fun sourceOverWeightsSumToOneForBothLaneDirections() {
        for (start in listOf(3_000.0, 6_000.0)) for (fraction in listOf(0.0, 0.25, 0.5, 0.75, 0.999)) {
            val time = start + 1_000 * fraction
            val top = compositor.alphaAt(0, time)
            val bottomContribution = compositor.alphaAt(1, time) * (1 - top)
            assertEquals(1f, top + bottomContribution, 0.00001f)
            assertEquals(layout.entries.first { it.lane == 0 && it.contains(time) }.gainAt(time), top, 0f)
            assertEquals(layout.entries.first { it.lane == 1 && it.contains(time) }.gainAt(time), bottomContribution, 0.00001f)
        }
        assertEquals(0f, compositor.alphaAt(0, 5_000.0), 0f)
        assertEquals(1f, compositor.alphaAt(1, 5_000.0), 0f)
        assertEquals(0f, compositor.alphaAt(1, 8_000.0), 0f)
    }

    @Test fun perInputMotionKeepsBothSourcesMovingInsideOverlapIncludingBackwardSeek() {
        val first = clips[0].copy(trimStartMs = 500, speed = 2f,
            motion = ClipMotion(MotionKeyframe(500), MotionKeyframe(4_000, 3f)))
        val second = clips[1].copy(trimStartMs = 1_000, speed = 0.5f,
            motion = ClipMotion(MotionKeyframe(1_000, 3f), MotionKeyframe(4_000)))
        val entries = FilmLayout(listOf(first, second)).entries
        val left = ClipMotionEffect.forInput(first, entries[0].startMs)
        val right = ClipMotionEffect.forInput(second, entries[1].startMs)
        for (time in listOf(1_500_000L, 1_000_000L, 1_650_000L)) {
            assertEquals(first.motion!!.atSourceMs(first.trimStartMs + time / 1_000.0 * first.speed).zoom,
                left.getGlMatrixArray(time)[0], 0.00001f)
            assertEquals(second.motion!!.atSourceMs(second.trimStartMs + (time / 1_000.0 - entries[1].startMs) * second.speed).zoom,
                right.getGlMatrixArray(time)[0], 0.00001f)
        }
    }
}
