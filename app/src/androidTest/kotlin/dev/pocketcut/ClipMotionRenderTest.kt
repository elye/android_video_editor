package dev.pocketcut

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.ImageReader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Clock
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.AssetDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.*
import dev.pocketcut.media.CompositionFactory
import dev.pocketcut.media.EffectCompiler
import dev.pocketcut.speech.VideoSpeechDecoder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Opt-in device tests. Uses synthetic APK assets and a fresh private cache file, never the gallery. */
@androidx.annotation.OptIn(UnstableApi::class, ExperimentalApi::class)
@RunWith(AndroidJUnit4::class)
class ClipMotionRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val red = VideoClip(uri = "content://fixture/red.mp4", name = "Lead", sourceDurationMs = 1_000)
    // Blue is 16:9 fitted to a square. Zooming it eventually fills the top/bottom letterbox.
    private val blue = VideoClip(uri = "content://fixture/blue.mp4", name = "Animated", sourceDurationMs = 1_000,
        trimStartMs = 250, speed = 0.5f, motion = ClipMotion(MotionKeyframe(500), MotionKeyframe(750, 3f)))
    private val project = Project(clips = listOf(red, blue), output = OutputSettings(Canvas.SQUARE))

    private fun mediaSources() = DefaultMediaSourceFactory(ResolvingDataSource.Factory(DataSource.Factory {
        AssetDataSource(instrumentation.context)
    }) { spec -> spec.withUri(Uri.parse("asset:///film-preview/${spec.uri.lastPathSegment}")) })

    private fun <T> main(block: () -> T): T {
        val task = FutureTask(Callable { block() })
        instrumentation.runOnMainSync(task)
        return task.get()
    }

    @Test fun selectedAndFilmPreviewShowBlueExpandingIntoTheLetterbox() {
        for (isFilm in listOf(false, true)) {
            val ended = CountDownLatch(1)
            var player: Player? = null
            var failure: PlaybackException? = null
            var leadSeen = !isFilm
            var blueWithBar = false
            var blueFilled = false
            val frames = ImageReader.newInstance(160, 160, PixelFormat.RGBA_8888, 3)
            try {
                main {
                    frames.setOnImageAvailableListener({ reader -> reader.acquireLatestImage()?.use { frame ->
                        val plane = frame.planes[0]
                        fun value(y: Int, channel: Int): Int = plane.buffer.get(y * plane.rowStride + frame.width / 2 * plane.pixelStride + channel).toInt() and 255
                        val center = frame.height / 2
                        val edge = frame.height / 12
                        if (value(center, 0) > value(center, 2) + 80 && value(edge, 0) < 60) leadSeen = true
                        if (leadSeen && value(center, 2) > value(center, 0) + 80) {
                            if (value(edge, 2) < 60) blueWithBar = true
                            if (blueWithBar && value(edge, 2) > value(edge, 0) + 80) blueFilled = true
                        }
                    } }, Handler(Looper.getMainLooper()))
                    val video = if (isFilm) CompositionPlayer.Builder(context).setMediaSourceFactory(mediaSources()).build().also {
                        player = it
                        it.setComposition(CompositionFactory.create(project)); it.setVideoSurface(frames.surface, Size(160, 160))
                    } else ExoPlayer.Builder(context).setMediaSourceFactory(mediaSources()).build().also {
                        player = it
                        it.setVideoEffects(EffectCompiler.previewEffects(project, blue)); it.setMediaItem(EffectCompiler.mediaItem(blue))
                        it.setPlaybackSpeed(blue.speed)
                        // Like PlayerView, supply a *sized* surface to ExoPlayer's effect pipeline.
                        it.setVideoSurfaceHolder(object : SurfaceHolder by SurfaceView(context).holder {
                            override fun getSurface() = frames.surface
                            override fun getSurfaceFrame() = Rect(0, 0, frames.width, frames.height)
                        })
                    }
                    video.addListener(object : Player.Listener {
                        override fun onPlayerError(error: PlaybackException) { failure = error; ended.countDown() }
                        override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended.countDown() }
                    })
                    video.prepare(); video.play()
                }
                assertTrue("Timed out (film=$isFilm)", ended.await(30, TimeUnit.SECONDS))
                failure?.let { throw AssertionError("Playback failed (film=$isFilm)", it) }
                assertTrue("Expected blue to expand into letterbox (film=$isFilm)", main { blueFilled })
            } finally {
                main { frames.setOnImageAvailableListener(null, null); player?.release(); frames.close() }
            }
        }
    }

    private fun render(testProject: Project, sources: DefaultMediaSourceFactory = mediaSources(), inspect: (MediaMetadataRetriever, File) -> Unit) {
        val output = File.createTempFile("motion-fixture-", ".mp4", context.cacheDir)
        var transformer: Transformer? = null
        try {
            val done = CountDownLatch(1)
            var error: ExportException? = null
            main {
                val loader = ExoPlayerAssetLoader.Factory(context, DefaultDecoderFactory.Builder(context).build(), Clock.DEFAULT, sources)
                transformer = Transformer.Builder(context).setAssetLoaderFactory(loader)
                    .setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.countDown() }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            error = exportException; done.countDown()
                        }
                    }).build().also { it.start(CompositionFactory.create(testProject), output.absolutePath) }
            }
            assertTrue("Transformer timed out", done.await(60, TimeUnit.SECONDS))
            error?.let { throw AssertionError("Fixture export failed", it) }
            val decoder = MediaMetadataRetriever()
            try {
                decoder.setDataSource(output.absolutePath)
                inspect(decoder, output)
            } finally { decoder.release() }
        } finally {
            main { transformer?.cancel() }
            if (InstrumentationRegistry.getArguments().getString("keepMotionFixture") == "true") {
                android.util.Log.i("MotionFixture", output.name)
            } else output.delete()
        }
    }

    @Test fun captionsTransitionAndMusicExportTogether() {
        val first = red.copy(trimStartMs = 83, transitionToNext = TransitionSpec(TransitionKind.FADE_WHITE, 600),
            captions = listOf(CaptionCue(startMs = 250, endMs = 800, text = "PocketCut review")))
        val film = Project(clips = listOf(first, blue.copy(motion = null, speed = 1f, trimStartMs = 0)),
            musicTracks = listOf(MusicTrack(red.uri, "Fixture tone", sourceDurationMs = 1_000)))
        render(film) { decoder, _ ->
            val titled = requireNotNull(decoder.getFrameAtTime(450_000, MediaMetadataRetriever.OPTION_CLOSEST))
            try {
                var whites = 0
                for (y in titled.height / 2 until titled.height step 3) for (x in 0 until titled.width step 3) {
                    val px = titled.getPixel(x, y)
                    if (Color.red(px) > 160 && Color.green(px) > 160 && Color.blue(px) > 160) whites++
                }
                assertTrue("Expected subtitle glyphs on red", whites > 12)
            } finally { titled.recycle() }
            val boundary = requireNotNull(decoder.getFrameAtTime(917_000, MediaMetadataRetriever.OPTION_CLOSEST))
            try { assertTrue("Expected fade-through-white at join", Color.green(boundary.getPixel(boundary.width / 2, boundary.height / 2)) > 150) }
            finally { boundary.recycle() }
        }
    }

    @Test fun decodedExportContainsBothTonesFadingInOppositeDirections() {
        val film = CrossfadeFixture.project()
        render(film, CrossfadeFixture.mediaSources(instrumentation.context)) { metadata, output ->
            val duration = requireNotNull(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
            assertTrue("Expected a 2s film, got ${duration}ms", kotlin.math.abs(duration - film.durationMs) <= 80)
            val pcm = ByteArrayOutputStream()
            val exported = VideoClip(uri = Uri.fromFile(output).toString(), name = "Decoded crossfade", sourceDurationMs = duration)
            runBlocking { VideoSpeechDecoder(context).decode(exported, {}) { bytes, size -> pcm.write(bytes, 0, size) } }
            CrossfadeFixture.assertCrossfade(pcm.toByteArray(), rate = 16_000, channels = 1)
        }
    }

    @Test fun decodedExportUsesTheSecondClipsTrimmedSlowedClock() = render(project) { decoder, _ ->
                fun checkFrame(us: Long, redCenter: Boolean, blueEdge: Boolean) {
                    val frame = requireNotNull(decoder.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST))
                    try {
                        assertEquals(frame.width, frame.height)
                        val center = frame.getPixel(frame.width / 2, frame.height / 2)
                        val edge = frame.getPixel(frame.width / 2, frame.height / 12)
                        assertTrue("Wrong center at $us: ${Integer.toHexString(center)}",  if (redCenter) Color.red(center) > Color.blue(center) + 80 else Color.blue(center) > Color.red(center) + 80)
                        assertTrue("Wrong letterbox at $us", if (blueEdge) Color.blue(edge) > Color.red(edge) + 80 else maxOf(Color.red(edge), Color.green(edge), Color.blue(edge)) < 60)
                    } finally { frame.recycle() }
                }
                checkFrame(500_000, redCenter = true, blueEdge = false)
                checkFrame(1_333_333, redCenter = false, blueEdge = false) // source ~417ms, still 1x
                checkFrame(2_166_667, redCenter = false, blueEdge = true)  // source ~833ms, holding 3x
    }
}
