package dev.pocketcut.core

import java.util.concurrent.CancellationException
import kotlin.test.*
import org.junit.Test

class FrameTrimIndexTest {
    private fun index(vararg times: Long, durationMs: Long = 1_000): FrameTrimIndex {
        val input = times.iterator()
        return FrameTrimIndex.read(durationMs) { if (input.hasNext()) input.nextLong() else null }
    }

    @Test fun `decode order B frames become presentation order without assuming a fixed FPS`() {
        val frames = index(0, 310_800, 120_750, 218_000, 808_999)
        assertEquals(listOf(0L, 120_750L, 218_000L, 310_800L, 808_999L), (0 until frames.size).map(frames::presentationTimeUs))
        assertEquals(2, frames.inspectAt(309, 0, 1_000))
        assertEquals(3, frames.inspectAt(311, 0, 1_000))
        assertEquals(4, frames.inspectAt(1_000, 0, 1_000))
    }

    @Test fun `floor selected start and next start not rounding or guessed frame duration`() {
        val frames = index(0, 120_750, 243_980, 600_010)
        assertEquals(120L, frames.startMsFor(1, 1_000))
        assertEquals(243L, frames.endMsFor(1, 0))
        assertEquals(1_000L, frames.endMsFor(3, 0))
        assertEquals(0L, frames.startMsFor(0, 1_000))
    }

    @Test fun `fractional samples in the same millisecond can be included together but not separated`() {
        val frames = index(25, 100_010, 100_999, 300_111)
        assertEquals(100L, frames.startMsFor(1, 1_000))
        assertNull(frames.endMsFor(1, 0))
        assertNull(frames.startMsFor(2, 1_000))
        assertEquals(300L, frames.endMsFor(2, 0))
    }

    @Test fun `retained interval is half open and keeps at least one hundred milliseconds`() {
        val frames = index(0, 99_700, 100_850, 200_911, 900_133)
        assertNull(frames.endMsFor(0, 0))
        assertEquals(100L, frames.endMsFor(1, 0))
        assertEquals(900L, frames.startMsFor(4, 1_000))
        assertNull(frames.startMsFor(4, 999))
        assertNull(frames.endMsFor(2, 101)) // selected PTS outside the fixed start
        assertNull(frames.startMsFor(3, 200))
        assertNull(frames.startMsFor(3, 1_001))
    }

    @Test fun `opening on a nonzero trim honors source start even when a fractional PTS follows it`() {
        val frames = index(0, 100_750, 200_000, 480_755, 720_333)
        assertEquals(1, frames.inspectAt(100, 100, 480))
        assertEquals(2, frames.inspectAt(200, 100, 480))
        assertEquals(2, frames.inspectAt(480, 100, 480))
        assertEquals(1, frames.inspectAt(200, 100, 200)) // exact exclusive end
    }

    @Test fun `source trims enter existing history as one reversible edit without retiming speed`() {
        val frames = index(0, 120_333, 315_777, 821_222)
        val clip = VideoClip(uri = "content://frame/test", name = "VFR", sourceDurationMs = 1_000, speed = 2f, trimEndMs = 821)
        val project = Project(clips = listOf(clip))
        val history = ProjectHistory(project)
        val next = Timeline.trim(project, clip.id, assertNotNull(frames.startMsFor(1, clip.trimEndMs)), clip.trimEndMs)
        history.apply(next)
        assertEquals(clip.copy(trimStartMs = 120), history.current.clips.single())
        assertEquals(project, history.undo())
        assertFalse(history.canUndo)
        assertEquals(next, history.redo())
    }

    @Test fun `reject empty ambiguous or out-of-range timestamps instead of returning a partial index`() {
        listOf(longArrayOf(), longArrayOf(-1), longArrayOf(1_000_000), longArrayOf(25, 25)).forEach {
            assertFailsWith<IllegalArgumentException> { index(*it) }
        }
        assertFailsWith<IllegalArgumentException> { index(0, durationMs = FrameTrimIndex.MAX_DURATION_MS + 1) }
        assertFailsWith<IllegalArgumentException> { index(0, durationMs = 99) }
    }

    @Test fun `limit applies to samples read and cancellation precedes further reads`() {
        var reads = 0
        assertFailsWith<IllegalArgumentException> { FrameTrimIndex.read(1_000) { reads++.toLong() } }
        assertEquals(FrameTrimIndex.MAX_SAMPLES + 1, reads)
        var visited = 0
        assertFailsWith<CancellationException> {
            FrameTrimIndex.read(1_000, checkpoint = { if (visited == 7) throw CancellationException() }) { visited++.toLong() }
        }
        assertEquals(7, visited)
    }
}
