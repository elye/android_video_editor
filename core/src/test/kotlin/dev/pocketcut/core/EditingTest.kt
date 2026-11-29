package dev.pocketcut.core

import kotlin.test.*
import org.junit.Test

class EditingTest {
    private fun clip(duration: Long = 10_000) = VideoClip(uri = "content://video/1", name = "Video", sourceDurationMs = duration)
    private val fade = TransitionSpec(TransitionKind.FADE_BLACK, 1_000)

    @Test fun `transition reaches black at cut and returns to original`() {
        val timeline = TransitionTimeline(Project(clips = listOf(clip().copy(transitionToNext = fade), clip())))
        assertEquals(TransitionBlend(), timeline.blendAt(9_500.0))
        assertEquals(TransitionBlend(0.5f, 0f), timeline.blendAt(9_750.0))
        assertEquals(TransitionBlend(0f, 0f), timeline.blendAt(10_000.0))
        assertEquals(TransitionBlend(0.5f, 0f), timeline.blendAt(10_250.0))
        assertEquals(TransitionBlend(), timeline.blendAt(10_500.0))
    }
    @Test fun `white fade blends rather than just adding brightness`() {
        val timeline = TransitionTimeline(Project(clips = listOf(clip().copy(transitionToNext = fade.copy(kind = TransitionKind.FADE_WHITE)), clip())))
        assertEquals(TransitionBlend(0f, 1f), timeline.blendAt(10_000.0))
        assertEquals(TransitionBlend(0.5f, 0.5f), timeline.blendAt(10_250.0))
    }
    @Test fun `transition durations clamp to both neighbors and account for speed`() {
        val a = clip(2_000).copy(speed = 2f, transitionToNext = fade.copy(durationMs = 3_000))
        val b = clip(400).copy(transitionToNext = fade)
        val timeline = TransitionTimeline(Project(clips = listOf(a, b, clip())))
        assertEquals(listOf(0.0, 1_000.0, 1_400.0), timeline.clipStartsMs)
        assertEquals(200.0, timeline.windows[0].halfDurationMs)
        assertEquals(200.0, timeline.windows[1].halfDurationMs)
        assertEquals(TransitionBlend(), timeline.blendAt(1_200.0))
    }
    @Test fun `last clip has no outgoing fade and cuts have none`() {
        assertTrue(TransitionTimeline(Project(clips = listOf(clip().copy(transitionToNext = fade)))).windows.isEmpty())
        assertTrue(TransitionTimeline(Project(clips = listOf(clip(), clip()))).windows.isEmpty())
    }
    @Test fun `transitions never change duration`() {
        val p = Project(clips = listOf(clip(), clip()))
        assertEquals(p.durationMs, p.copy(clips = p.clips.map { it.copy(transitionToNext = fade) }).durationMs)
    }
    @Test fun `project duration rounds once instead of accumulating per clip error`() {
        assertEquals(2_000L, Project(clips = List(3) { clip(1_000).copy(speed = 1.5f) }).durationMs)
    }
    @Test fun `reject invalid transition durations`() {
        listOf(-1L, 0, 99, 3_001).forEach { duration ->
            assertFailsWith<IllegalArgumentException> { Project(clips = listOf(clip().copy(transitionToNext = fade.copy(durationMs = duration)))).validate() }
        }
    }
    @Test fun `split keeps outgoing transition only on right half`() {
        val c = clip().copy(transitionToNext = fade)
        val result = Timeline.split(Project(clips = listOf(c, clip())), c.id, 4_000)
        assertEquals(TransitionKind.NONE, result.clips[0].transitionToNext.kind)
        assertEquals(fade, result.clips[1].transitionToNext)
    }
    @Test fun `duplicate keeps outgoing transition on last copy`() {
        val c = clip().copy(transitionToNext = fade)
        val result = Timeline.duplicate(Project(clips = listOf(c, clip())), c.id)
        assertEquals(TransitionKind.NONE, result.clips[0].transitionToNext.kind)
        assertEquals(fade, result.clips[1].transitionToNext)
    }
    @Test fun `ripple delete interior keeps effects speed ids and boundary`() {
        val c = clip().copy(trimStartMs = 1_000, trimEndMs = 9_000, speed = 2f, transitionToNext = fade, mirrored = true)
        val result = Timeline.removeRange(Project(clips = listOf(c)), c.id, 3_000, 5_000)
        assertEquals(3_000L, result.durationMs)
        assertEquals(listOf(1_000L, 5_000L), result.clips.map { it.trimStartMs })
        assertEquals(listOf(3_000L, 9_000L), result.clips.map { it.trimEndMs })
        assertEquals(c.id, result.clips[0].id)
        assertNotEquals(c.id, result.clips[1].id)
        assertTrue(result.clips.all { it.speed == 2f && it.mirrored })
        assertEquals(TransitionKind.NONE, result.clips[0].transitionToNext.kind)
        assertEquals(fade, result.clips[1].transitionToNext)
    }
    @Test fun `delete prefix suffix or whole clip does not create zero length pieces`() {
        val c = clip().copy(transitionToNext = fade); val p = Project(clips = listOf(c))
        assertEquals(c.copy(trimStartMs = 1_000), Timeline.removeRange(p, c.id, 0, 1_000).clips.single())
        assertEquals(c.copy(trimEndMs = 9_000), Timeline.removeRange(p, c.id, 9_000, 10_000).clips.single())
        assertTrue(Timeline.removeRange(p, c.id, 0, 10_000).clips.isEmpty())
    }
    @Test fun `reject deletion outside trimmed clip and tiny leftovers`() {
        val c = clip().copy(trimStartMs = 1_000); val p = Project(clips = listOf(c))
        listOf(0L to 2_000L, 1_050L to 2_000L, 3_000L to 9_950L, 3_000L to 3_050L).forEach { (a, b) ->
            assertFailsWith<IllegalArgumentException> { Timeline.removeRange(p, c.id, a, b) }
        }
    }
    @Test fun `trim is validated and transition changes can be undone`() {
        val c = clip(); val p = Project(clips = listOf(c)); val h = ProjectHistory(p)
        h.apply(Timeline.update(p, c.id) { it.copy(transitionToNext = fade) })
        h.apply(Timeline.trim(h.current, c.id, 1_000, 9_000))
        assertEquals(fade, h.undo().clips.single().transitionToNext)
        assertEquals(p, h.undo())
        assertFailsWith<IllegalArgumentException> { Timeline.trim(p, c.id, 0, 99) }
    }
    @Test fun `exact seconds input accepts milliseconds and rejects ambiguous or invalid values`() {
        assertEquals(1_001L, TimeInput.parseSeconds("1.001"))
        assertEquals(0L, TimeInput.parseSeconds("0"))
        assertEquals(12_340L, TimeInput.parseSeconds(" 12.34 "))
        listOf("", "-1", "NaN", "Infinity", "1.0001", "1:30", "1e3", "0,5").forEach { assertNull(TimeInput.parseSeconds(it)) }
        listOf(0L, 1L, 100L, 86_400_000L).forEach { assertEquals(it, TimeInput.parseSeconds(TimeInput.seconds(it))) }
    }
    @Test fun `v1 migration preserves edits and leaves unknown music duration unresolved`() {
        val text = requireNotNull(javaClass.getResource("/projects/v1.json")).readText()
        val p = ProjectCodec.decode(text)
        assertEquals(PROJECT_VERSION, p.schemaVersion)
        assertEquals("Existing film", p.name)
        assertEquals(1_000L, p.clips.single().trimStartMs)
        assertEquals("Keep me", p.clips.single().effects.single().text)
        assertEquals(TransitionKind.NONE, p.clips.single().transitionToNext.kind)
        val music = p.musicTracks.single()
        assertEquals(0.25f, music.volume)
        assertNull(music.sourceDurationMs)
        assertTrue(music.loop)
        assertEquals(p, ProjectCodec.decode(ProjectCodec.encode(p)))
    }
    @Test fun `round trip retains transition music trim start loop and fades`() {
        val p = Project(clips = listOf(clip().copy(transitionToNext = fade)), musicTracks = listOf(MusicTrack(
            "content://audio/1", "Song", 0.4f, 20_000, 1_000, 10_000, 2_000, false, 500, 700,
        )))
        assertEquals(p, ProjectCodec.decode(ProjectCodec.encode(p)))
    }
    @Test fun `unknown version malformed version and unknown transition fail closed`() {
        val json = ProjectCodec.encode(Project(clips = listOf(clip())))
        listOf(json.replace("\"schemaVersion\": $PROJECT_VERSION", "\"schemaVersion\": 99"),
            json.replace("\"schemaVersion\": $PROJECT_VERSION", "\"schemaVersion\": \"bad\""),
            json.replace("\"kind\": \"NONE\"", "\"kind\": \"UNKNOWN\"")
        ).forEach { assertFailsWith<IllegalArgumentException> { ProjectCodec.decode(it) } }
    }
}
