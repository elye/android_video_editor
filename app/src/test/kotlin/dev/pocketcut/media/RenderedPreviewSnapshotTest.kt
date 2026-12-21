package dev.pocketcut.media

import dev.pocketcut.core.*
import org.junit.Assert.*
import org.junit.Test

class RenderedPreviewSnapshotTest {
    private val clip = VideoClip(uri = "content://fixture/video", name = "Original", sourceDurationMs = 3_000)
    private val music = MusicTrack(uri = "content://fixture/music", name = "Music", sourceDurationMs = 3_000)
    private val project = Project(clips = listOf(clip), musicTracks = listOf(music))

    @Test fun labelsAndImportSessionFlagsReuseTheRenderedSnapshot() {
        assertEquals(RenderedPreviewCache.snapshot(project), RenderedPreviewCache.snapshot(project.copy(
            name = "Renamed", clips = listOf(clip.copy(name = "Renamed clip")),
            musicTracks = listOf(music.copy(name = "Renamed music")), matchFirstVideo = true)))
    }

    @Test fun mediaEditsAndCanvasInvalidateTheRenderedSnapshot() {
        val original = RenderedPreviewCache.snapshot(project)
        val changes = listOf(
            project.copy(clips = listOf(clip.copy(trimStartMs = 200))),
            project.copy(clips = listOf(clip.copy(speed = 0.5f))),
            project.copy(clips = listOf(clip.copy(transitionToNext = TransitionSpec(TransitionKind.CROSS_DISSOLVE, 500)))),
            project.copy(clips = listOf(clip.copy(effects = listOf(EffectSpec("brightness", mapOf("amount" to 0.2f)))))),
            project.copy(musicTracks = listOf(music.copy(volume = 0.1f))),
            project.copy(output = OutputSettings(Canvas.PORTRAIT)),
        )
        changes.forEach { assertNotEquals(original, RenderedPreviewCache.snapshot(it)) }
    }
}
