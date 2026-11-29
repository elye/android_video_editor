package dev.pocketcut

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
        val p = project().copy(music = MusicTrack("content://fixture/audio/1", "Song", sourceDurationMs = 4_000,
            trimStartMs = 1_000, trimEndMs = 4_000, startAtMs = 1_000, fadeInMs = 500, fadeOutMs = 500))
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
    @Test fun shortMusicHasSeekableSilenceToTheEndOfTheVideo() {
        val p = project().copy(music = MusicTrack("content://fixture/audio/1", "Song", sourceDurationMs = 1000,
            startAtMs = 2000, loop = false))
        val lane = CompositionFactory.create(p).sequences[1].editedMediaItems
        assertEquals(listOf(2_000_000L, 1_000_000L, 5_000_000L), lane.map { it.durationUs })
    }
    @Test fun musicAfterFilmEndCreatesNoAdditionalSequence() {
        val p = project().copy(music = MusicTrack("content://fixture/audio/1", "Song", sourceDurationMs = 1_000, startAtMs = 10_000))
        assertEquals(1, CompositionFactory.create(p).sequences.size)
    }
}
