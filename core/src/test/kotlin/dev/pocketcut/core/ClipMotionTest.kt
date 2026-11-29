package dev.pocketcut.core

import org.junit.Test
import kotlin.test.*

class ClipMotionTest {
    private val source = VideoClip(uri = "content://fixture/a", name = "A", sourceDurationMs = 2_500, trimStartMs = 300, trimEndMs = 1_500)
    private val push = ClipMotion(MotionKeyframe(300), MotionKeyframe(1_500, 3f, 1f, 0.5f))

    private fun assertPose(expected: MotionTransform, actual: MotionTransform) {
        assertEquals(expected.zoom, actual.zoom, 0.00001f)
        assertEquals(expected.translateX, actual.translateX, 0.00001f)
        assertEquals(expected.translateY, actual.translateY, 0.00001f)
    }

    @Test fun `source curve holds endpoints and interpolates actual translation with zoom`() {
        assertPose(MotionTransform(), push.atSourceMs(0.0))
        assertPose(MotionTransform(1.5f, -0.5f, 0.25f), push.atSourceMs(600.0))
        assertPose(MotionTransform(2f, -1f, 0.5f), push.atSourceMs(900.0))
        assertPose(MotionTransform(3f, -2f, 1f), push.atSourceMs(2_000.0))
        assertPose(MotionTransform(1.3125f, -0.3125f, 0.15625f), push.copy(curve = MotionCurve.EASE_IN_OUT).atSourceMs(600.0))
    }

    @Test fun `interior trim split ripple deletion and duplicate retain source keyframes without re-easing`() {
        val clip = source.copy(speed = 2f, motion = push.copy(curve = MotionCurve.EASE_IN_OUT))
        val p = Project(clips = listOf(clip))
        val initial = ClipMotionTimeline(p)
        val split = Timeline.split(p, clip.id, 775)
        assertTrue(split.clips.all { it.motion == clip.motion })
        val afterSplit = ClipMotionTimeline(split)
        for (frame in listOf(0.0, 237.499, 237.5, 237.501, 415.0, 577.0)) {
            assertPose(initial.atProjectMs(frame), afterSplit.atProjectMs(frame))
        }
        val trimmed = ClipMotionTimeline(Timeline.trim(p, clip.id, 775, 1_455))
        assertPose(initial.atProjectMs(237.5), trimmed.atProjectMs(0.0))
        val removed = ClipMotionTimeline(Timeline.removeRange(p, clip.id, 775, 1_025))
        assertPose(initial.atProjectMs(362.5), removed.atProjectMs(237.5))
        val duplicate = ClipMotionTimeline(Timeline.duplicate(p, clip.id))
        assertPose(initial.atProjectMs(588.5), duplicate.atProjectMs(clip.outputDurationExactMs + 588.5))
    }

    @Test fun `only the active clip moves across fractional speed-adjusted boundaries even after backward seeks`() {
        val lead = source.copy(id = "lead", trimStartMs = 0, trimEndMs = 201, speed = 2f)
        val moving = source.copy(speed = 0.5f, motion = push)
        val p = Project(clips = listOf(lead, moving, lead.copy(id = "tail")))
        val timeline = ClipMotionTimeline(p)
        assertEquals(1, timeline.clipIndexAtProjectMs(100.5)); assertEquals(2, timeline.clipIndexAtProjectMs(2_500.5))
        assertPose(MotionTransform(), timeline.atProjectMs(2_500.5))
        assertPose(push.atSourceMs(750.0), timeline.atProjectMs(1_000.5))
        assertPose(push.atSourceMs(301.0), timeline.atProjectMs(102.5))
        assertPose(MotionTransform(), timeline.atProjectMs(100.499))
        assertEquals(-1, timeline.clipIndexAtProjectMs(-0.1)); assertEquals(-1, timeline.clipIndexAtProjectMs(2_601.0))
        val moved = ClipMotionTimeline(Timeline.move(p, moving.id, -1))
        assertPose(push.atSourceMs(750.0), moved.atProjectMs(900.0))
    }

    @Test fun `presets use current trim and pan right looks right without exposing blank canvas`() {
        MotionPreset.entries.forEach { preset ->
            val m = preset.on(source)
            m.validate(source.sourceDurationMs)
            assertEquals(source.trimStartMs, m.start.sourceMs); assertEquals(source.trimEndMs, m.end.sourceMs)
        }
        val pan = MotionPreset.PAN_RIGHT.on(source)
        assertPose(MotionTransform(1.5f, 0.5f), pan.atSourceMs(300.0))
        assertPose(MotionTransform(1.5f, -0.5f), pan.atSourceMs(1_500.0))
    }

    @Test fun `round trip preserves motion history and migrates an actual v3 clip to no motion`() {
        val v3 = """{"schemaVersion":3,"id":"old","name":"Old","clips":[{"id":"v","uri":"content://fixture/old","name":"Old clip","sourceDurationMs":2500,"trimStartMs":300,"speed":2.0,"captions":[{"id":"sub","startMs":310,"endMs":600,"text":"Old subtitle"}]}]}"""
        val old = ProjectCodec.decode(v3)
        val clip = old.clips.single()
        assertEquals(PROJECT_VERSION, old.schemaVersion); assertNull(clip.motion)
        assertEquals(2f, clip.speed); assertEquals("Old subtitle", clip.captions.single().text)
        val history = ProjectHistory(old)
        history.apply(Timeline.update(old, clip.id) { it.copy(motion = push) })
        val encoded = ProjectCodec.encode(history.current)
        assertEquals(history.current, ProjectCodec.decode(encoded))
        assertNull(history.undo().clips.single().motion); assertEquals(push, history.redo().clips.single().motion)
        assertFailsWith<IllegalArgumentException> { ProjectCodec.decode(encoded.replace("\"LINEAR\"", "\"UNKNOWN\"")) }
    }

    @Test fun `invalid keyframes and unsafe transforms fail project validation`() {
        val badKeys = listOf(push.start.copy(sourceMs = -1), push.start.copy(sourceMs = 1_500), push.start.copy(zoom = Float.NaN),
            push.start.copy(zoom = 0.9f), push.start.copy(zoom = 3.01f), push.start.copy(focusX = Float.POSITIVE_INFINITY), push.start.copy(focusY = -1.01f))
        for (m in badKeys.map { push.copy(start = it) } + push.copy(end = push.end.copy(sourceMs = 2_501))) {
            assertFailsWith<IllegalArgumentException> { Project(clips = listOf(source.copy(motion = m))).validate() }
        }
    }
}
