package dev.pocketcut.media

import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.StaticOverlaySettings
import dev.pocketcut.core.FilmLayout
import dev.pocketcut.core.OutputSettings

/** Media3 draws input zero last (source-over). Fade only that layer, not both into black. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class DissolveCompositorSettings(private val layout: FilmLayout, private val output: OutputSettings) : VideoCompositorSettings {
    override fun getOutputSize(inputSizes: MutableList<Size>): Size = Size(output.width, output.height)

    internal fun alphaAt(inputId: Int, timeMs: Double): Float {
        val entry = layout.entries.firstOrNull { it.lane == inputId && it.contains(timeMs) } ?: return 0f
        return if (inputId == 0) entry.gainAt(timeMs) else 1f
    }

    override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings =
        StaticOverlaySettings.Builder().setAlphaScale(alphaAt(inputId, presentationTimeUs / 1_000.0)).build()
}
