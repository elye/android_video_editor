package dev.pocketcut.media

import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Size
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
        "caption" to { spec -> OverlayEffect(listOf(TextOverlay.createStaticTextOverlay(title(spec), titleSettings()))) },
    )

    init {
        check(factories.keys == EffectCatalog.definitions.map { it.id }.toSet()) { "Effect schema and renderer registry disagree" }
    }

    fun mediaItem(clip: VideoClip): MediaItem = MediaItem.Builder()
        .setUri(clip.uri)
        .apply {
            // Media3's image exporter does not apply source clipping. Materialize the retained
            // virtual span; per-input motion/subtitle clocks still add the domain trim start.
            if (clip.mediaKind == MediaKind.IMAGE) setImageDurationMs(clip.sourceSpanMs)
            else setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(clip.trimStartMs).setEndPositionMs(clip.trimEndMs).build())
        }
        .build()

    fun videoEffects(clip: VideoClip, output: OutputSettings, onPictureAspect: ((Float) -> Unit)? = null): List<Effect> = buildList {
        add(ScaleAndRotateTransformation.Builder()
            .setRotationDegrees(clip.rotation.toFloat())
            .setScale(if (clip.mirrored) -1f else 1f, 1f).build())
        val fit = Presentation.createForWidthAndHeight(output.width, output.height, Presentation.LAYOUT_SCALE_TO_FIT)
        // Observe Media3's actual post-rotation raster, before our fit adds bars. This works
        // for reopened projects and rotation tags without another decoder or metadata read.
        add(if (onPictureAspect == null) fit else object : MatrixTransformation by fit {
            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                onPictureAspect(inputWidth.toFloat() / inputHeight)
                return fit.configure(inputWidth, inputHeight)
            }
        })
        // Color adjustments precede text regardless of the order in which controls were used.
        clip.effects.filter { it.type != "caption" }.forEach { add(compile(it)) }
        // Animated clips draw their title after the camera, so zoom/pan cannot crop the text.
        if (clip.motion == null) clip.titleSpec()?.let { add(compile(it)) }
    }

    fun previewEffects(project: Project, clip: VideoClip): List<Effect> {
        val timeline = TransitionTimeline(project)
        val index = project.clips.indexOfFirst { it.id == clip.id }
        require(index >= 0)
        val captions = CaptionTimeline(project, clip.id)
        return videoEffects(clip, project.output) + buildList {
            if (clip.motion != null) {
                add(ClipMotionEffect.forSelectedClip(clip))
                clip.titleSpec()?.let { add(compile(it)) }
            }
            if (captions.cues.isNotEmpty()) add(OverlayEffect(listOf(TimedCaptionOverlay(captions, project.output, captions.clipStartsMs[index], clip.speed))))
            if (timeline.windows.isNotEmpty()) add(TransitionEffect(timeline, timeline.clipStartsMs[index], clip.speed))
        }
    }

    /** Media3 setSpeed maps timestamps before these per-input effects to the film clock. */
    fun inputVideoEffects(project: Project, clip: VideoClip, startMs: Double,
        onPictureAspect: ((Float) -> Unit)? = null): List<Effect> = videoEffects(clip, project.output, onPictureAspect) + buildList {
        if (clip.motion != null) {
            add(ClipMotionEffect.forInput(clip, startMs))
            clip.titleSpec()?.let { add(compile(it)) }
        }
        val captions = CaptionTimeline(project, clip.id)
        if (captions.cues.isNotEmpty()) add(OverlayEffect(listOf(TimedCaptionOverlay(captions, project.output))))
    }

    fun compositionVideoEffects(project: Project): List<Effect> = buildList {
        val transitions = TransitionTimeline(project)
        if (transitions.windows.isNotEmpty()) add(TransitionEffect(transitions))
    }

    private fun VideoClip.titleSpec() = effects.firstOrNull { it.type == "caption" && it.text.isNotEmpty() }
    private fun titleSettings() = StaticOverlaySettings.Builder().setBackgroundFrameAnchor(0f, -0.7f).build()
    private fun title(spec: EffectSpec) = SpannableString(spec.text).apply {
        setSpan(ForegroundColorSpan(Color.WHITE), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(BackgroundColorSpan(0x99000000.toInt()), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(AbsoluteSizeSpan(spec.values.getValue("size").toInt()), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun compile(spec: EffectSpec): Effect {
        EffectCatalog.validate(spec)
        return factories.getValue(spec.type)(spec)
    }
}
