package dev.pocketcut

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pocketcut.core.*
import dev.pocketcut.media.CompositionFactory
import dev.pocketcut.media.TransitionEffect
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Builds graphs only. Does not create, export, delete or modify any user media. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class CompositionFactoryTest {
    private fun project() = Project(clips = listOf(
        VideoClip(uri = "content://fixture/video/1", name = "First", sourceDurationMs = 4_000,
            transitionToNext = TransitionSpec(TransitionKind.FADE_BLACK)),
        VideoClip(uri = "content://fixture/video/2", name = "Second", sourceDurationMs = 4_000),
    ))
    @Test fun transitionIsGlobalAndMusicIsFiniteTrimmedAndOffset() {
        val p = project().copy(musicTracks = listOf(MusicTrack("content://fixture/audio/1", "Song", sourceDurationMs = 4_000,
            trimStartMs = 1_000, trimEndMs = 4_000, startAtMs = 1_000, fadeInMs = 500, fadeOutMs = 500)))
        val composition = CompositionFactory.create(p)
        assertEquals(2, composition.sequences.size)
        assertTrue(composition.effects.videoEffects.single() is TransitionEffect)
        val music = composition.sequences[1]
        assertFalse(music.isLooping)
        assertEquals(4, music.editedMediaItems.size) // Initial silence + 3 repeats, last clipped to 1s.
        assertEquals(1_000_000L, music.editedMediaItems[0].durationUs)
        // Preview needs the unclipped source duration even for the short final repeat.
        assertTrue(music.editedMediaItems.drop(1).all { it.durationUs == 4_000_000L })
        val finalClip = music.editedMediaItems.last().mediaItem.clippingConfiguration
        assertEquals(1_000L, finalClip.startPositionMs)
        assertEquals(2_000L, finalClip.endPositionMs)
    }
    @Test fun serialVideoKeepsDefaultCompositorEvenWithMultipleAudioInputs() {
        val film = project().copy(musicTracks = listOf(
            MusicTrack("content://fixture/music/1", "A", sourceDurationMs = 2_000, loop = false, crossfadeToNextMs = 500),
            MusicTrack("content://fixture/music/2", "B", sourceDurationMs = 2_000, loop = false)))
        val composition = CompositionFactory.create(film)
        assertEquals(3, composition.sequences.size)
        assertSame(androidx.media3.common.VideoCompositorSettings.DEFAULT, composition.videoCompositorSettings)
    }

    @Test fun shortMusicHasSeekableSilenceToTheEndOfTheVideo() {
        val p = project().copy(musicTracks = listOf(MusicTrack("content://fixture/audio/1", "Song", sourceDurationMs = 1000,
            startAtMs = 2000, loop = false)))
        val lane = CompositionFactory.create(p).sequences[1].editedMediaItems
        assertEquals(listOf(2_000_000L, 1_000_000L, 5_000_000L), lane.map { it.durationUs })
    }
    @Test fun playlistReusesTwoSeekableAudioLanesAcrossOverlapsAndGaps() {
        fun song(name: String) = MusicTrack("content://fixture/$name", name, sourceDurationMs = 1_000, loop = false)
        val p = project().copy(musicTracks = listOf(song("A").copy(startAtMs = 500, crossfadeToNextMs = 400),
            song("B").copy(crossfadeToNextMs = 300), song("C"), song("D").copy(startAtMs = 700)))
        val lanes = CompositionFactory.create(p).sequences.drop(1)
        assertEquals(2, lanes.size)
        assertTrue(lanes.all { it.trackTypes == setOf(C.TRACK_TYPE_AUDIO) && !it.isLooping })
        fun parts(index: Int) = lanes[index].editedMediaItems.map { item ->
            item.mediaItem.localConfiguration?.uri?.lastPathSegment ?: "gap:${item.durationUs / 1_000}"
        }
        assertEquals(listOf("gap:500", "A", "gap:300", "C", "gap:700", "D", "gap:3500"), parts(0))
        assertEquals(listOf("gap:1100", "B", "gap:5900"), parts(1))
    }

    @Test fun nonOverlappingPlaylistNeedsOnlyOneMusicLane() {
        val tracks = List(4) { MusicTrack("content://fixture/$it", "Song $it", sourceDurationMs = 1_000, loop = false) }
        val music = CompositionFactory.create(project().copy(musicTracks = tracks)).sequences.drop(1).single()
        assertEquals(tracks.map { it.uri }, music.editedMediaItems.mapNotNull { it.mediaItem.localConfiguration?.uri?.toString() })
    }

    @Test fun roundedMillisecondMusicEndDoesNotExtendFractionalSpeedVideo() {
        val film = project().let { it.copy(clips = listOf(it.clips.first().copy(trimEndMs = 1_501, speed = 1.5f)),
            musicTracks = listOf(MusicTrack("content://fixture/long", "Song", sourceDurationMs = 4_000))) }
        assertEquals(1_001L, film.durationMs)
        val audio = CompositionFactory.create(film).sequences[1].editedMediaItems.single()
        assertEquals(1_000_666L, audio.mediaItem.clippingConfiguration.endPositionUs)
    }

    @Test fun overlappingFootageReusesTwoPaddedLanesAndAppliesEffectsBeforeBlending() {
        val clips = List(20) { index -> VideoClip(uri = "content://fixture/$index", name = "$index", sourceDurationMs = 4_000,
            transitionToNext = TransitionSpec(if (index % 3 == 1) TransitionKind.FADE_BLACK else TransitionKind.CROSS_DISSOLVE, 600),
            captions = listOf(CaptionCue(startMs = 0, endMs = 4_000, text = "Input $index")),
            motion = MotionPreset.ZOOM_IN.on(VideoClip(uri = "content://fixture/m", name = "Motion", sourceDurationMs = 4_000))) }
        val film = Project(clips = clips)
        val graph = CompositionFactory.create(film)
        assertEquals(2, graph.sequences.size)
        assertTrue(graph.effects.videoEffects.single() is TransitionEffect)
        graph.sequences.forEach { lane ->
            assertEquals(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO), lane.trackTypes)
            assertEquals(film.durationMs * 1_000, lane.editedMediaItems.sumOf { it.durationUs })
            assertTrue(lane.editedMediaItems.any { it.mediaItem.localConfiguration == null })
            lane.editedMediaItems.filter { it.mediaItem.localConfiguration != null }.forEach { item ->
                assertTrue(item.effects.videoEffects.any { it is androidx.media3.effect.OverlayEffect })
                assertTrue(item.effects.audioProcessors.single() is dev.pocketcut.media.EnvelopeVolumeProcessor)
            }
        }
        val layout = FilmLayout(clips)
        val firstOverlap = layout.entries[1].startMs + 300
        assertEquals(0.5f, graph.videoCompositorSettings.getOverlaySettings(0, (firstOverlap * 1_000).toLong()).alphaScale, 0.001f)
        assertEquals(1f, graph.videoCompositorSettings.getOverlaySettings(1, (firstOverlap * 1_000).toLong()).alphaScale, 0.001f)
    }

    @Test fun imageInputsHaveFiniteDurationFrameRateAndNoSourceAudio() {
        val photo = VideoClip(uri = "content://fixture/still.png", name = "Still", sourceDurationMs = 5_000,
            mediaKind = MediaKind.IMAGE, trimStartMs = 1_000, trimEndMs = 4_000, speed = 2f,
            transitionToNext = TransitionSpec(TransitionKind.CROSS_DISSOLVE, 600))
        val graph = CompositionFactory.create(Project(clips = listOf(photo, project().clips.first())))
        val item = graph.sequences.first().editedMediaItems.first()
        assertEquals(3_000L, item.mediaItem.localConfiguration!!.imageDurationMs)
        assertEquals(3_000_000L, item.durationUs)
        assertEquals(30, item.frameRate)
        assertTrue(item.removeAudio)
        assertEquals(2f, item.speedProvider.getSpeed(0), 0f)
        assertEquals(androidx.media3.common.MediaItem.ClippingConfiguration.UNSET, item.mediaItem.clippingConfiguration)
    }

    @Test fun musicAfterFilmEndCreatesNoAdditionalSequence() {
        val p = project().copy(musicTracks = listOf(MusicTrack("content://fixture/audio/1", "Song", sourceDurationMs = 1_000, startAtMs = 10_000)))
        assertEquals(1, CompositionFactory.create(p).sequences.size)
    }
}
