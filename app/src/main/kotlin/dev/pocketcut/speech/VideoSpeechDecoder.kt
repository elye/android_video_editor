package dev.pocketcut.speech

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import androidx.core.net.toUri
import dev.pocketcut.core.VideoClip
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Streaming local decode. No temporary audio file, microphone or user-source modifications. */
class VideoSpeechDecoder(private val context: Context) {
    suspend fun decode(clip: VideoClip, onProgress: (Int) -> Unit, consume: (ByteArray, Int) -> Unit) {
        val coroutine = currentCoroutineContext()
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var started = false
        var pcm: SpeechPcmAdapter? = null
        try {
            extractor.setDataSource(context, clip.uri.toUri(), null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("This video has no audio track to transcribe")
            extractor.selectTrack(track)
            val inputFormat = extractor.getTrackFormat(track)
            val mime = requireNotNull(inputFormat.getString(MediaFormat.KEY_MIME))
            val startUs = clip.trimStartMs * 1_000
            val endUs = clip.trimEndMs * 1_000
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            inputFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(inputFormat, null, null, 0)
            decoder.start(); started = true
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var lastActivity = SystemClock.elapsedRealtime()
            var formatSignature: Triple<Int, Int, Int>? = null
            while (!outputEnded) {
                coroutine.ensureActive()
                if (!inputEnded) {
                    val index = decoder.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val buffer = requireNotNull(decoder.getInputBuffer(index)).apply { clear() }
                        val timeUs = extractor.sampleTime
                        if (extractor.sampleTrackIndex < 0 || timeUs >= endUs) {
                            decoder.queueInputBuffer(index, 0, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            require(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0) { "Protected audio cannot be transcribed" }
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(index, 0, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded = true
                            } else {
                                decoder.queueInputBuffer(index, 0, size, timeUs, 0)
                                extractor.advance()
                            }
                        }
                        lastActivity = SystemClock.elapsedRealtime()
                    }
                }
                when (val index = decoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = decoder.outputFormat
                        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                        require(encoding == AudioFormat.ENCODING_PCM_16BIT || encoding == AudioFormat.ENCODING_PCM_FLOAT) { "This audio decoder does not provide supported PCM" }
                        val signature = Triple(rate, channels, encoding)
                        require(formatSignature == null || formatSignature == signature) { "Mid-stream audio format changes are not supported" }
                        if (pcm == null) pcm = SpeechPcmAdapter(rate, channels, encoding == AudioFormat.ENCODING_PCM_FLOAT,
                            startUs, endUs, { coroutine.ensureActive() }, consume)
                        formatSignature = signature
                        lastActivity = SystemClock.elapsedRealtime()
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (index >= 0) {
                        try {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                val buffer = requireNotNull(decoder.getOutputBuffer(index))
                                buffer.position(info.offset); buffer.limit(info.offset + info.size)
                                requireNotNull(pcm) { "Decoder did not announce its audio format" }.accept(buffer, info.presentationTimeUs)
                                onProgress(((info.presentationTimeUs - startUs) * 100 / (endUs - startUs)).toInt().coerceIn(0, 99))
                            }
                            outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        } finally { decoder.releaseOutputBuffer(index, false) }
                        lastActivity = SystemClock.elapsedRealtime()
                    }
                }
                check(SystemClock.elapsedRealtime() - lastActivity < 30_000) { "Audio decoder stalled. Try another source video." }
            }
            pcm?.finish()
            check(pcm?.hasAudio == true) { "No audio samples exist in this trimmed range" }
        } finally {
            pcm?.close()
            if (started) runCatching { codec?.stop() }
            try { codec?.release() } finally { extractor.release() }
        }
    }
}
