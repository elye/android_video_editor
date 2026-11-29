package dev.pocketcut.media

import android.content.ContentResolver
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import dev.pocketcut.core.FrameTrimIndex
import dev.pocketcut.core.MIN_CLIP_MS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Local, read-only sample metadata. No FPS arithmetic, video payload copies, or persistent cache. */
internal class FrameTrimSource(private val resolver: ContentResolver) {
    suspend fun index(uri: Uri, durationMs: Long): FrameTrimIndex {
        require(durationMs in MIN_CLIP_MS..FrameTrimIndex.MAX_DURATION_MS) { "Frame trim supports sources up to 30 minutes." }
        return withVideo(uri, 15_000) { extractor, _, check ->
            FrameTrimIndex.read(durationMs, check) {
                if (extractor.sampleTrackIndex < 0) null else {
                    checkSample(extractor)
                    extractor.sampleTime.also { extractor.advance() }
                }
            }
        }
    }

    /** The decoder must return this exact presentation timestamp; never fall back to a sync frame. */
    suspend fun thumbnail(uri: Uri, ptsUs: Long): Bitmap = withVideo(uri, 4_000) { extractor, format, check ->
        FrameTrimThumbnail.decode(extractor, format, ptsUs, check)
    }

    private suspend fun <T : Any> withVideo(uri: Uri, budgetMs: Long, block: (MediaExtractor, MediaFormat, () -> Unit) -> T): T = withContext(worker) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Choose a local video in Files." }
        withTimeoutOrNull(budgetMs) { readVideo(uri, budgetMs, block) }
            ?: error("Frame lookup timed out. Try a shorter local file.")
    }

    private suspend fun <T> readVideo(uri: Uri, budgetMs: Long, block: (MediaExtractor, MediaFormat, () -> Unit) -> T): T {
        val job = currentCoroutineContext()
        val deadline = SystemClock.elapsedRealtime() + budgetMs
        val check = {
            job.ensureActive()
            check(SystemClock.elapsedRealtime() < deadline) { "Frame lookup exceeded its time limit. Try a shorter local file." }
        }
        // Forward cancellation while the provider opens the descriptor. Native extractor/decoder
        // calls cannot all be interrupted; serialize them and check between calls before publishing.
        return suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                check()
                val result = requireNotNull(resolver.openAssetFileDescriptor(uri, "r", signal)) { "Video permission is missing. Re-import the file." }.use { asset ->
                    check()
                    val stat = Os.fstat(asset.fileDescriptor)
                    require(OsConstants.S_ISREG(stat.st_mode)) { "Frame trim needs a seekable local file." }
                    val length = asset.length
                    require(length in 1..MAX_FILE_BYTES && asset.startOffset in 0..(stat.st_size - length)) {
                        "Frame trim needs a known-size local file of at most 512 MiB."
                    }
                    val extractor = MediaExtractor()
                    try {
                        extractor.setDataSource(asset.fileDescriptor, asset.startOffset, length)
                        check()
                        require(extractor.trackCount in 1..64) { "Unsupported number of media tracks." }
                        val videos = (0 until extractor.trackCount).filter {
                            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
                        }
                        require(videos.size == 1) { "Frame trim needs one video track." }
                        val track = videos.single()
                        val format = extractor.getTrackFormat(track)
                        require(format.getString(MediaFormat.KEY_MIME) in setOf(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC)) {
                            "Frame trim supports H.264 and HEVC video samples."
                        }
                        extractor.selectTrack(track)
                        block(extractor, format, check).also { check() }
                    } finally { extractor.release() }
                }
                continuation.resume(result)
            } catch (e: Exception) {
                continuation.resumeWithException(e)
            }
        }
    }

    companion object {
        private const val MAX_FILE_BYTES = 512L * 1024 * 1024
        // Rapid stepping/reopening never starts a second native decode while one is unwinding.
        private val worker = Dispatchers.IO.limitedParallelism(1)

        internal fun checkSample(extractor: MediaExtractor) {
            val unsupported = MediaExtractor.SAMPLE_FLAG_ENCRYPTED or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME
            require(extractor.sampleSize in 1..16L * 1024 * 1024) { "Video sample size is unsupported (maximum 16 MiB)." }
            require(extractor.sampleFlags and unsupported == 0) { "Protected or partial video samples cannot be frame trimmed." }
        }
    }
}
