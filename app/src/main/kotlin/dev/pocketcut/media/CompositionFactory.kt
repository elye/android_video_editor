package dev.pocketcut.media

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import dev.pocketcut.core.Project
import dev.pocketcut.core.MusicPlan

@androidx.annotation.OptIn(UnstableApi::class)
object CompositionFactory {
    fun create(project: Project, onPictureAspect: ((clipId: String, aspect: Float) -> Unit)? = null): Composition {
        project.validate()
        require(project.clips.isNotEmpty()) { "Add at least one video before exporting" }
        val items = project.clips.map { clip ->
            val item = EditedMediaItem.Builder(EffectCompiler.mediaItem(clip))
                .setDurationUs(clip.sourceDurationMs * 1_000)
                .setEffects(Effects(listOf(VolumeProcessor(clip.volume)), EffectCompiler.videoEffects(clip, project.output,
                    onPictureAspect?.let { report -> { aspect -> report(clip.id, aspect) } })))
            if (clip.speed != 1f) item.setSpeed(object : SpeedProvider {
                override fun getSpeed(timeUs: Long): Float = clip.speed
                override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
            })
            item.build()
        }
        val sequences = mutableListOf(EditedMediaItemSequence.withAudioAndVideoFrom(items))
        project.music?.let { music ->
            val plan = MusicPlan.create(music, project.durationMs)
            if (plan.segments.isNotEmpty()) {
                val sequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
                if (plan.startAtMs > 0) sequence.addGap(plan.startAtMs * 1_000)
                plan.segments.forEach { segment ->
                    val mediaItem = MediaItem.Builder().setUri(music.uri)
                        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(segment.sourceStartMs).setEndPositionMs(segment.sourceEndMs).build())
                        .build()
                    sequence.addItem(EditedMediaItem.Builder(mediaItem)
                        // CompositionPlayer requires the full source duration, not this repeat's trimmed duration.
                        .setDurationUs(requireNotNull(music.sourceDurationMs) * 1_000)
                        .setRemoveVideo(true)
                        .setEffects(Effects(listOf(EnvelopeVolumeProcessor(
                            music.volume, plan.durationMs, segment.offsetInBedMs, music.fadeInMs, music.fadeOutMs,
                        )), emptyList())).build())
                }
                // A scrub may seek every sequence well past a short, non-looping song. Give
                // the audio lane a seekable silent tail rather than landing beyond its timeline.
                val tailMs = project.durationMs - plan.startAtMs - plan.durationMs
                if (tailMs > 0) sequence.addGap(tailMs * 1_000)
                sequences.add(sequence.build())
            }
        }
        return Composition.Builder(sequences)
            // Timed subtitles then transitions, after speed mapping in project time.
            .setEffects(Effects(emptyList(), EffectCompiler.compositionVideoEffects(project)))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }
}
