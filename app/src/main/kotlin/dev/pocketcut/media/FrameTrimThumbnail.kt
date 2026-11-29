package dev.pocketcut.media

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlin.math.roundToInt

/** Small SDR source thumbnail. Match decoded PTS, not decoder output number or nearest keyframe. */
internal object FrameTrimThumbnail {
    private const val MAX_INPUTS = 240 // Bounded preroll, even with pathological GOPs.
    private const val MAX_PACKET_BYTES = 8 * 1024 * 1024
    private const val EDGE = 256

    fun decode(extractor: MediaExtractor, format: MediaFormat, ptsUs: Long, check: () -> Unit): Bitmap {
        fun checkFormat(f: MediaFormat) {
            val w = f.getInteger(MediaFormat.KEY_WIDTH)
            val h = f.getInteger(MediaFormat.KEY_HEIGHT)
            require(w in 1..4096 && h in 1..4096 && w.toLong() * h <= 1920L * 1080) { "Thumbnail limit: 1080p." }
            val transfer = f.getInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            require(transfer != MediaFormat.COLOR_TRANSFER_ST2084 && transfer != MediaFormat.COLOR_TRANSFER_HLG) { "HDR thumbnails are not supported." }
        }
        checkFormat(format)
        // Do not allow arbitrary container hints to request huge native input buffers.
        require(format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 0) <= MAX_PACKET_BYTES) { "Video samples exceed the thumbnail limit." }
        val rotation = format.getInteger(MediaFormat.KEY_ROTATION, 0)
        format.setInteger(MediaFormat.KEY_ROTATION, 0)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatYUV420Flexible)
        extractor.seekTo(ptsUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val decoder = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
            var queued = 0
            var eos = false
            val info = MediaCodec.BufferInfo()
            while (true) {
                check()
                if (!eos) {
                    val i = decoder.dequeueInputBuffer(4_000)
                    if (i >= 0) {
                        if (extractor.sampleTrackIndex < 0 || queued == MAX_INPUTS) {
                            decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eos = true
                        } else {
                            FrameTrimSource.checkSample(extractor)
                            val input = requireNotNull(decoder.getInputBuffer(i)).apply { clear() }
                            require(extractor.sampleSize in 1..minOf(input.capacity(), MAX_PACKET_BYTES).toLong()) { "Sample exceeds the thumbnail decoder limit." }
                            val n = extractor.readSampleData(input, 0)
                            require(n > 0) { "Cannot read video sample." }
                            decoder.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            queued++
                            extractor.advance() // Later inputs can precede this one in presentation order.
                        }
                    }
                }
                val i = decoder.dequeueOutputBuffer(info, 4_000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) checkFormat(decoder.outputFormat)
                if (i >= 0) try {
                    if (info.size > 0 && info.presentationTimeUs == ptsUs && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val output = decoder.getOutputFormat(i)
                        checkFormat(output)
                        return requireNotNull(decoder.getOutputImage(i)) { "Decoder does not provide readable frames." }.use { image ->
                            toBitmap(image, output, rotation, check)
                        }
                    }
                    check(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0) { "Exact frame not found within the thumbnail seek limit." }
                } finally { decoder.releaseOutputBuffer(i, false) }
            }
        } finally { decoder.release() }
    }

    /** Sample the cropped YUV planes directly at thumbnail resolution; never allocate a full-size bitmap. */
    private fun toBitmap(image: Image, format: MediaFormat, rotation: Int, check: () -> Unit): Bitmap {
        require(image.format == ImageFormat.YUV_420_888) { "Decoder does not provide 8-bit YUV frames." }
        val crop = image.cropRect
        require(crop.width() > 0 && crop.height() > 0)
        val scale = minOf(1.0, EDGE.toDouble() / maxOf(crop.width(), crop.height()))
        val w = (crop.width() * scale).roundToInt().coerceAtLeast(1)
        val h = (crop.height() * scale).roundToInt().coerceAtLeast(1)
        val planes = image.planes
        val buffers = planes.map { it.buffer }
        val rowStrides = planes.map { it.rowStride }
        val pixelStrides = planes.map { it.pixelStride }
        fun sample(p: Int, x: Int, y: Int): Int {
            val b = buffers[p]
            return b.get(b.position() + y * rowStrides[p] + x * pixelStrides[p]).toInt() and 255
        }
        val full = format.getInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED) == MediaFormat.COLOR_RANGE_FULL
        val bt709 = format.getInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC) == MediaFormat.COLOR_STANDARD_BT709
        val kr = if (bt709) 0.2126 else 0.299
        val kb = if (bt709) 0.0722 else 0.114
        val kg = 1.0 - kr - kb
        val pixels = IntArray(w * h)
        for (row in 0 until h) {
            check()
            val y = crop.top + row * crop.height() / h
            for (col in 0 until w) {
                val x = crop.left + col * crop.width() / w
                val luma = sample(0, x, y).let { if (full) it.toDouble() else (it - 16) * (255.0 / 219.0) }
                val chromaScale = if (full) 1.0 else 255.0 / 224.0
                val u = (sample(1, x / 2, y / 2) - 128) * chromaScale
                val v = (sample(2, x / 2, y / 2) - 128) * chromaScale
                val r = luma + 2 * (1 - kr) * v
                val b = luma + 2 * (1 - kb) * u
                val g = (luma - kr * r - kb * b) / kg
                pixels[row * w + col] = Color.rgb(r.roundToInt().coerceIn(0, 255), g.roundToInt().coerceIn(0, 255), b.roundToInt().coerceIn(0, 255))
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        if (rotation == 0) return bitmap
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, w, h, Matrix().apply { setRotate(rotation.toFloat()) }, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }
}
