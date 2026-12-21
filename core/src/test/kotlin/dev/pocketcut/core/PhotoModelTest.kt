package dev.pocketcut.core

import kotlin.test.*
import org.junit.Test

class PhotoModelTest {
    private fun photo() = VideoClip(uri = "content://photos/1", name = "Photo", sourceDurationMs = DEFAULT_PHOTO_DURATION_MS,
        mediaKind = MediaKind.IMAGE)

    @Test fun `schemas one through five default legacy clips to video and preserve edits`() {
        for (version in 1..5) {
            val text = """{"schemaVersion":$version,"id":"legacy","clips":[{"uri":"content://videos/1","name":"Video","sourceDurationMs":8000,"trimStartMs":1000,"trimEndMs":7000,"speed":2.0}]}"""
            val project = ProjectCodec.decode(text)
            assertEquals(PROJECT_VERSION, project.schemaVersion)
            assertEquals(MediaKind.VIDEO, project.clips.single().mediaKind)
            assertEquals(3_000L, project.durationMs)
            assertEquals(1_000L, project.clips.single().trimStartMs)
            assertEquals(project, ProjectCodec.decode(ProjectCodec.encode(project)))
        }
    }

    @Test fun `mixed film round trips photo trims motion and edits`() {
        val image = photo().copy(trimStartMs = 500, trimEndMs = 4_000, rotation = 90,
            motion = MotionPreset.ZOOM_IN.on(photo()), effects = listOf(EffectSpec("brightness", mapOf("amount" to 0.2f))))
        val video = VideoClip(uri = "content://videos/1", name = "Video", sourceDurationMs = 2_000)
        val project = Project(clips = listOf(image, video))
        assertEquals(project, ProjectCodec.decode(ProjectCodec.encode(project)))
        val split = Timeline.split(project, image.id, 2_000)
        assertEquals(project.durationMs, split.durationMs)
        assertTrue(split.clips.take(2).all { it.mediaKind == MediaKind.IMAGE && it.motion == image.motion })
        val unknown = ProjectCodec.encode(project).replace("\"IMAGE\"", "\"ANIMATION\"")
        assertFailsWith<IllegalArgumentException> { ProjectCodec.decode(unknown) }
    }

    @Test fun `photo duration resets trim and scales motion and subtitle source times in one undo step`() {
        val original = photo()
        val image = original.copy(trimStartMs = 1_000, trimEndMs = 4_000, speed = 2f,
            motion = MotionPreset.PAN_RIGHT.on(original),
            captions = listOf(CaptionCue(startMs = 1_000, endMs = 3_000, text = "Title")))
        val project = Project(clips = listOf(image))
        val history = ProjectHistory(project)
        history.apply(Timeline.setPhotoDuration(project, image.id, 10_000))
        val changed = history.current.clips.single()
        assertEquals(10_000L, changed.sourceDurationMs)
        assertEquals(0L, changed.trimStartMs)
        assertEquals(10_000L, changed.trimEndMs)
        assertEquals(10_000L, changed.outputDurationMs)
        assertEquals(1f, changed.speed)
        assertEquals(10_000L, changed.motion!!.end.sourceMs)
        assertEquals(image.motion!!.atSourceMs(2_500.0), changed.motion!!.atSourceMs(5_000.0))
        assertEquals(image.captions.single().copy(startMs = 2_000, endMs = 6_000), changed.captions.single())
        assertEquals(project, history.undo())
        assertEquals(changed, history.redo().clips.single())
    }

    @Test fun `photo shrinking keeps very close motion anchors distinct and rejects invalid requests`() {
        val image = photo().copy(motion = ClipMotion(MotionKeyframe(4_999), MotionKeyframe(5_000, zoom = 2f)))
        val project = Project(clips = listOf(image))
        val shortened = Timeline.setPhotoDuration(project, image.id, 100).clips.single()
        assertEquals(99L, shortened.motion!!.start.sourceMs)
        assertEquals(100L, shortened.motion!!.end.sourceMs)
        for (duration in listOf(0L, 99L, 86_400_001L)) {
            assertFailsWith<IllegalArgumentException> { Timeline.setPhotoDuration(project, image.id, duration) }
        }
        val video = image.copy(mediaKind = MediaKind.VIDEO)
        assertFailsWith<IllegalArgumentException> { Timeline.setPhotoDuration(Project(clips = listOf(video)), video.id, 1_000) }
    }

    @Test fun `duration edit refuses subtitle collapse instead of silently deleting text`() {
        val image = photo().copy(captions = listOf(CaptionCue(startMs = 1, endMs = 2, text = "Keep this")))
        val history = ProjectHistory(Project(clips = listOf(image)))
        assertFailsWith<IllegalArgumentException> { history.apply(Timeline.setPhotoDuration(history.current, image.id, 100)) }
        assertEquals(image, history.current.clips.single())
        assertFalse(history.canUndo)
    }
}
