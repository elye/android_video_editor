package dev.pocketcut.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FilmClockTest {
    private fun clip(id: String, start: Long, span: Long, speed: Float) = VideoClip(
        id = id, uri = "content://fixture/source", name = id, sourceDurationMs = 10_000,
        trimStartMs = start, trimEndMs = start + span, speed = speed,
    )

    // Exact starts: 0, 100.5, 201, 334⅓. The film ends at 536⅓ ms.
    private val clips = listOf(
        clip("a", 500, 201, 2f), clip("b", 2_000, 201, 2f),
        clip("c", 3_000, 200, 1.5f), clip("d", 4_000, 101, 0.5f),
    )
    private val clock = FilmClock(clips)

    @Test fun startIsFirstRepresentableTickAfterSummingExactDurations() {
        assertEquals(listOf(0L, 101L, 201L, 335L), clips.map { clock.startMs(it.id) })
        for (clip in clips) {
            val start = requireNotNull(clock.startMs(clip.id))
            assertNull(clock.relativeSourceMs(clip.id, start - 1))
        }
    }

    @Test fun mapsOnlyInsideSelectedClipAcrossFractionalAndExactJoins() {
        assertEquals(0L, clock.relativeSourceMs("a", 0))
        assertEquals(200L, clock.relativeSourceMs("a", 100))
        assertNull(clock.relativeSourceMs("a", 101))
        // The first integer film tick is already 0.5 output ms into b at 2×.
        assertEquals(1L, clock.relativeSourceMs("b", 101))
        assertEquals(199L, clock.relativeSourceMs("b", 200))
        assertNull(clock.relativeSourceMs("b", 201))
        assertEquals(0L, clock.relativeSourceMs("c", 201))
        assertEquals(2L, clock.relativeSourceMs("c", 202))
        assertEquals(199L, clock.relativeSourceMs("c", 334))
        assertNull(clock.relativeSourceMs("c", 335))
        assertEquals(0L, clock.relativeSourceMs("d", 335))
        assertEquals(1L, clock.relativeSourceMs("d", 336))
    }

    @Test fun lastTickStaysBelowTrimEndAndFilmEndIsExclusive() {
        // 536 is inside the film; rounding source position must not seek to trimEndMs.
        assertEquals(100L, clock.relativeSourceMs("d", 536))
        assertNull(clock.relativeSourceMs("d", 537))
        val integralEnd = FilmClock(clips.take(2))
        assertNull(integralEnd.relativeSourceMs("b", 201))
    }

    @Test fun missingSelectionNegativeTimeAndEmptyFilmHaveNoPosition() {
        assertNull(clock.relativeSourceMs("a", -1))
        for (id in listOf("", " ", "missing")) {
            assertNull(clock.startMs(id))
            assertNull(clock.relativeSourceMs(id, 0))
        }
        val empty = FilmClock(emptyList())
        assertNull(empty.startMs("a"))
        assertNull(empty.relativeSourceMs("a", 0))
    }

    @Test fun displayedFrameFollowsTheJoinAndHoldsTheFinalClipAtEof() {
        assertNull(clock.displayedClip(-1))
        assertEquals(clips[0], clock.displayedClip(100))
        assertEquals(clips[1], clock.displayedClip(101))
        assertEquals(clips.last(), clock.displayedClip(537))
        assertNull(FilmClock(emptyList()).displayedClip(0))
    }

    @Test fun rulerMarksKeepAbsoluteSourceTimesAtEveryZoom() {
        for (zoom in listOf(1, 2, 4, 8)) {
            val ruler = ReviewRuler(clips, zoom)
            for (i in 0 until ruler.count) {
                val mark = ruler.mark(i)
                assertEquals(clips[mark.clipIndex], mark.clip)
                assertEquals(mark.sourceMs - mark.clip.trimStartMs, clock.relativeSourceMs(mark.clip.id, mark.filmMs))
            }
        }
    }
}
