package dev.pocketcut.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import kotlin.math.roundToInt

internal data class ImageInfo(val width: Int, val height: Int, val mimeType: String)

/** Read-only, bounded decoding. ImageDecoder applies EXIF rotation and mirroring itself. */
internal class ImageSource(private val context: Context) {
    fun mimeType(uri: Uri): String? = context.contentResolver.openInputStream(uri)?.use {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(it, null, options)
        options.outMimeType
    }

    fun inspect(uri: Uri): ImageInfo {
        var info: ImageInfo? = null
        decode(uri, 1, 1) { info = it }.recycle()
        return requireNotNull(info)
    }

    fun decode(uri: Uri, maxWidth: Int, maxHeight: Int): Bitmap = decode(uri, maxWidth, maxHeight) { }

    private fun decode(uri: Uri, maxWidth: Int, maxHeight: Int, onInfo: (ImageInfo) -> Unit): Bitmap {
        require(uri.scheme == "content") { "Choose a photo using the Android document picker" }
        require(maxWidth in 1..4096 && maxHeight in 1..4096) { "Image decode size exceeds the 4096-pixel limit" }
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, header, _ ->
            require(header.mimeType in setOf("image/jpeg", "image/png", "image/webp")) {
                "Unsupported photo format. Choose a JPEG, PNG or WebP image."
            }
            require(!header.isAnimated) { "Animated images are not supported. Choose a still JPEG, PNG or WebP image." }
            val width = header.size.width
            val height = header.size.height
            require(width in 1..32_768 && height in 1..32_768 && width.toLong() * height <= 100_000_000) {
                "Photo dimensions exceed the 100-megapixel or 32768-pixel side limit."
            }
            onInfo(ImageInfo(width, height, header.mimeType))
            val scale = minOf(1.0, maxWidth.toDouble() / width, maxHeight.toDouble() / height)
            decoder.setTargetSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setOnPartialImageListener { false }
        }
    }
}
