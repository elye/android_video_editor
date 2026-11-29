package dev.pocketcut.core

import kotlin.test.*
import org.junit.Test

class CaptionsTest {
    private fun clip(cues: List<CaptionCue> = emptyList()) = VideoClip(uri = "content://video/1", name = "Video", sourceDurationMs = 10_000, captions = cues)
    private fun cue(start: Long = 1_000, end: Long = 2_000, text: String = "hello world") = CaptionCue(startMs = start, endMs = end, text = text)

    @Test fun `word result parsing converts seconds to milliseconds`() {
        val words = SpeechResultParser.words("""{"result":[{"start":0.125,"end":0.9,"word":"hello","conf":0.8}],"text":"hello"}""")
        assertEquals(listOf(RecognizedWord(125, 900, "hello")), words)
    }
    @Test fun `silence produces no captions and text without word times fails`() {
        assertTrue(SpeechResultParser.words("""{"text":""}""").isEmpty())
        assertFailsWith<IllegalArgumentException> { SpeechResultParser.words("""{"text":"hello"}""") }
    }
    @Test fun `malformed and invalid speech result values fail`() {
        listOf("no json", """{"result":[{"start":-1,"end":2,"word":"x"}]}""",
            """{"result":[{"start":2,"end":1,"word":"x"}]}""", """{"result":[{"start":0,"end":1,"word":""}]}"""
        ).forEach { assertFailsWith<IllegalArgumentException> { SpeechResultParser.words(it) } }
    }
    @Test fun `builder uses source offset and clips final word to trim end`() {
        val cues = CaptionBuilder.fromWords(listOf(RecognizedWord(100, 500, "hello"), RecognizedWord(600, 1_500, "world")), 5_000, 6_000)
        assertEquals(1, cues.size)
        assertEquals(5_100, cues.single().startMs); assertEquals(6_000, cues.single().endMs)
        assertEquals("hello world", cues.single().text)
    }
    @Test fun `builder splits on silence duration and word count`() {
        val words = (0..6).map { RecognizedWord(it * 200L, it * 200L + 100, "word") }
        assertEquals(2, CaptionBuilder.fromWords(words, 0, 10_000).size)
        assertEquals(2, CaptionBuilder.fromWords(listOf(RecognizedWord(0, 100, "first"), RecognizedWord(1_000, 1_100, "second")), 0, 10_000).size)
        assertEquals(2, CaptionBuilder.fromWords(listOf(RecognizedWord(0, 3_000, "long"), RecognizedWord(3_100, 4_000, "phrase")), 0, 10_000).size)
    }
    @Test fun `builder bounds text length and ignores words wholly beyond range`() {
        val words = listOf(RecognizedWord(0, 200, "a".repeat(40)), RecognizedWord(300, 400, "next"), RecognizedWord(11_000, 12_000, "outside"))
        assertEquals(2, CaptionBuilder.fromWords(words, 0, 10_000).size)
    }
    @Test fun `builder normalizes small timing overlaps without overlapping cues`() {
        val result = CaptionBuilder.fromWords(listOf(RecognizedWord(0, 500, "one"), RecognizedWord(450, 800, "two")), 0, 1_000)
        assertEquals("one two", result.single().text)
        Project(clips = listOf(clip(result))).validate()
    }
    @Test fun `timeline uses half open intervals and supports backward seeks`() {
        val timeline = CaptionTimeline(Project(clips = listOf(clip(listOf(cue())))))
        assertNull(timeline.at(999.0)); assertEquals("hello world", timeline.at(1_000.0)?.text)
        assertNull(timeline.at(2_000.0)); assertEquals("hello world", timeline.at(1_500.0)?.text)
    }
    @Test fun `timeline intersects trim and divides duration by speed`() {
        val c = clip(listOf(cue(500, 2_500))).copy(trimStartMs = 1_000, trimEndMs = 3_000, speed = 2f)
        val timeline = CaptionTimeline(Project(clips = listOf(c)))
        assertEquals(0.0, timeline.cues.single().startMs)
        assertEquals(750.0, timeline.cues.single().endMs)
        assertNull(timeline.at(750.0))
    }
    @Test fun `timeline accounts for preceding clips and style`() {
        val second = clip(listOf(cue())).copy(captionStyle = CaptionStyle(48f, 0f))
        val timeline = CaptionTimeline(Project(clips = listOf(clip().copy(speed = 2f), second)))
        assertEquals(6_000.0, timeline.cues.single().startMs)
        assertEquals(second.captionStyle, timeline.at(6_500.0)?.style)
    }
    @Test fun `disabled and trimmed away captions are not rendered but remain stored`() {
        val c = clip(listOf(cue())).copy(captionsEnabled = false)
        assertTrue(CaptionTimeline(Project(clips = listOf(c))).cues.isEmpty())
        assertEquals(1, c.captions.size)
        assertTrue(CaptionTimeline(Project(clips = listOf(c.copy(captionsEnabled = true, trimStartMs = 3_000)))).cues.isEmpty())
    }
    @Test fun `split duplicate and ripple delete retain source caption coordinates`() {
        val c = clip(listOf(cue(1_000, 6_000)))
        val p = Project(clips = listOf(c))
        val split = Timeline.split(p, c.id, 3_000)
        assertTrue(split.clips.all { it.captions == c.captions })
        assertEquals(listOf(1_000.0, 3_000.0), CaptionTimeline(split).cues.map { it.startMs })
        assertEquals(listOf(3_000.0, 6_000.0), CaptionTimeline(split).cues.map { it.endMs })
        val removed = Timeline.removeRange(p, c.id, 2_000, 4_000)
        assertEquals(listOf(1_000.0, 2_000.0), CaptionTimeline(removed).cues.map { it.startMs })
        assertEquals(listOf(2_000.0, 4_000.0), CaptionTimeline(removed).cues.map { it.endMs })
        assertEquals(2, Timeline.duplicate(p, c.id).clips.count { it.captions == c.captions })
    }
    @Test fun `invalid caption text ranges ordering ids and styles are rejected`() {
        val c = cue()
        listOf(clip(listOf(c.copy(text = ""))), clip(listOf(c.copy(text = "x".repeat(161)))),
            clip(listOf(c.copy(startMs = -1))), clip(listOf(c.copy(endMs = 10_001))),
            clip(listOf(c, c)), clip(listOf(cue(2_000, 3_000), cue())),
            clip(listOf(c, cue(1_500, 3_000))), clip().copy(captionStyle = CaptionStyle(Float.NaN)),
            clip().copy(captionStyle = CaptionStyle(verticalPosition = 2f))
        ).forEach { assertFailsWith<IllegalArgumentException> { Project(clips = listOf(it)).validate() } }
    }
    @Test fun `caption limit is enforced`() {
        val cues = (0..500).map { cue(it * 10L, it * 10L + 5) }
        assertFailsWith<IllegalArgumentException> { Project(clips = listOf(clip(cues))).validate() }
    }
    @Test fun `v3 round trip preserves subtitle text timing style and visibility`() {
        val p = Project(clips = listOf(clip(listOf(cue())).copy(captionStyle = CaptionStyle(44f, 0.65f), captionsEnabled = false)))
        assertEquals(p, ProjectCodec.decode(ProjectCodec.encode(p)))
    }
    @Test fun `v2 migration preserves previous features and adds empty subtitles`() {
        val p = ProjectCodec.decode(requireNotNull(javaClass.getResource("/projects/v2.json")).readText())
        assertEquals(PROJECT_VERSION, p.schemaVersion)
        assertTrue(p.clips.single().captions.isEmpty()); assertTrue(p.clips.single().captionsEnabled)
        assertEquals("Static title", p.clips.single().effects.single().text)
        assertEquals(TransitionKind.FADE_WHITE, p.clips.single().transitionToNext.kind)
        assertEquals(500L, p.musicTracks.single().fadeInMs)
        assertEquals(p, ProjectCodec.decode(ProjectCodec.encode(p)))
    }
    @Test fun `caption edits participate in undo redo`() {
        val p = Project(clips = listOf(clip())); val h = ProjectHistory(p)
        h.apply(Timeline.update(p, p.clips.single().id) { it.copy(captions = listOf(cue())) })
        assertEquals(p, h.undo())
        assertEquals(1, h.redo().clips.single().captions.size)
    }
    @Test fun `oversize utf8 projects fail before saving unreadable files`() {
        val cues = List(500) { cue(it * 10L, it * 10L + 5, "界".repeat(160)) }
        val p = Project(clips = List(10) { clip(cues) })
        p.validate()
        assertFailsWith<IllegalArgumentException> { ProjectCodec.encode(p) }
    }
}
