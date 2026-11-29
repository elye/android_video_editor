package dev.pocketcut

import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.transformer.CompositionPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.media.CompositionFactory
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Opt-in device test: mixed PCM is tapped before speaker output; no microphone, gallery or export. */
@androidx.annotation.OptIn(UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class)
@RunWith(AndroidJUnit4::class)
class FilmPreviewPlaybackTest {
    // Propagate setup/player/assertion failures to JUnit instead of crashing the app's main thread.
    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask(Callable { block() })
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task)
        return task.get()
    }

    @Test fun filmRendersRedThenBlueAndBothMusicTonesAcrossTheJoinWithoutAnExport() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val project = CrossfadeFixture.project()
        val sources = CrossfadeFixture.mediaSources(instrumentation.context)
        val pcm = ByteArrayOutputStream()
        var rate = 0
        var channels = 0
        var encoding = C.ENCODING_INVALID
        val tap = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
            override fun flush(sampleRateHz: Int, channelCount: Int, pcmEncoding: Int) {
                rate = sampleRateHz; channels = channelCount; encoding = pcmEncoding
            }
            override fun handleBuffer(buffer: ByteBuffer) {
                pcm.write(ByteArray(buffer.remaining()).also { buffer.get(it) })
            }
        })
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
                    .setMediaSourceFactory(sources)
                    .setAudioSink(DefaultAudioSink.Builder(instrumentation.targetContext).setAudioProcessors(arrayOf(tap)).build())
                    .build()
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
            assertEquals(C.ENCODING_PCM_16BIT, encoding)
            CrossfadeFixture.assertCrossfade(pcm.toByteArray(), rate, channels)
        } finally {
            onMain {
                frames.setOnImageAvailableListener(null, null)
                player?.release()
                frames.close()
            }
        }
    }
}
