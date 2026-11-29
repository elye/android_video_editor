package dev.pocketcut.core

import org.junit.Assert.*
import org.junit.Test

class EditTimelineTest {
    private val a = VideoClip(uri = "content://fixture/a", name = "A", sourceDurationMs = 1000)
    private val b = a.copy(id = newId(), trimStartMs = 200, trimEndMs = 800, speed = 2f)
    private val film = Project(clips = listOf(a, b))

    @Test fun viewportClipsLongFilmsToOneScreenAndClampsBlankSpace() {
        val v = EditWindow(40_000, 30_000, 8_000)
        assertEquals(26_000, v.timeAt(0f)); assertEquals(34_000, v.timeAt(1f))
        assertEquals(2000L, EditWindow(6992, 0, 6992).tickStepMs)
        assertEquals(0f, EditWindow(12_000, 0, 8000).fraction(0)); assertEquals(1f, EditWindow(12_000, 12_000, 8000).fraction(12_000))
        assertEquals(0f..0.25f, v.visible(0, 28_000)); assertNull(v.visible(0, 25_000))
        assertEquals(0L, EditWindow(1000, 0, 8000).timeAt(0f))
        assertEquals(1000L, EditWindow(1000, 1000, 8000).timeAt(1f))
    }
    @Test fun panIsFractionalAndClampsOnZoomOrFilmLengthChanges() {
        val w = EditWindow(13_000, 0, 8_000)
        assertEquals(8_000.0, w.pannedCenter(0.0, .5), 0.0)
        assertEquals(9_000.0, w.pannedCenter(8_000.0, 3.0), 0.0)
        assertEquals(8_200.0, w.pannedCenter(50_000.0, -.1), .00001)
        assertEquals(4_000.25, w.pannedCenter(4000.0, .25 / 8000), .00001)
        assertEquals(6_500.0, EditWindow(13_000, 0, 13_000).pannedCenter(9_000.0, 10.0), 0.0)
    }
    @Test fun splitMapsFilmTimeOnceAndSelectsRightPieceForNextCut() {
        val change = SegmentEditor(film, b.id, 1100).apply(SegmentAction.SPLIT)
        val right = change.project.clips.last()
        assertEquals(400L, right.trimStartMs); assertEquals(1100L, change.positionMs); assertEquals(right.id, change.selectedId)
        assertEquals(1300L, change.project.durationMs)
        assertFalse(SegmentEditor(film, b.id, 800).can(SegmentAction.SPLIT))
        assertFalse(SegmentEditor(film, b.id, 1001).can(SegmentAction.SPLIT))
    }
    @Test fun trimLeavesPlayheadInsideRetainedPiece() {
        val editor = SegmentEditor(film, b.id, 1150)
        val head = editor.apply(SegmentAction.TRIM_START); val tail = editor.apply(SegmentAction.TRIM_END)
        assertEquals(500L, head.project.clips[1].trimStartMs); assertEquals(1000L, head.positionMs)
        assertEquals(500L, tail.project.clips[1].trimEndMs); assertEquals(1149L, tail.positionMs)
    }
    @Test fun movingAndRemovingKeepSelectionAtAValidNeighbourAndCanUndo() {
        val history = ProjectHistory(film)
        val moved = SegmentEditor(film, b.id, 1100).apply(SegmentAction.MOVE, 0)
        assertEquals(listOf(b,a), moved.project.clips); assertEquals(0L, moved.positionMs)
        history.apply(moved.project); assertEquals(film, history.undo())
        val removed = SegmentEditor(film, a.id, 0).apply(SegmentAction.REMOVE)
        assertEquals(b.id, removed.selectedId); assertEquals(0L, removed.positionMs)
        val empty = SegmentEditor(removed.project, b.id, 0).apply(SegmentAction.REMOVE)
        assertNull(empty.selectedId); assertEquals(0L, empty.positionMs)
    }
}
