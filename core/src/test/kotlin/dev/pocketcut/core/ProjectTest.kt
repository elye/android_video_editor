package dev.pocketcut.core

import kotlin.test.*
import org.junit.Test

class ProjectTest {
    private fun clip() = VideoClip(uri = "content://media/video/1", name = "test.mp4", sourceDurationMs = 10_000)
    private fun project() = Project(clips = listOf(clip()))

    @Test fun `project round trip preserves all edits`() {
        val project = project().let { it.copy(
            clips = it.clips.map { c -> c.copy(speed = 2f, rotation = 90, mirrored = true, effects = listOf(
                EffectSpec("brightness", mapOf("amount" to 0.2f)), EffectSpec("caption", mapOf("size" to 36f), "Hello"),
            )) }, musicTracks = listOf(
                MusicTrack("content://audio/1", "music", crossfadeToNextMs = 1_500),
                MusicTrack("content://audio/1", "same recording, another clip", startAtMs = 500),
            ), output = OutputSettings(Canvas.PORTRAIT, 1080),
        ) }
        assertEquals(project, ProjectCodec.decode(ProjectCodec.encode(project)))
    }
    @Test fun `split preserves duration and edits with unique ids`() {
        val c = clip().copy(trimStartMs = 1_000, trimEndMs = 9_000, speed = 2f, mirrored = true)
        val result = Timeline.split(Project(clips = listOf(c)), c.id, 4_000)
        assertEquals(listOf(1_000L, 4_000L), result.clips.map { it.trimStartMs })
        assertEquals(listOf(4_000L, 9_000L), result.clips.map { it.trimEndMs })
        assertEquals(4_000, result.durationMs)
        assertEquals(2, result.clips.map { it.id }.distinct().size)
        assertTrue(result.clips.all { it.speed == 2f && it.mirrored })
    }
    @Test fun `split rejects edge and outside boundaries`() {
        val p = project()
        listOf(-1L, 0L, 99L, 9_901L, 10_000L, 20_000L).forEach {
            assertFailsWith<IllegalArgumentException> { Timeline.split(p, p.clips.first().id, it) }
        }
    }
    @Test fun `split accepts exact minimum lengths`() {
        val p = project()
        assertEquals(100, Timeline.split(p, p.clips.first().id, 100).clips.first().sourceSpanMs)
    }
    @Test fun `speed changes timeline duration not source range`() {
        val c = clip().copy(trimStartMs = 2_000, trimEndMs = 6_000, speed = 0.5f)
        assertEquals(8_000, c.outputDurationMs)
        assertEquals(4_000, c.sourceSpanMs)
    }
    @Test fun `move clamps at ends and preserves clip ids`() {
        val a = clip(); val b = clip(); val p = Project(clips = listOf(a, b))
        assertEquals(listOf(b, a), Timeline.move(p, a.id, 1).clips)
        assertEquals(p, Timeline.move(p, a.id, -5))
    }
    @Test fun `duplicate assigns fresh id and remove leaves original`() {
        val p = project(); val copy = Timeline.duplicate(p, p.clips.first().id)
        assertEquals(2, copy.clips.size)
        assertNotEquals(copy.clips[0].id, copy.clips[1].id)
        assertEquals(p, Timeline.remove(copy, copy.clips[1].id))
    }
    @Test fun `undo redo restores full project and divergent edit clears redo`() {
        val p = project(); val history = ProjectHistory(p)
        history.apply(p.copy(name = "A")); history.apply(p.copy(name = "B"))
        assertEquals("A", history.undo().name)
        assertEquals("B", history.redo().name)
        history.undo(); history.apply(p.copy(name = "C"))
        assertFalse(history.canRedo)
    }
    @Test fun `history is bounded and same state does not add entry`() {
        val p = project(); val history = ProjectHistory(p, 2)
        history.apply(p); assertFalse(history.canUndo)
        (1..3).forEach { history.apply(p.copy(name = "$it")) }
        repeat(3) { history.undo() }
        assertEquals("1", history.current.name)
    }
    @Test fun `library rename follows the saved title through undo and redo but keeps a separate name draft`() {
        val p = project(); val h = ProjectHistory(p)
        val edited = p.selectCanvas(Canvas.SQUARE)
        h.apply(edited); h.apply(edited.copy(name = "Draft")); h.undo()
        h.renameSavedTitle(p.id, p.name, "New title")
        assertEquals(edited.copy(name = "New title"), h.current)
        assertEquals(p.copy(name = "New title"), h.undo())
        assertEquals(edited.copy(name = "New title"), h.redo())
        assertEquals(edited.copy(name = "Draft"), h.redo())
    }
    @Test fun `reset clears history`() {
        val h = ProjectHistory(); h.apply(project()); h.reset(Project())
        assertFalse(h.canUndo); assertFalse(h.canRedo)
    }
    @Test fun `reject invalid trim duration and speed`() {
        val c = clip()
        listOf(c.copy(trimStartMs = -1), c.copy(trimEndMs = 10_001), c.copy(trimEndMs = 99),
            c.copy(speed = 0f), c.copy(speed = Float.NaN), c.copy(speed = 3f), c.copy(volume = 1.1f)
        ).forEach { assertFailsWith<IllegalArgumentException> { Project(clips = listOf(it)).validate() } }
    }
    @Test fun `reject duplicate ids and remote uri`() {
        val c = clip()
        assertFailsWith<IllegalArgumentException> { Project(clips = listOf(c, c)).validate() }
        assertFailsWith<IllegalArgumentException> { Project(clips = listOf(c.copy(uri = "https://example.com/video"))).validate() }
    }
    @Test fun `unknown schema fails closed`() {
        val json = ProjectCodec.encode(project()).replace("\"schemaVersion\": $PROJECT_VERSION", "\"schemaVersion\": 99")
        assertFailsWith<IllegalArgumentException> { ProjectCodec.decode(json) }
    }
    @Test fun `unknown and malformed effects fail closed`() {
        assertFailsWith<IllegalArgumentException> { EffectCatalog.validate(EffectSpec("future-effect")) }
        assertFailsWith<IllegalArgumentException> { EffectCatalog.validate(EffectSpec("brightness", mapOf("amount" to Float.NaN))) }
        assertFailsWith<IllegalArgumentException> { EffectCatalog.validate(EffectSpec("brightness", mapOf("wrong" to 0f))) }
        assertFailsWith<IllegalArgumentException> { EffectCatalog.validate(EffectSpec("monochrome", text = "unexpected")) }
    }
    @Test fun `all effect defaults validate`() {
        EffectCatalog.definitions.forEach { EffectCatalog.validate(it.defaultSpec()) }
    }
    @Test fun `replace effect does not duplicate it`() {
        val c = Timeline.setEffect(clip(), EffectSpec("brightness", mapOf("amount" to 0.1f)))
        val next = Timeline.setEffect(c, EffectSpec("brightness", mapOf("amount" to 0.5f)))
        assertEquals(1, next.effects.size); assertEquals(0.5f, next.effects.first().values["amount"])
    }
    @Test fun `output dimensions are even and preserve requested orientation`() {
        for (size in listOf(720, 1080)) for (canvas in Canvas.entries) {
            val out = OutputSettings(canvas, size)
            assertEquals(0, out.width % 2); assertEquals(0, out.height % 2)
            assertEquals(size, minOf(out.width, out.height))
        }
    }
    @Test fun `path traversal ids and oversize project are rejected`() {
        assertFailsWith<IllegalArgumentException> { Project(id = "../../outside").validate() }
        assertFailsWith<IllegalArgumentException> { ProjectCodec.decode(" ".repeat(2_000_001)) }
    }
    @Test fun `invalid edit does not change history`() {
        val h = ProjectHistory(project()); val before = h.current
        assertFailsWith<IllegalArgumentException> { h.apply(before.copy(name = "")) }
        assertEquals(before, h.current); assertFalse(h.canUndo)
    }
}
