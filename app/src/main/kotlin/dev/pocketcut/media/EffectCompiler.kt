package dev.pocketcut.media

import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.*
import dev.pocketcut.core.*

/** One compiler supplies the same ordered visual effects to preview and export. */
@androidx.annotation.OptIn(UnstableApi::class)
object EffectCompiler {
    private val factories: Map<String, (EffectSpec) -> Effect> = mapOf(
        "brightness" to { Brightness(it.values.getValue("amount")) },
        "contrast" to { Contrast(it.values.getValue("amount")) },
        "saturation" to { HslAdjustment.Builder().adjustSaturation(it.values.getValue("amount")).build() },
        "monochrome" to { RgbFilter.createGrayscaleFilter() },
        "caption" to { spec ->
            val text = SpannableString(spec.text)
            text.setSpan(ForegroundColorSpan(Color.WHITE), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(BackgroundColorSpan(0x99000000.toInt()), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(AbsoluteSizeSpan(spec.values.getValue("size").toInt()), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            OverlayEffect(listOf(TextOverlay.createStaticTextOverlay(text,
                StaticOverlaySettings.Builder().setBackgroundFrameAnchor(0f, -0.7f).build())))
        },
    )

    init {
        check(factories.keys == EffectCatalog.definitions.map { it.id }.toSet()) { "Effect schema and renderer registry disagree" }
    }

    fun mediaItem(clip: VideoClip): MediaItem = MediaItem.Builder()
        .setUri(clip.uri)
        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(clip.trimStartMs).setEndPositionMs(clip.trimEndMs).build())
        .build()

    fun videoEffects(clip: VideoClip, output: OutputSettings): List<Effect> = buildList {
        add(ScaleAndRotateTransformation.Builder()
            .setRotationDegrees(clip.rotation.toFloat())
            .setScale(if (clip.mirrored) -1f else 1f, 1f).build())
        add(Presentation.createForWidthAndHeight(output.width, output.height, Presentation.LAYOUT_SCALE_TO_FIT))
        // Color adjustments precede text regardless of the order in which controls were used.
        clip.effects.filter { it.type != "caption" }.forEach { add(compile(it)) }
        clip.effects.filter { it.type == "caption" && it.text.isNotEmpty() }.forEach { add(compile(it)) }
    }

    fun previewEffects(project: Project, clip: VideoClip): List<Effect> {
        val timeline = TransitionTimeline(project)
        val index = project.clips.indexOfFirst { it.id == clip.id }
        require(index >= 0)
        val captions = CaptionTimeline(project)
        return videoEffects(clip, project.output) + buildList {
            if (captions.cues.isNotEmpty()) add(OverlayEffect(listOf(TimedCaptionOverlay(captions, project.output, captions.clipStartsMs[index], clip.speed))))
            if (timeline.windows.isNotEmpty()) add(TransitionEffect(timeline, timeline.clipStartsMs[index], clip.speed))
        }
    }

    fun compositionVideoEffects(project: Project): List<Effect> = buildList {
        val captions = CaptionTimeline(project)
        if (captions.cues.isNotEmpty()) add(OverlayEffect(listOf(TimedCaptionOverlay(captions, project.output))))
        val transitions = TransitionTimeline(project)
        if (transitions.windows.isNotEmpty()) add(TransitionEffect(transitions))
    }

    private fun compile(spec: EffectSpec): Effect {
        EffectCatalog.validate(spec)
        return factories.getValue(spec.type)(spec)
    }
}
