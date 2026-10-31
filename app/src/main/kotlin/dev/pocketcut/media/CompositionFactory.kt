package dev.pocketcut.media

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import dev.pocketcut.core.Project
import dev.pocketcut.core.MusicPlan
import dev.pocketcut.core.TransitionTimeline

@androidx.annotation.OptIn(UnstableApi::class)
object CompositionFactory {
    fun create(project: Project): Composition {
        project.validate()
        require(project.clips.isNotEmpty()) { "Add at least one video before exporting" }
        val items = project.clips.map { clip ->
            val audio = mutableListOf<AudioProcessor>(VolumeProcessor(clip.volume))
            val video = EffectCompiler.videoEffects(clip, project.output).toMutableList()
            if (clip.speed != 1f) {
                val linked = Effects.createExperimentalSpeedChangingEffect(object : SpeedProvider {
                    override fun getSpeed(timeUs: Long): Float = clip.speed
                    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
                })
                audio.add(linked.first)
                video.add(linked.second)
            }
            EditedMediaItem.Builder(EffectCompiler.mediaItem(clip))
                .setDurationUs(clip.sourceDurationMs * 1_000)
                .setEffects(Effects(audio, video)).build()
        }
        val sequences = mutableListOf(EditedMediaItemSequence.Builder(items)
            .experimentalSetForceAudioTrack(true).build())
        project.music?.let { music ->
            val plan = MusicPlan.create(music, project.durationMs)
            if (plan.segments.isNotEmpty()) {
                val sequence = EditedMediaItemSequence.Builder().experimentalSetForceAudioTrack(true)
                if (plan.startAtMs > 0) sequence.addGap(plan.startAtMs * 1_000)
                plan.segments.forEach { segment ->
                    val mediaItem = MediaItem.Builder().setUri(music.uri)
                        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(segment.sourceStartMs).setEndPositionMs(segment.sourceEndMs).build())
                        .build()
                    sequence.addItem(EditedMediaItem.Builder(mediaItem)
                        .setRemoveVideo(true)
                        .setEffects(Effects(listOf(EnvelopeVolumeProcessor(
                            music.volume, plan.durationMs, segment.offsetInBedMs, music.fadeInMs, music.fadeOutMs,
                        )), emptyList())).build())
                }
                sequences.add(sequence.build())
            }
        }
        val transitions = TransitionTimeline(project)
        return Composition.Builder(sequences)
            // Apply after speed mapping in project time, not in per-item timestamp coordinates.
            .setEffects(Effects(emptyList(), if (transitions.windows.isEmpty()) emptyList() else listOf(TransitionEffect(transitions))))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }
}
