package dev.pocketcut.core

import kotlin.test.*
import org.junit.Test

class MusicMigrationTest {
    private val legacyMusic = """{"uri":"content://music/legacy","name":"Song","volume":0.6}"""

    @Test fun `schemas one through four migrate missing null and present music without changing identity on reopen`() {
        for (versionField in listOf("") + (1..4).map { "\"schemaVersion\":$it," }) {
            fun project(music: String) = """{$versionField"id":"stable-film"$music}"""
            for (music in listOf("", ",\"music\":null")) assertTrue(ProjectCodec.decode(project(music)).musicTracks.isEmpty())
            val text = project(",\"music\":$legacyMusic")
            val migrated = ProjectCodec.decode(text)
            val track = migrated.musicTracks.single()
            assertEquals(PROJECT_VERSION, migrated.schemaVersion)
            assertTrue(track.id.isNotBlank()); assertEquals(track.id, ProjectCodec.decode(text).musicTracks.single().id)
            assertEquals(0L, track.crossfadeToNextMs); assertEquals(0.6f, track.volume)
            assertEquals("content://music/legacy", track.uri); assertNull(track.sourceDurationMs)
            assertEquals(migrated, ProjectCodec.decode(ProjectCodec.encode(migrated)))
        }
    }

    @Test fun `migrated trimmed music retains the original start gain fades and nonlooping end`() {
        val legacy = requireNotNull(javaClass.getResource("/projects/v2.json")).readText()
        val project = ProjectCodec.decode(legacy)
        val placed = MusicTimeline.create(project.musicTracks, 20_000).single()
        assertEquals(2_000L, placed.plan.startAtMs)
        assertEquals(4_000L, placed.plan.durationMs)
        assertEquals(listOf(MusicSegment(1_000, 5_000, 0)), placed.plan.segments)
        assertEquals(0.2f, placed.track.volume)
        assertEquals(500L, placed.envelope.fadeInMs); assertEquals(1_000L, placed.envelope.fadeOutMs)
    }

    @Test fun `schema five persists order and identity independent of source URI and settings`() {
        val a = MusicTrack("content://same", "Song", sourceDurationMs = 5_000, crossfadeToNextMs = 800)
        val b = MusicTrack("content://same", "Song", sourceDurationMs = 5_000, loop = false)
        assertNotEquals(a.id, b.id)
        val edit = Project(musicTracks = listOf(b, a.copy(startAtMs = 300)))
        val text = ProjectCodec.encode(edit)
        assertFalse("\"music\":" in text)
        assertEquals(edit, ProjectCodec.decode(text))
        assertEquals(listOf(b.id, a.id), ProjectCodec.decode(text).musicTracks.map { it.id })
    }

    @Test fun `mixed schemas missing current IDs and unrecognized data fail closed`() {
        val current = """{"uri":"content://music/now","name":"Song","id":"stable"}"""
        val malformed = listOf(
            """{"schemaVersion":5,"music":null}""",
            """{"schemaVersion":5,"musicTracks":[$legacyMusic]}""",
            """{"schemaVersion":5,"musicTracks":[$current,$current]}""",
            """{"schemaVersion":5,"musicTracks":null}""",
            """{"schemaVersion":4,"music":$current}""",
            """{"schemaVersion":4,"music":{"uri":"content://music/1","name":"S","crossfadeToNextMs":0}}""",
            """{"schemaVersion":4,"music":false}""",
            """{"schemaVersion":4,"music":null,"musicTracks":[]}""",
            """{"schemaVersion":4,"music":{"uri":"content://music/1","name":"S","unknown":true}}""",
            """{"schemaVersion":4,"music":null,"unexpected":true}""",
            """{"schemaVersion":"4","music":null}""",
            """{"schemaVersion":7,"musicTracks":[]}""",
        )
        malformed.forEach { text -> assertFailsWith<IllegalArgumentException>(text) { ProjectCodec.decode(text) } }
    }
}
