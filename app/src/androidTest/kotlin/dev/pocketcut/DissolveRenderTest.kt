package dev.pocketcut

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Clock
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.*
import dev.pocketcut.media.CompositionFactory
import dev.pocketcut.media.RenderedPreviewCache
import dev.pocketcut.speech.VideoSpeechDecoder
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Original moving-color fixtures, not still frames: both moving bars must advance while blended. */
@androidx.annotation.OptIn(UnstableApi::class, ExperimentalApi::class)
@RunWith(AndroidJUnit4::class)
class DissolveRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun clip(color: String, start: Long, end: Long, speed: Float) = VideoClip(
        uri = "content://fixture/dissolve-$color.mp4", name = color, sourceDurationMs = 3_000,
        trimStartMs = start, trimEndMs = end, speed = speed, volume = 0.8f,
        motion = ClipMotion(MotionKeyframe(start), MotionKeyframe(end, 1.05f)),
        effects = listOf(EffectSpec("caption", mapOf("size" to 32f), color.uppercase())),
        captions = listOf(CaptionCue(startMs = start, endMs = end, text = "$color subtitle")))
    private val film = Project(clips = listOf(
        clip("red", 250, 2_750, 1f).copy(transitionToNext = TransitionSpec(TransitionKind.CROSS_DISSOLVE, 1_000)),
        clip("blue", 500, 2_500, 0.5f)))

    private fun sources(): DefaultMediaSourceFactory {
        val inputs = listOf("dissolve-red.mp4", "dissolve-blue.mp4").associateWith {
            instrumentation.context.assets.open("film-preview/$it").use { input -> input.readBytes() }
        }
        return DefaultMediaSourceFactory(DataSource.Factory { ByteArrayDataSource { uri -> inputs.getValue(uri.lastPathSegment!!) } })
    }

    private fun <T> main(block: () -> T): T = FutureTask(Callable { block() }).let {
        instrumentation.runOnMainSync(it); it.get()
    }

    private data class Sample(val red: Int, val blue: Int, val redX: Double, val blueX: Double)
    private fun sample(width: Int, height: Int, pixel: (Int, Int) -> Int): Sample {
        val top = pixel(width / 2, height / 4)
        fun centroid(channel: (Int) -> Int): Double {
            var total = 0.0; var weighted = 0.0
            for (y in (height * .56).toInt() until (height * .70).toInt()) for (x in 0 until width) {
                val color = pixel(x, y)
                val value = (channel(color) - Color.green(color) - 12).coerceAtLeast(0)
                total += value; weighted += value * x
            }
            assertTrue("Missing moving marker", total > width * 10)
            return weighted / total / width
        }
        return Sample(Color.red(top), Color.blue(top), centroid(Color::red), centroid(Color::blue))
    }
    private fun sample(bitmap: Bitmap) = sample(bitmap.width, bitmap.height, bitmap::getPixel)
    private fun assertDissolve(early: Sample, late: Sample) {
        assertTrue("Both live videos must be visible early: $early", early.red > 60 && early.blue > 60)
        assertTrue("Both live videos must be visible late: $late", late.red > 60 && late.blue > 60)
        assertTrue("Outgoing red must fade: $early -> $late", early.red > late.red + 20)
        assertTrue("Incoming blue must rise: $early -> $late", late.blue > early.blue + 20)
        assertTrue("Outgoing video froze: $early -> $late", late.redX > early.redX + .04)
        assertTrue("Incoming slowed video froze: $early -> $late", early.blueX > late.blueX + .025)
    }

    @Test fun decodedExportBlendsTwoMovingTrimmedSourcesAndFadesTheirAudio() {
        val output = File(context.cacheDir, "dissolve-${System.nanoTime()}.mp4")
        var transformer: Transformer? = null
        try {
            val done = CountDownLatch(1)
            var failure: ExportException? = null
            main {
                val loader = ExoPlayerAssetLoader.Factory(context, DefaultDecoderFactory.Builder(context).build(), Clock.DEFAULT, sources())
                transformer = Transformer.Builder(context).setAssetLoaderFactory(loader)
                    .setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.countDown() }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            failure = exportException; done.countDown()
                        }
                    }).build().also { it.start(CompositionFactory.create(film), output.absolutePath) }
            }
            assertTrue("Export timeout", done.await(90, TimeUnit.SECONDS))
            failure?.let { throw AssertionError("Dissolve export failed", it) }
            val decoder = MediaMetadataRetriever()
            try {
                decoder.setDataSource(output.absolutePath)
                val duration = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("Overlap must shorten 6.5s to 5.5s: $duration", kotlin.math.abs(duration - 5_500) < 100)
                fun frame(timeUs: Long): Sample {
                    val image = decoder.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)!!
                    return try { sample(image) } finally { image.recycle() }
                }
                assertDissolve(frame(1_750_000), frame(2_250_000))
                val pcm = ByteArrayOutputStream()
                val exported = VideoClip(uri = Uri.fromFile(output).toString(), name = "Decoded", sourceDurationMs = duration)
                runBlocking { VideoSpeechDecoder(context).decode(exported, {}) { bytes, size -> pcm.write(bytes, 0, size) } }
                assertSourceAudio(pcm.toByteArray())
            } finally { decoder.release() }
        } finally { main { transformer?.cancel() }; output.delete() }
    }

    private fun previewCache() = RenderedPreviewCache(context) {
        Transformer.Builder(context).setAssetLoaderFactory(ExoPlayerAssetLoader.Factory(
            context, DefaultDecoderFactory.Builder(context).build(), Clock.DEFAULT, sources()))
    }

    // Direct CompositionPlayer coverage was replaced after the 1.10.1 secondary-gap deadlock
    // reproduced on both ImageReader and PlayerView. This exercises the shipped local fallback.
    @Test fun cachedPreviewBlendsMovingSourcesPlaysToEndAndSeeksBackward() = runBlocking {
        var retained: File? = null
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var view: androidx.media3.ui.PlayerView
            scenario.onActivity { activity ->
                view = androidx.media3.ui.PlayerView(activity).apply { useController = false }
                activity.setContentView(view)
            }
            withTimeout(90_000) {
                previewCache().withPreview(film) { file ->
                    retained = file
                    assertTrue(file.isFile)
                    val ended = CompletableDeferred<Unit>()
                    var rendered = CompletableDeferred<Unit>()
                    val player = ExoPlayer.Builder(context).build()
                    try {
                        player.addListener(object : Player.Listener {
                            override fun onPlayerError(error: PlaybackException) {
                                ended.completeExceptionally(error); rendered.completeExceptionally(error)
                            }
                            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended.complete(Unit) }
                            override fun onRenderedFirstFrame() { rendered.complete(Unit) }
                        })
                        view.player = player
                        player.setMediaItem(androidx.media3.common.MediaItem.fromUri(Uri.fromFile(file)))
                        player.prepare(); player.play()
                        withTimeout(15_000) { ended.await() }
                        assertTrue("Shortened cached duration: ${player.duration}", kotlin.math.abs(player.duration - film.durationMs) < 100)
                        player.pause()
                        suspend fun frameAt(timeMs: Long): Sample {
                            rendered = CompletableDeferred()
                            player.seekTo(timeMs)
                            withTimeout(5_000) { rendered.await() }
                            delay(100) // Allow the surface compositor to latch the paused decoder frame.
                            val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
                            try {
                                val copied = CompletableDeferred<Int>()
                                android.view.PixelCopy.request(view.videoSurfaceView as android.view.SurfaceView, bitmap,
                                    { copied.complete(it) }, Handler(Looper.getMainLooper()))
                                assertEquals(android.view.PixelCopy.SUCCESS, withTimeout(5_000) { copied.await() })
                                assertEquals(timeMs, player.currentPosition)
                                return sample(bitmap)
                            } finally { bitmap.recycle() }
                        }
                        val early = frameAt(1_750)
                        // Leave a frame of margin inside the blend: paused seeks decode at/after the target.
                        val late = frameAt(2_200)
                        assertDissolve(early, late)
                        assertDissolve(frameAt(1_750), late)
                        assertTrue("Keep cache until player released", file.isFile)
                    } finally { view.player = null; player.release() }
                }
            }
        }
        assertFalse("Disposed preview file remains", requireNotNull(retained).exists())
        assertFalse("Disposed operation directory remains", retained!!.parentFile!!.exists())
    }

    @Test fun cancellingAnActiveRenderDeletesOnlyItsOwnCacheAndNeverPublishes() = runBlocking {
        val root = File(context.cacheDir, "film-previews")
        val before = root.listFiles()?.toSet().orEmpty()
        val started = CompletableDeferred<Unit>()
        var published = false
        val job = launch {
            previewCache().withPreview(film, onProgress = { started.complete(Unit) }) {
                published = true
            }
        }
        try {
            withTimeout(10_000) { started.await() }
            job.cancelAndJoin()
            assertFalse("Cancelled render published a stale result", published)
            assertEquals("Cancellation left an operation artifact", before, root.listFiles()?.toSet().orEmpty())
        } finally { job.cancelAndJoin() }
    }

    @Test fun cachedPhotoVideoDissolvePreservesTrimmedDurationAndMusic() = runBlocking {
        val resolver = context.contentResolver
        val fixtures = mutableMapOf<Uri, ByteArray>()
        fun source(bytes: ByteArray, image: Boolean): Uri {
            val collection = if (image) android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                else android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val uri = requireNotNull(resolver.insert(collection, android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "cached-dissolve-${newId()}.${if (image) "png" else "mp4"}")
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, if (image) "image/png" else "video/mp4")
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }))
            fixtures[uri] = bytes
            requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            return uri
        }
        try {
            val photo = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
            val imageUri = try {
                photo.eraseColor(Color.BLUE)
                val bytes = ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                source(bytes, true)
            } finally { photo.recycle() }
            val videoUri = source(instrumentation.context.assets.open("film-preview/dissolve-red.mp4").use { it.readBytes() }, false)
            val project = Project(clips = listOf(
                VideoClip(uri = imageUri.toString(), name = "Photo", sourceDurationMs = 1_200, mediaKind = MediaKind.IMAGE,
                    trimStartMs = 200, trimEndMs = 1_000, motion = ClipMotion(MotionKeyframe(200), MotionKeyframe(1_000, zoom = 2f)),
                    transitionToNext = TransitionSpec(TransitionKind.CROSS_DISSOLVE, 400)),
                VideoClip(uri = videoUri.toString(), name = "Video", sourceDurationMs = 3_000,
                    trimStartMs = 500, trimEndMs = 1_500, speed = 0.5f, volume = 0f)),
                musicTracks = listOf(MusicTrack(videoUri.toString(), "Music", sourceDurationMs = 3_000, volume = 0.7f, loop = false)))
            withTimeout(90_000) {
                RenderedPreviewCache(context).withPreview(project) { file ->
                    val decoder = MediaMetadataRetriever()
                    try {
                        decoder.setDataSource(file.absolutePath)
                        val duration = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                        assertTrue("Photo/video overlap duration $duration", kotlin.math.abs(duration - 2_400) < 100)
                        val image = requireNotNull(decoder.getFrameAtTime(600_000, MediaMetadataRetriever.OPTION_CLOSEST))
                        try {
                            val color = image.getPixel(image.width / 2, image.height / 4)
                            assertTrue("Both photo and video must be blended", Color.red(color) > 70 && Color.blue(color) > 70)
                        } finally { image.recycle() }
                        val pcm = ByteArrayOutputStream()
                        VideoSpeechDecoder(context).decode(VideoClip(uri = Uri.fromFile(file).toString(), name = "Cached", sourceDurationMs = duration), {}) {
                            bytes, count -> pcm.write(bytes, 0, count)
                        }
                        val samples = ByteBuffer.wrap(pcm.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        var peak = 0
                        while (samples.hasRemaining()) peak = maxOf(peak, kotlin.math.abs(samples.get().toInt()))
                        assertTrue("Music missing from photo/video cached preview", peak > 1_000)
                    } finally { decoder.release() }
                }
            }
            fixtures.forEach { (uri, bytes) -> assertArrayEquals(bytes, requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }) }
        } finally { fixtures.keys.forEach { resolver.delete(it, null, null) } }
    }

    private fun assertSourceAudio(bytes: ByteArray) {
        val pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val rate = 16_000
        fun amplitude(hz: Int, centerMs: Int): Double {
            val count = rate / 20
            val start = (centerMs - 25) * rate / 1_000
            var re = 0.0; var im = 0.0
            repeat(count) { i ->
                val value = pcm.get(start + i) * (0.5 - 0.5 * cos(2 * PI * i / (count - 1)))
                val phase = 2 * PI * hz * i / rate
                re += value * cos(phase); im += value * sin(phase)
            }
            return 4 * hypot(re, im) / count
        }
        // Media3 1.10.1 setSpeed changes pitch as well: the 960Hz source at 0.5x is 480Hz.
        for (hz in listOf(440, 480)) {
            val solo = amplitude(hz, if (hz == 440) 750 else 3_500)
            assertTrue("Missing source tone $hz", solo > 250)
            val early = amplitude(hz, 1_750) / solo
            val late = amplitude(hz, 2_250) / solo
            assertTrue("Source overlap gains $hz: $early -> $late", if (hz == 440)
                early in .55.. .95 && late in .08.. .45 else early in .08.. .45 && late in .55.. .95)
        }
    }
}
