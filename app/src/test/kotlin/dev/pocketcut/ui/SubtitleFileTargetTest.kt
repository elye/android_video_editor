package dev.pocketcut.ui

import dev.pocketcut.EditorState
import dev.pocketcut.core.CaptionCue
import dev.pocketcut.core.Project
import dev.pocketcut.core.ProjectHistory
import dev.pocketcut.core.VideoClip
import org.junit.Assert.*
import org.junit.Test

class SubtitleFileTargetTest {
    private val clip = VideoClip(uri = "content://video", name = "Video", sourceDurationMs = 5_000, captionsEnabled = false)
    private val other = clip.copy(id = "other")
    private val project = Project(clips = listOf(clip, other))
    private val state = EditorState(project, selectedId = clip.id)
    private val target = SubtitleFileTarget(project, clip)
    private val imported = listOf(CaptionCue(startMs = 0, endMs = 1_000, text = "Hello"))

    @Test fun resultIsBoundToUnlockedSelectionAndExactProjectSnapshot() {
        assertTrue(target.isCurrent(state))
        assertFalse(target.isCurrent(state.copy(selectedId = other.id)))
        assertFalse(target.isCurrent(state.copy(project = project.copy()))) // Reopen with identical persisted IDs/data.
        assertFalse(target.isCurrent(state.copy(project = project.copy(name = "Edited"))))
        assertFalse(target.isCurrent(state.copy(busy = true)))
        assertFalse(target.isCurrent(state.copy(exporting = true)))
        assertFalse(target.isCurrent(state.copy(captioning = true)))
        assertThrows(IllegalArgumentException::class.java) { target.replace(project.copy(), imported) }
    }

    @Test fun replacementIsOneUndoableEditOfOnlyTheCapturedClip() {
        val history = ProjectHistory(project)
        history.apply(target.replace(history.current, imported))
        assertEquals(imported, history.current.clips.first().captions)
        assertTrue(history.current.clips.first().captionsEnabled)
        assertSame(other, history.current.clips.last())
        assertSame(project, history.undo())
        assertFalse(history.canUndo)
    }
}
