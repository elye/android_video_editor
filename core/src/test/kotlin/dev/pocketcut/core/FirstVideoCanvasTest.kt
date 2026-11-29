package dev.pocketcut.core

import org.junit.Assert.*
import org.junit.Test

class FirstVideoCanvasTest {
    private val clip = VideoClip(uri = "content://fixture/portrait", name = "Portrait", sourceDurationMs = 1000)
    private val fresh = Project(matchFirstVideo = true, output = OutputSettings(shortEdge = 1080))

    @Test fun canvasUsesDisplayDimensionsNotEncodedOrientation() {
        assertEquals(Canvas.PORTRAIT, Canvas.fromVideo(1080, 1920, null))
        assertEquals(Canvas.LANDSCAPE, Canvas.fromVideo(1920, 1080, 180))
        for (rotation in listOf(90, 270, -90)) {
            assertEquals(Canvas.PORTRAIT, Canvas.fromVideo(1920, 1080, rotation))
            assertEquals(Canvas.LANDSCAPE, Canvas.fromVideo(1080, 1920, rotation))
            assertEquals(Canvas.SQUARE, Canvas.fromVideo(720, 720, rotation))
        }
        assertNull(Canvas.fromVideo(null, 1080, 0))
        assertNull(Canvas.fromVideo(1920, 0, 0))
    }

    @Test fun onlyFirstSuccessfulImportSelectsCanvasAndUndoRestoresIntent() {
        val history = ProjectHistory(fresh)
        assertSame(fresh, fresh.appendVideos(emptyList(), null))
        history.apply(fresh.appendVideos(listOf(clip), Canvas.PORTRAIT))
        assertEquals(OutputSettings(Canvas.PORTRAIT, 1080), history.current.output)
        val more = history.current.appendVideos(listOf(clip.copy(id = newId())), Canvas.LANDSCAPE)
        assertEquals(history.current.output, more.output)
        assertEquals(fresh, history.undo())
        assertTrue(history.current.matchFirstVideo)
        assertFalse(history.redo().matchFirstVideo)
        assertEquals(fresh.output, fresh.appendVideos(listOf(clip), null).output)
    }

    @Test fun explicitOrSavedCanvasIsAuthoritativeEvenOnAnEmptyTimeline() {
        for (canvas in Canvas.entries) {
            val manual = fresh.selectCanvas(canvas)
            assertEquals(canvas, manual.appendVideos(listOf(clip), Canvas.PORTRAIT).output.canvas)
        }
        val saved = ProjectCodec.decode(ProjectCodec.encode(fresh))
        assertFalse(saved.matchFirstVideo)
        assertEquals(Canvas.LANDSCAPE, saved.appendVideos(listOf(clip), Canvas.PORTRAIT).output.canvas)
    }
}
