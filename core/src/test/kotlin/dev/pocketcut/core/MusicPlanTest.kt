package dev.pocketcut.core

import kotlin.test.*
import org.junit.Test

class MusicPlanTest {
    private fun music() = MusicTrack("content://audio/1", "Song", sourceDurationMs = 10_000, trimStartMs = 1_000, trimEndMs = 4_000)
    @Test fun `loop repeats only trimmed source and truncates final repeat`() {
        val p = MusicPlan.create(music().copy(startAtMs = 1_000), 8_000)
        assertEquals(7_000L, p.durationMs)
        assertEquals(1_000L, p.startAtMs)
        assertEquals(listOf(0L, 3_000L, 6_000L), p.segments.map { it.offsetInBedMs })
        assertEquals(listOf(4_000L, 4_000L, 2_000L), p.segments.map { it.sourceEndMs })
        assertTrue(p.segments.all { it.sourceStartMs == 1_000L })
        assertEquals(p.durationMs, p.segments.sumOf { it.durationMs })
    }
    @Test fun `nonloop music ends at source end or film end whichever comes first`() {
        assertEquals(3_000L, MusicPlan.create(music().copy(loop = false), 20_000).durationMs)
        assertEquals(1_500L, MusicPlan.create(music().copy(loop = false), 1_500).durationMs)
    }
    @Test fun `offset at or beyond end produces no music`() {
        assertTrue(MusicPlan.create(music().copy(startAtMs = 5_000), 5_000).segments.isEmpty())
        assertTrue(MusicPlan.create(music().copy(startAtMs = 5_001), 5_000).segments.isEmpty())
        assertTrue(MusicPlan.create(music(), 0).segments.isEmpty())
    }
    @Test fun `bounded repeats reject pathological timelines without allocating them`() {
        assertEquals(1_000, MusicPlan.create(music(), 3_000_000).segments.size)
        assertFailsWith<IllegalArgumentException> { MusicPlan.create(music(), 3_000_001) }
    }
    @Test fun `legacy metadata must be resolved before planning`() {
        assertFailsWith<IllegalArgumentException> { MusicPlan.create(MusicTrack("content://audio/1", "Legacy"), 1_000) }
    }
    @Test fun `invalid music trim offsets fades and metadata are rejected`() {
        listOf(music().copy(trimStartMs = -1), music().copy(trimEndMs = 10_001), music().copy(trimEndMs = 1_099),
            music().copy(startAtMs = -1), music().copy(fadeInMs = -1), music().copy(fadeOutMs = 10_001),
            music().copy(volume = Float.NaN), music().copy(sourceDurationMs = null)
        ).forEach { assertFailsWith<IllegalArgumentException> { it.validate() } }
    }
    @Test fun `gain ramps once over the full bed including offset repeat segments`() {
        assertEquals(0f, AudioEnvelope.gainAt(0.0, 10_000, 0.8f, 2_000, 2_000))
        assertEquals(0.4f, AudioEnvelope.gainAt(1_000.0, 10_000, 0.8f, 2_000, 2_000))
        assertEquals(0.8f, AudioEnvelope.gainAt(3_000.0, 10_000, 0.8f, 2_000, 2_000))
        assertEquals(0.4f, AudioEnvelope.gainAt(9_000.0, 10_000, 0.8f, 2_000, 2_000))
        assertEquals(0f, AudioEnvelope.gainAt(10_000.0, 10_000, 0.8f, 2_000, 2_000))
    }
    @Test fun `no fades preserves gain and short fades clamp without overlap`() {
        assertEquals(0.5f, AudioEnvelope.gainAt(0.0, 1_000, 0.5f, 0, 0))
        assertEquals(1f, AudioEnvelope.gainAt(500.0, 1_000, 1f, 10_000, 10_000))
        assertEquals(0.5f, AudioEnvelope.gainAt(250.0, 1_000, 1f, 10_000, 10_000))
        assertEquals(0f, AudioEnvelope.gainAt(-1.0, 1_000, 1f, 0, 0))
    }
}
