package dev.pocketcut

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.media.FrameTrimSource
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real content:// descriptors without URI grants, gallery entries, or a manifest-exported test provider. */
@RunWith(AndroidJUnit4::class)
class FrameTrimSourceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val testUri = Uri.parse("content://dev.pocketcut.frame-fixtures/source")

    private fun source(open: (CancellationSignal?) -> AssetFileDescriptor): FrameTrimSource {
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun openAssetFile(uri: Uri, mode: String, signal: CancellationSignal?): AssetFileDescriptor {
                check(uri == testUri && mode == "r")
                return open(signal)
            }
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
            override fun getType(uri: Uri) = "video/mp4"
            override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Read only")
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = error("Read only")
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = error("Read only")
        }
        return FrameTrimSource(ContentResolver.wrap(provider))
    }

    @Test fun indexesBFramesInsideAnApkAssetAndDecodesANonKeyframe() = runBlocking {
        // H.264, 12 fps, one IDR followed by B/P frames, plus an audio track. Asset FD has a nonzero offset.
        val reader = source { instrumentation.context.assets.openFd("film-preview/red.mp4") }
        val frames = reader.index(testUri, 1_000)
        assertEquals(12, frames.size)
        assertEquals(500_000L, frames.presentationTimeUs(6))
        assertEquals(500L, frames.startMsFor(6, 1_000))
        assertEquals(583L, frames.endMsFor(6, 0))
        val bitmap = reader.thumbnail(testUri, frames.presentationTimeUs(6))
        try {
            val center = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            assertTrue("Expected red", Color.red(center) > Color.blue(center) + 100)
        } finally { bitmap.recycle() }
    }

    @Test fun fractionalVfrBoundariesSelectDifferentDecodedSourceImages() = runBlocking {
        // Remux IDRs from the two synthetic APK assets. No encoder choice or user media needed.
        val file = File.createTempFile("frame-trim-vfr-", ".mp4", instrumentation.targetContext.cacheDir)
        try {
            writeVfr(file)
            val reader = source { AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length()) }
            val frames = reader.index(testUri, 1_000)
            assertEquals(4, frames.size)
            assertEquals(123L, frames.startMsFor(1, 1_000))
            assertEquals(324L, frames.endMsFor(1, 0))
            for (index in 0 until frames.size) {
                val bitmap = reader.thumbnail(testUri, frames.presentationTimeUs(index))
                try {
                    val center = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                    val redMinusBlue = Color.red(center) - Color.blue(center)
                    assertTrue("Incorrect pixels for frame $index", if (index % 2 == 0) redMinusBlue > 100 else redMinusBlue < -100)
                } finally { bitmap.recycle() }
            }
        } finally { file.delete() } // Only this test's newly created, unique cache fixture.
        Unit
    }

    private fun keyframe(name: String): Pair<MediaFormat, ByteArray> {
        val extractor = MediaExtractor()
        try {
            instrumentation.context.assets.openFd("film-preview/$name.mp4").use {
                extractor.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                val track = (0 until extractor.trackCount).first { t -> extractor.getTrackFormat(t).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_AVC }
                extractor.selectTrack(track)
                check(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                val buf = ByteBuffer.allocate(extractor.sampleSize.toInt())
                check(extractor.readSampleData(buf, 0) == buf.capacity())
                return extractor.getTrackFormat(track) to buf.array()
            }
        } finally { extractor.release() }
    }

    private fun writeVfr(file: File) {
        val (format, red) = keyframe("red")
        val (_, blue) = keyframe("blue")
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val track = muxer.addTrack(format)
            muxer.start()
            longArrayOf(0, 123_500, 324_500, 731_500).forEachIndexed { i, ptsUs ->
                val bytes = if (i % 2 == 0) red else blue
                muxer.writeSampleData(track, ByteBuffer.wrap(bytes), MediaCodec.BufferInfo().apply {
                    set(0, bytes.size, ptsUs, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                })
            }
            // Explicitly terminate the last sample at the one-second source endpoint.
            muxer.writeSampleData(track, ByteBuffer.allocate(0), MediaCodec.BufferInfo().apply {
                set(0, 0, 1_000_000, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            })
            muxer.stop()
        } finally { muxer.release() }
    }

    @Test fun rejectsStreamingDescriptorInsteadOfScanningOrWritingIt() = runBlocking {
        val reader = source {
            val ends = ParcelFileDescriptor.createPipe()
            ends[1].close()
            AssetFileDescriptor(ends[0], 0, AssetFileDescriptor.UNKNOWN_LENGTH)
        }
        try { reader.index(testUri, 1_000); fail("Expected a seekable-file error") }
        catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("seekable")) }
    }

    @Test fun cancellingWhileOpeningContentUriNotifiesProvider() = runBlocking {
        val opened = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val reader = source { signal ->
            requireNotNull(signal).setOnCancelListener { cancelled.countDown() }
            opened.countDown()
            if (!cancelled.await(5, TimeUnit.SECONDS)) throw FileNotFoundException("Fixture timed out")
            signal.throwIfCanceled()
            error("Expected a cancelled descriptor request")
        }
        val job = launch(Dispatchers.Default) { reader.index(testUri, 1_000) }
        try { assertTrue("Provider not called", opened.await(5, TimeUnit.SECONDS)) }
        finally { job.cancelAndJoin() }
        assertEquals(0L, cancelled.count)
    }
}
