package dev.pocketcut.media

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import dev.pocketcut.core.FilmLayout
import dev.pocketcut.core.MediaKind
import dev.pocketcut.core.MusicTimeline
import dev.pocketcut.core.Project

@androidx.annotation.OptIn(UnstableApi::class)
object CompositionFactory {
    fun create(project: Project, onPictureAspect: ((clipId: String, aspect: Float) -> Unit)? = null): Composition {
        project.validate()
        require(project.clips.isNotEmpty()) { "Add at least one video before exporting" }
        val layout = FilmLayout(project.clips)
        val videoLanes = List(if (layout.hasOverlaps) 2 else 1) { MediaLane(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO)) }
        for (entry in layout.entries) {
            val clip = project.clips[entry.clipIndex]
            val lane = videoLanes[entry.lane]
            lane.padTo((entry.startMs * 1_000).toLong())
            val item = EditedMediaItem.Builder(EffectCompiler.mediaItem(clip))
                .setDurationUs((if (clip.mediaKind == MediaKind.IMAGE) clip.sourceSpanMs else clip.sourceDurationMs) * 1_000)
                .setEffects(Effects(listOf(EnvelopeVolumeProcessor(entry, clip.volume)),
                    EffectCompiler.inputVideoEffects(project, clip, entry.startMs,
                        onPictureAspect?.let { report -> { aspect -> report(clip.id, aspect) } })))
            if (clip.mediaKind == MediaKind.IMAGE) item.setRemoveAudio(true).setFrameRate(30)
            if (clip.speed != 1f) item.setSpeed(object : SpeedProvider {
                override fun getSpeed(timeUs: Long): Float = clip.speed
                override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
            })
            lane.sequence.addItem(item.build())
            lane.endUs += (clip.sourceSpanMs * 1_000 / clip.speed.toDouble()).toLong()
        }
        // Preserve Media3's microsecond flooring, rather than extending music to a rounded ms.
        val filmEndUs = videoLanes.maxOf { it.endUs }
        videoLanes.forEach { it.padTo(filmEndUs) }
        val sequences = videoLanes.map { it.sequence.build() }.toMutableList()
        val lanes = mutableListOf<MediaLane>()
        for (placed in MusicTimeline.create(project.musicTracks, project.durationMs)) {
            val plan = placed.plan
            val startUs = plan.startAtMs * 1_000
            if (plan.segments.isEmpty() || startUs >= filmEndUs) continue
            // A Media3 sequence is serial. Put overlapping entries on separate mixer inputs,
            // but reuse a finished lane for the next song rather than starting another decoder.
            val lane = lanes.firstOrNull { it.endUs <= startUs } ?: MediaLane(setOf(C.TRACK_TYPE_AUDIO)).also {
                check(lanes.size < 2) { "Music timeline requires more than two simultaneous tracks" }
                lanes.add(it)
            }
            lane.padTo(startUs)
            for (segment in plan.segments) {
                val durationUs = minOf(segment.durationMs * 1_000, filmEndUs - lane.endUs)
                if (durationUs <= 0) break
                val sourceStartUs = segment.sourceStartMs * 1_000
                val mediaItem = MediaItem.Builder().setUri(placed.track.uri)
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionUs(sourceStartUs).setEndPositionUs(sourceStartUs + durationUs).build())
                    .build()
                lane.sequence.addItem(EditedMediaItem.Builder(mediaItem)
                    // Preview needs the duration of the entire source, not this clipped repeat.
                    .setDurationUs(requireNotNull(placed.track.sourceDurationMs) * 1_000)
                    .setRemoveVideo(true)
                    .setEffects(Effects(listOf(EnvelopeVolumeProcessor(placed.envelope, segment.offsetInBedMs)), emptyList())).build())
                lane.endUs += durationUs
            }
        }
        for (lane in lanes) {
            // Every sequence stays seekable, including during another lane's song or a silent tail.
            lane.padTo(filmEndUs)
            sequences.add(lane.sequence.build())
        }
        return Composition.Builder(sequences)
            .apply { if (layout.hasOverlaps) setVideoCompositorSettings(DissolveCompositorSettings(layout, project.output)) }
            // Each input already contains its own motion, titles and subtitles before blending.
            .setEffects(Effects(emptyList(), EffectCompiler.compositionVideoEffects(project)))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }

    private class MediaLane(trackTypes: Set<Int>) {
        val sequence = EditedMediaItemSequence.Builder(trackTypes)
        var endUs = 0L

        fun padTo(positionUs: Long) {
            if (positionUs > endUs) sequence.addGap(positionUs - endUs)
            endUs = maxOf(endUs, positionUs)
        }
    }
}
