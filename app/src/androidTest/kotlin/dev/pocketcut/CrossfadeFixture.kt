package dev.pocketcut

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dev.pocketcut.core.MusicTrack
import dev.pocketcut.core.Project
import dev.pocketcut.core.VideoClip
import org.junit.Assert.assertTrue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Same two identifiable music signals in the exported AAC and the preview's final audio sink. */
@androidx.annotation.OptIn(UnstableApi::class)
internal object CrossfadeFixture {
    private const val LOW = 440
    private const val HIGH = 960
    private const val RATE = 44_100

    fun project(): Project {
        fun clip(name: String) = VideoClip(uri = "content://fixture/$name.mp4", name = name, sourceDurationMs = 1_000, volume = 0f)
        fun tone(hz: Int) = MusicTrack("content://fixture/$hz.wav", "$hz Hz", sourceDurationMs = 1_000, loop = false, volume = 0.8f)
        // Low plays [250,1250), high [850,1850). Both must be audible across the video cut at 1000ms.
        return Project(clips = listOf(clip("red"), clip("blue")), musicTracks = listOf(
            tone(LOW).copy(startAtMs = 250, crossfadeToNextMs = 400), tone(HIGH)))
    }

    fun mediaSources(testContext: Context): DefaultMediaSourceFactory {
        val inputs = mapOf("$LOW.wav" to wav(LOW), "$HIGH.wav" to wav(HIGH)) +
            listOf("red.mp4", "blue.mp4").associateWith { testContext.assets.open("film-preview/$it").use { asset -> asset.readBytes() } }
        return DefaultMediaSourceFactory(DataSource.Factory { ByteArrayDataSource { uri -> inputs.getValue(requireNotNull(uri.lastPathSegment)) } })
    }

    private fun wav(hz: Int): ByteArray = ByteBuffer.allocate(44 + RATE * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
        fun tag(s: String) { put(s.toByteArray(Charsets.US_ASCII)) }
        tag("RIFF"); putInt(capacity() - 8); tag("WAVE"); tag("fmt "); putInt(16)
        putShort(1); putShort(1); putInt(RATE); putInt(RATE * 2); putShort(2); putShort(16)
        tag("data"); putInt(RATE * 2)
        repeat(RATE) { putShort((12_000 * sin(2 * PI * hz * it / RATE)).toInt().toShort()) }
    }.array()

    /** Compare amplitudes to *this output's* solo sections; allow codec delay/loss, not a cut or flat overlay. */
    fun assertCrossfade(bytes: ByteArray, rate: Int, channels: Int) {
        val pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        require(rate > 0 && channels > 0)
        fun amplitude(hz: Int, centerMs: Int): Double {
            val start = (centerMs - 25) * rate / 1_000
            val count = rate / 20 // 50 ms Hann-windowed projection onto the test frequency.
            assertTrue("Output too short at ${centerMs}ms", (start + count) * channels <= pcm.limit())
            var re = 0.0; var im = 0.0
            repeat(count) { i ->
                val sample = pcm.get((start + i) * channels) * (0.5 - 0.5 * cos(2 * PI * i / (count - 1)))
                val phase = 2 * PI * hz * i / rate
                re += sample * cos(phase); im += sample * sin(phase)
            }
            return 4 * hypot(re, im) / count
        }
        for (hz in listOf(LOW, HIGH)) {
            val solo = amplitude(hz, if (hz == LOW) 600 else 1_550)
            assertTrue("Missing solo $hz Hz: $solo", solo > 250)
            val absent = amplitude(hz, if (hz == LOW) 1_550 else 600)
            assertTrue("Unexpected $hz Hz outside its entry: $absent", absent < solo * 0.08)
            val quiet = amplitude(hz, if (hz == LOW) 1_150 else 950) / solo
            val loud = amplitude(hz, if (hz == LOW) 950 else 1_150) / solo
            assertTrue("Expected 25% $hz Hz during overlap, got $quiet", quiet in 0.08..0.45)
            assertTrue("Expected 75% $hz Hz during overlap, got $loud", loud in 0.55..0.92)
        }
    }
}
