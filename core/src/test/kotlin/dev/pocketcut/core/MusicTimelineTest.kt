package dev.pocketcut.core

import kotlin.test.*
import org.junit.Test

class MusicTimelineTest {
    // Use a nonzero source trim and repeat the same URI: neither determines placement or identity.
    private fun song(id: String, span: Long = 1_000) = MusicTrack(
        uri = "content://audio/shared", name = id, id = id, sourceDurationMs = span + 600,
        trimStartMs = 500, trimEndMs = 500 + span, loop = true, volume = 1f,
    )

    private fun PlacedMusic.gainAtFilm(ms: Double) = envelope.at(ms - plan.startAtMs)

    @Test fun `gaps are relative and only the tail loops its trimmed source`() {
        val first = song("first").copy(startAtMs = 250, crossfadeToNextMs = 400)
        val second = song("second", 600).copy(startAtMs = 200)
        val last = song("last", 500)
        val placed = MusicTimeline.create(listOf(first, second, last), 3_300)
        assertEquals(listOf(first, second, last), placed.map { it.track })
        assertEquals(listOf(250L, 1_450L, 2_050L), placed.map { it.plan.startAtMs })
        assertEquals(listOf(1_000L, 600L, 1_250L), placed.map { it.plan.durationMs })
        assertEquals(listOf(0L, 0L, 0L), placed.map { it.envelope.overlapOutMs })
        assertEquals(listOf(
            MusicSegment(500, 1_000, 0), MusicSegment(500, 1_000, 500), MusicSegment(500, 750, 1_000),
        ), placed.last().plan.segments)
        assertEquals(500L, MusicTimeline.create(listOf(last.copy(loop = false)), 3_300).single().plan.durationMs)
    }

    @Test fun `short middle trim caps both complementary ramps without a triple overlap`() {
        val songs = listOf(song("A", 4_000), song("B", 301), song("C", 2_000)).map {
            it.copy(crossfadeToNextMs = 10_000)
        }
        val (a, b, c) = MusicTimeline.create(songs, 8_000)
        assertEquals(listOf(0L, 3_850L, 4_001L), listOf(a, b, c).map { it.plan.startAtMs })
        assertEquals(150L, a.envelope.overlapOutMs); assertEquals(150L, b.envelope.overlapInMs)
        assertEquals(150L, b.envelope.overlapOutMs); assertEquals(150L, c.envelope.overlapInMs)
        for (t in listOf(3_850.0, 3_925.5, 3_999.5, 4_000.0, 4_001.0, 4_075.5, 4_150.5, 4_151.0)) {
            val gains = listOf(a, b, c).map { it.gainAtFilm(t) }
            assertTrue(gains.count { it > 0f } <= 2)
            assertEquals(1f, gains.sum(), 0.00001f, "film ms $t")
        }
    }

    @Test fun `truncating the film preserves clip positions and the audible prefix of a crossfade`() {
        val songs = listOf(song("A").copy(crossfadeToNextMs = 400), song("B"), song("C").copy(startAtMs = 80))
        val full = MusicTimeline.create(songs, 3_000)
        for (film in listOf(0L, 599L, 600L, 601L, 800L, 1_000L, 1_001L)) {
            val placed = MusicTimeline.create(songs, film)
            assertEquals(listOf(0L, 600L, 1_680L), placed.map { it.plan.startAtMs })
            for ((p, original) in placed.zip(full)) {
                assertEquals(if (p.plan.durationMs == 0L) emptyList() else listOf(MusicSegment(500, 500 + p.plan.durationMs, 0)), p.plan.segments)
                for (ms in 0 until film) assertEquals(original.gainAtFilm(ms.toDouble()), p.gainAtFilm(ms.toDouble()))
                assertEquals(0f, p.gainAtFilm(film.toDouble()))
            }
        }
        assertTrue(MusicTimeline.create(emptyList(), 0).isEmpty())
    }

    @Test fun `manual fades remain independent on both sides of an overlapping join`() {
        val (a, b) = MusicTimeline.create(listOf(song("A").copy(crossfadeToNextMs = 400, fadeOutMs = 400),
            song("B").copy(fadeInMs = 100, fadeOutMs = 200, loop = false)), 2_000)
        assertEquals(.25f, a.gainAtFilm(800.0)) // Halfway through both the manual fade and the crossfade.
        assertEquals(.0625f, b.gainAtFilm(650.0)) // 1/8 transition gain times 1/2 user fade-in.
        assertEquals(.5f, b.gainAtFilm(800.0))
        assertEquals(.5f, b.gainAtFilm(1500.0)) // Its own fade-out is unrelated to the preceding join.
    }

    @Test fun `manual fades reach silence at either source or film cut including on a partial final loop`() {
        val ending = song("tail").copy(fadeOutMs = 600)
        for ((track, film, end, halfGainAt) in listOf(
            EndCase(ending.copy(loop = false), 2_000, 1_000, 750.0),
            EndCase(ending, 2_155, 2_155, 1_855.0),
            EndCase(ending, 1, 1, 0.75),
        )) {
            val p = MusicTimeline.create(listOf(track), film).single()
            assertEquals(0.5f, p.gainAtFilm(halfGainAt))
            assertEquals(0f, p.gainAtFilm(end.toDouble()))
        }
    }
    private data class EndCase(val track: MusicTrack, val film: Long, val end: Long, val halfGainAt: Double)

    @Test fun `segment budget is global and rejects huge duration without expanding it`() {
        val songs = listOf(song("A", 100), song("B", 100))
        val exact = MusicTimeline.create(songs, 100_000)
        assertEquals(listOf(1, 999), exact.map { it.plan.segments.size })
        for (film in listOf(100_001L, Long.MAX_VALUE, -1)) {
            assertFailsWith<IllegalArgumentException> { MusicTimeline.create(songs, film) }
        }
    }

    @Test fun `validate every input even when off-film and cap audio clip count separately`() {
        val limit = List(200) { song("music-$it") }
        assertEquals(200, MusicTimeline.create(limit, 0).size)
        for (bad in listOf(limit + song("extra"), listOf(song("same"), song("same")), listOf(song(" ")),
            listOf(song("bad").copy(crossfadeToNextMs = -1)), listOf(song("bad").copy(crossfadeToNextMs = 10_001)),
            listOf(song("bad").copy(trimStartMs = Long.MAX_VALUE, trimEndMs = Long.MIN_VALUE)))) {
            assertFailsWith<IllegalArgumentException> { MusicTimeline.create(bad, 0) }
            assertFailsWith<IllegalArgumentException> { Project(musicTracks = bad).validate() }
        }
    }
}
