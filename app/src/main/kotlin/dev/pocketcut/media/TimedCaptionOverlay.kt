package dev.pocketcut.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.StaticOverlaySettings
import dev.pocketcut.core.CaptionTimeline
import dev.pocketcut.core.OutputSettings
import dev.pocketcut.core.PositionedCaption
import kotlin.math.ceil

/** A timestamp-driven bitmap shared by selected-clip preview and composition export. */
@androidx.annotation.OptIn(UnstableApi::class)
class TimedCaptionOverlay(
    private val timeline: CaptionTimeline,
    private val output: OutputSettings,
    private val clipStartMs: Double = 0.0,
    private val previewSpeed: Float = 1f,
) : BitmapOverlay() {
    private val empty = createBitmap(1, 1)
    private var cachedCue: PositionedCaption? = null
    private var cachedBitmap: Bitmap? = null
    private fun cue(timeUs: Long) = timeline.at(clipStartMs + timeUs / 1_000.0 / previewSpeed)

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val current = cue(presentationTimeUs) ?: return empty
        if (current == cachedCue) return requireNotNull(cachedBitmap)
        val scale = minOf(output.width, output.height) / 720f
        val padding = (12 * scale).toInt()
        val contentWidth = (output.width * 0.9f).toInt() - padding * 2
        val text = current.text.replace(Regex("\\s+"), " ").trim()
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textSize = current.style.fontSize * scale
            setShadowLayer(2 * scale, 0f, scale, Color.BLACK)
        }
        fun layout() = StaticLayout.Builder.obtain(text, 0, text.length, paint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
        var layout = layout()
        while (layout.lineCount > 3 && paint.textSize > 16 * scale) {
            paint.textSize = maxOf(16 * scale, paint.textSize * 0.85f)
            layout = layout()
        }
        val bitmap = createBitmap(contentWidth + padding * 2, ceil(layout.height.toDouble()).toInt() + padding * 2)
        val canvas = Canvas(bitmap)
        canvas.drawRoundRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), 8 * scale, 8 * scale,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3000000.toInt() })
        canvas.translate(padding.toFloat(), padding.toFloat()); layout.draw(canvas)
        cachedCue = current; cachedBitmap = bitmap
        return bitmap
    }
    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = StaticOverlaySettings.Builder()
        .setBackgroundFrameAnchor(0f, cue(presentationTimeUs)?.style?.verticalPosition ?: -0.85f)
        .setOverlayFrameAnchor(0f, -1f).build()

    override fun release() {
        super.release()
        // Media3 can release a GL program and reuse this overlay for the next input clip.
        // Drop the cue cache; the transparent sentinel must remain valid for the next frame.
        cachedBitmap = null; cachedCue = null
    }
}
