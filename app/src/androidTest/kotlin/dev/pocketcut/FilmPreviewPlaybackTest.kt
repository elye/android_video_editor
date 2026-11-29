package dev.pocketcut

import android.graphics.PixelFormat
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.AssetDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.CompositionPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.MusicTrack
import dev.pocketcut.core.Project
import dev.pocketcut.core.VideoClip
import dev.pocketcut.media.CompositionFactory
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Opt-in device test: plays only two synthetic APK assets. No gallery entries or exported files. */
@androidx.annotation.OptIn(UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class)
@RunWith(AndroidJUnit4::class)
class FilmPreviewPlaybackTest {
    // Propagate setup/player/assertion failures to JUnit instead of crashing the app's main thread.
    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask(Callable { block() })
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task)
        return task.get()
    }

    @Test fun filmRendersRedThenBlueWithoutAnExport() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun clip(name: String) = VideoClip(uri = "content://fixture/$name.mp4", name = name, sourceDurationMs = 1_000)
        val red = clip("red")
        val project = Project(clips = listOf(red, clip("blue")), music = MusicTrack(red.uri, "Tone", sourceDurationMs = 1_000, startAtMs = 250))
        val assets = ResolvingDataSource.Factory(DataSource.Factory { AssetDataSource(instrumentation.context) }) { spec ->
            spec.withUri(Uri.parse("asset:///film-preview/${spec.uri.lastPathSegment}"))
        }
        val ended = CountDownLatch(1)
        var error: PlaybackException? = null
        var sawRed = false
        var sawBlueAfterRed = false
        var player: CompositionPlayer? = null
        val frames = ImageReader.newInstance(160, 90, PixelFormat.RGBA_8888, 3)
        try {
            onMain {
                frames.setOnImageAvailableListener({ reader ->
                    reader.acquireLatestImage()?.use { frame ->
                        val plane = frame.planes[0]
                        val center = (frame.height / 2) * plane.rowStride + (frame.width / 2) * plane.pixelStride
                        val r = plane.buffer.get(center).toInt() and 255
                        val b = plane.buffer.get(center + 2).toInt() and 255
                        if (r > b + 80) sawRed = true
                        if (sawRed && b > r + 80) sawBlueAfterRed = true
                    }
                }, Handler(Looper.getMainLooper()))
                val film = CompositionPlayer.Builder(instrumentation.targetContext)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(assets)).build()
                player = film
                film.addListener(object : Player.Listener {
                    override fun onPlayerError(failure: PlaybackException) { error = failure; ended.countDown() }
                    override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended.countDown() }
                })
                film.setComposition(CompositionFactory.create(project))
                film.setVideoSurface(frames.surface, Size(160, 90))
                film.prepare()
                film.play()
            }
            assertTrue("Playback timed out", ended.await(30, TimeUnit.SECONDS))
            error?.let { throw AssertionError("Film playback failed", it) }
            // Duration is unknown until Media3 prepares the timeline asynchronously.
            assertEquals(2_000L, onMain { requireNotNull(player).duration })
            assertTrue("Expected red followed by blue in output frames", onMain { sawBlueAfterRed })
        } finally {
            onMain {
                frames.setOnImageAvailableListener(null, null)
                player?.release()
                frames.close()
            }
        }
    }
}
