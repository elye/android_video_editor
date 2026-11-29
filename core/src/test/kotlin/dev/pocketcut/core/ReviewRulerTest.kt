package dev.pocketcut.core

import kotlin.test.*

class ReviewRulerTest {
    private val a = VideoClip(uri = "content://fixture/a", name = "A", sourceDurationMs = 8_000, trimStartMs = 2_000, trimEndMs = 6_000, speed = 2f)
    private val b = a.copy(id = newId(), trimStartMs = 1_000, trimEndMs = 5_000, speed = 0.5f)

    @Test fun filmMarksMapAcrossJoinToTrimmedSpeedAdjustedSource() {
        val ruler = ReviewRuler(listOf(a, b), 2)
        assertEquals(1_000L, ruler.stepMs); assertEquals(10, ruler.count)
        assertEquals(a, ruler.mark(1).clip); assertEquals(4_000L, ruler.mark(1).sourceMs)
        assertEquals(b, ruler.mark(2).clip); assertEquals(1_000L, ruler.mark(2).sourceMs)
        assertEquals(1_500L, ruler.mark(3).sourceMs)
        assertEquals(3, ruler.indexAt(3_200)); assertEquals(9, ruler.indexAt(10_000))
    }
    @Test fun shortFilmUsesAvailableWidthAndCannotSeekPastLastFrame() {
        val c = a.copy(trimStartMs = 500, trimEndMs = 601)
        val ruler = ReviewRuler(listOf(c), 8)
        assertTrue(ruler.count >= 4)
        val last = ruler.mark(ruler.count - 1)
        assertTrue(last.sourceMs in 500..600); assertTrue(last.widthFraction > 0 && last.widthFraction < 1)
        assertEquals(0, ReviewRuler(emptyList(), 1).count)
    }
    @Test fun veryLongProjectStaysBoundedAndZoomPreservesAnchor() {
        val clips = List(200) { a.copy(id = newId(), trimStartMs = 0, trimEndMs = 86_400_000, sourceDurationMs = 86_400_000, speed = 0.5f) }
        val broad = ReviewRuler(clips, 1); val fine = ReviewRuler(clips, 8)
        assertTrue(fine.count <= 16_384)
        val time = broad.mark(6).filmMs
        assertEquals(time, fine.mark(fine.indexAt(time)).filmMs)
        assertEquals(199, fine.mark(fine.count - 1).clipIndex)
    }
}
