package dev.pocketcut.core

import kotlin.test.*

class FilmLayoutTest {
    private fun clip(id: String, span: Long = 4_000, speed: Float = 1f, dissolve: Long = 1_000) = VideoClip(
        id = id, uri = "content://fixture/$id", name = id, sourceDurationMs = 10_000,
        trimStartMs = 1_000, trimEndMs = 1_000 + span, speed = speed,
        transitionToNext = TransitionSpec(TransitionKind.CROSS_DISSOLVE, dissolve),
    )

    @Test fun overlapsShortenFilmAndBothInputsKeepTheirSourceClocks() {
        val clips = listOf(clip("a", speed = 2f), clip("b", speed = 0.5f), clip("c"))
        val project = Project(clips = clips)
        val layout = FilmLayout(clips)
        assertEquals(listOf(0.0, 1_000.0, 8_000.0), layout.entries.map { it.startMs })
        assertEquals(12_000L, project.durationMs)
        assertEquals(listOf(0, 1, 0), layout.entries.map { it.lane })
        val clock = FilmClock(clips)
        assertEquals("b", clock.displayedClip(1_500)?.id)
        assertEquals(3_000L, clock.relativeSourceMs("a", 1_500))
        assertEquals(250L, clock.relativeSourceMs("b", 1_500))
        assertNull(clock.relativeSourceMs("a", 2_000))
        assertEquals(0.5f, layout.entries[0].gainAt(1_500.0))
        assertEquals(0.5f, layout.entries[1].gainAt(1_500.0))
        assertTrue(TransitionTimeline(project).windows.isEmpty())
        for (zoom in listOf(1, 2, 4, 8)) {
            val ruler = ReviewRuler(clips, zoom)
            repeat(ruler.count) { i ->
                val mark = ruler.mark(i)
                assertEquals(mark.sourceMs - mark.clip.trimStartMs, clock.relativeSourceMs(mark.clip.id, mark.filmMs))
            }
        }
    }

    @Test fun halfNeighborCapPreventsTripleOverlapAndIncludesFractionalSpeeds() {
        val clips = listOf(clip("a", 301, 2f, 3_000), clip("b", 201, 1.5f, 3_000), clip("c", 401, 2f, 3_000))
        val layout = FilmLayout(clips)
        assertEquals(67.0, layout.entries[0].outgoingOverlapMs)
        assertEquals(67.0, layout.entries[1].outgoingOverlapMs)
        assertEquals(351.0, layout.durationExactMs)
        assertEquals(layout.entries[0].endMs, layout.entries[2].startMs)
        repeat(351) { t -> assertTrue(layout.entries.count { it.contains(t.toDouble()) } <= 2) }
        assertEquals(layout.entries[2], layout.entryAt(150.5))
    }

    @Test fun colorDipsAndDormantLastDissolveKeepTheirLegacyDurations() {
        val first = clip("a").copy(transitionToNext = TransitionSpec(TransitionKind.FADE_WHITE, 600))
        val project = Project(clips = listOf(first, clip("b")))
        assertEquals(8_000L, project.durationMs)
        assertFalse(FilmLayout(project.clips).hasOverlaps)
        assertEquals(TransitionBlend(0f, 1f), TransitionTimeline(project).blendAt(4_000.0))
        assertEquals(4_000L, Project(clips = listOf(clip("a"))).durationMs)
    }

    @Test fun colorDipBesideOverlapUsesShortenedClockAndSelectedOutgoingClipRemainsEditable() {
        val clips = listOf(clip("a"), clip("b").copy(transitionToNext = TransitionSpec(TransitionKind.FADE_BLACK, 600)), clip("c"))
        val project = Project(clips = clips)
        val window = TransitionTimeline(project).windows.single()
        assertEquals(7_000.0, window.centerMs)
        assertEquals(TransitionBlend(0f, 0f), TransitionTimeline(project).blendAt(7_000.0))
        val editor = SegmentEditor(project, "a", 3_500)
        assertTrue(editor.can(SegmentAction.TRIM_END))
        val result = editor.apply(SegmentAction.TRIM_END)
        assertEquals(4_500L, result.project.clips[0].trimEndMs)
        assertEquals(3_499L, result.positionMs)
        assertEquals(4_499L, result.project.clips[0].trimStartMs + FilmClock(result.project.clips).relativeSourceMs("a", result.positionMs)!!)
    }

    @Test fun motionAndSubtitlesUseEachInputsPlacementNotTheSelectedInput() {
        fun decorated(id: String) = clip(id).copy(
            motion = ClipMotion(MotionKeyframe(1_000), MotionKeyframe(5_000, 3f)),
            captions = listOf(CaptionCue(startMs = 1_000, endMs = 5_000, text = id)))
        val p = Project(clips = listOf(decorated("a"), decorated("b")))
        assertEquals("a", CaptionTimeline(p, "a").at(3_500.0)?.text)
        assertEquals("b", CaptionTimeline(p, "b").at(3_500.0)?.text)
        assertEquals(1.25f, ClipMotionTimeline(p).atProjectMs(3_500.0).zoom)
        val roundTrip = ProjectCodec.decode(ProjectCodec.encode(p))
        assertEquals(7_000L, roundTrip.durationMs)
        assertEquals(TransitionKind.CROSS_DISSOLVE, roundTrip.clips.first().transitionToNext.kind)
    }
}
