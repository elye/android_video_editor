package dev.pocketcut

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.ImageReader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MultipleInputVideoGraph
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.*
import dev.pocketcut.media.CompositionFactory
import dev.pocketcut.speech.VideoSpeechDecoder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real image playback and MP4 pixels/PCM. Only this test's fresh pending fixtures are deleted. */
@androidx.annotation.OptIn(UnstableApi::class, ExperimentalApi::class)
@RunWith(AndroidJUnit4::class)
class PhotoRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver get() = context.contentResolver

    private fun <T> main(block: () -> T): T {
        val task = FutureTask(Callable { block() })
        instrumentation.runOnMainSync(task)
        return task.get()
    }

    @Test(timeout = 60_000) fun photoOnlyPreviewAndExportHaveMotionMusicAndFiniteDuration() = checkFilm(mixed = false)

    @Test(timeout = 60_000) fun photoThenVideoPreviewAndExportPreserveOrderMotionAndMusic() = checkFilm(mixed = true)

    @Test(timeout = 60_000) fun splitPhotoPreviewAndExportKeepSourceMotionAndTotalDuration() = checkFilm(mixed = false, split = true)

    private fun checkFilm(mixed: Boolean, split: Boolean = false) {
        val fixtures = mutableMapOf<Uri, ByteArray>()
        val output = File(context.filesDir, "photo-render-${newId()}.mp4")
        fun source(bytes: ByteArray, mime: String): Uri {
            val collection = if (mime.startsWith("image/")) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val uri = requireNotNull(resolver.insert(collection, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "photo-render-${newId()}.${if (mime.startsWith("image/")) "png" else "mp4"}")
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
            fixtures[uri] = bytes
            requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            return uri
        }
        try {
            val bitmap = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
            val png = try {
                bitmap.eraseColor(Color.BLUE)
                ByteArrayOutputStream().use { stream ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                    stream.toByteArray()
                }
            } finally { bitmap.recycle() }
            val photoUri = source(png, "image/png")
            val redBytes = instrumentation.context.assets.open("film-preview/red.mp4").use { it.readBytes() }
            val redUri = source(redBytes, "video/mp4")
            val photo = VideoClip(uri = photoUri.toString(), name = "Blue photo", sourceDurationMs = 1_200,
                mediaKind = MediaKind.IMAGE, trimStartMs = 200, trimEndMs = 1_000,
                motion = ClipMotion(MotionKeyframe(200), MotionKeyframe(1_000, zoom = 3f)))
            val red = VideoClip(uri = redUri.toString(), name = "Red video", sourceDurationMs = 1_000, volume = 0f)
            val project = Project(clips = if (mixed) listOf(photo, red) else listOf(photo),
                musicTracks = listOf(MusicTrack(redUri.toString(), "Fixture tone", sourceDurationMs = 1_000, volume = 0.5f)),
                output = OutputSettings(Canvas.SQUARE)).let { if (split) Timeline.split(it, photo.id, 600) else it }
            preview(project, mixed)
            export(project, output)
            inspect(project, output, mixed)
            fixtures.forEach { (uri, bytes) ->
                assertArrayEquals("Rendering must not modify source media", bytes,
                    requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() })
            }
        } finally {
            output.delete()
            fixtures.keys.forEach { resolver.delete(it, null, null) }
        }
    }

    private fun preview(project: Project, mixed: Boolean) {
        val ended = CountDownLatch(1)
        var failure: PlaybackException? = null
        var player: CompositionPlayer? = null
        var blueWithBars = false
        var blueFilled = false
        var redAfterPhoto = false
        val frames = ImageReader.newInstance(160, 160, PixelFormat.RGBA_8888, 3)
        try {
            main {
                frames.setOnImageAvailableListener({ reader -> reader.acquireLatestImage()?.use { frame ->
                    val plane = frame.planes[0]
                    fun channel(y: Int, component: Int) = plane.buffer.get(y * plane.rowStride + frame.width / 2 * plane.pixelStride + component).toInt() and 255
                    val center = frame.height / 2
                    val edge = frame.height / 20
                    if (channel(center, 2) > channel(center, 0) + 80) {
                        if (channel(edge, 2) < 60) blueWithBars = true
                        if (blueWithBars && channel(edge, 2) > channel(edge, 0) + 80) blueFilled = true
                    }
                    if (blueFilled && channel(center, 0) > channel(center, 2) + 80) redAfterPhoto = true
                } }, Handler(Looper.getMainLooper()))
                player = CompositionPlayer.Builder(context).setVideoGraphFactory(MultipleInputVideoGraph.Factory()).build().also {
                    it.addListener(object : Player.Listener {
                        override fun onPlayerError(error: PlaybackException) { failure = error; ended.countDown() }
                        override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended.countDown() }
                    })
                    it.setComposition(CompositionFactory.create(project))
                    it.setVideoSurface(frames.surface, Size(160, 160))
                    it.prepare(); it.play()
                }
            }
            assertTrue("Photo preview timed out", ended.await(12, TimeUnit.SECONDS))
            failure?.let { throw AssertionError("Photo preview failed", it) }
            main {
                val duration = requireNotNull(player).duration
                assertTrue("Expected preview ${project.durationMs}ms, got ${duration}ms", abs(duration - project.durationMs) <= 100)
                assertTrue("Photo motion must expand the blue image into its letterbox", blueWithBars && blueFilled)
                if (mixed) assertTrue("Video must play after the photo", redAfterPhoto)
            }
        } finally {
            main { frames.setOnImageAvailableListener(null, null); player?.release(); frames.close() }
        }
    }

    private fun export(project: Project, output: File) {
        val done = CountDownLatch(1)
        var failure: ExportException? = null
        var transformer: Transformer? = null
        try {
            main {
                transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.countDown() }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            failure = exportException; done.countDown()
                        }
                    }).build().also { it.start(CompositionFactory.create(project), output.absolutePath) }
            }
            assertTrue("Photo export timed out", done.await(30, TimeUnit.SECONDS))
            failure?.let { throw AssertionError("Photo export failed", it) }
        } finally { main { transformer?.cancel() } }
    }

    private fun inspect(project: Project, output: File, mixed: Boolean) {
        val retriever = MediaMetadataRetriever()
        val duration: Long
        try {
            retriever.setDataSource(output.absolutePath)
            duration = requireNotNull(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
            assertTrue("Expected ${project.durationMs}ms, got ${duration}ms", abs(duration - project.durationMs) <= 100)
            fun frame(atUs: Long, blue: Boolean, filled: Boolean) {
                val bitmap = requireNotNull(retriever.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST))
                try {
                    assertEquals(project.output.width, bitmap.width)
                    assertEquals(project.output.height, bitmap.height)
                    val center = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                    val edge = bitmap.getPixel(bitmap.width / 2, bitmap.height / 20)
                    assertTrue("Wrong source at $atUs", if (blue) Color.blue(center) > Color.red(center) + 80 else Color.red(center) > Color.blue(center) + 80)
                    if (filled) assertTrue("Motion did not fill the photo's letterbox", Color.blue(edge) > Color.red(edge) + 80)
                    else assertTrue("Expected letterbox at $atUs", maxOf(Color.red(edge), Color.green(edge), Color.blue(edge)) < 60)
                } finally { bitmap.recycle() }
            }
            frame(100_000, blue = true, filled = false)
            frame(650_000, blue = true, filled = true)
            if (mixed) frame(1_300_000, blue = false, filled = false)
        } finally { retriever.release() }
        val pcm = ByteArrayOutputStream()
        val exported = VideoClip(uri = Uri.fromFile(output).toString(), name = "Rendered fixture", sourceDurationMs = duration)
        runBlocking { withTimeout(10_000) {
            VideoSpeechDecoder(context).decode(exported, {}) { bytes, size -> pcm.write(bytes, 0, size) }
        } }
        val bytes = pcm.toByteArray()
        fun audible(startMs: Int) {
            val start = startMs * 16
            val end = (startMs + 200) * 16
            assertTrue("Exported music is too short", bytes.size >= end * 2)
            var energy = 0.0
            for (index in start until end) {
                val sample = ((bytes[index * 2].toInt() and 255) or (bytes[index * 2 + 1].toInt() shl 8)).toShort() / 32768.0
                energy += sample * sample
            }
            assertTrue("Expected audible music over the ${if (startMs < 800) "photo" else "video"}", sqrt(energy / (end - start)) > 0.005)
        }
        audible(150)
        if (mixed) audible(1_300)
    }
}
