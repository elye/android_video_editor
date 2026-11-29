package dev.pocketcut

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.VideoClip
import dev.pocketcut.media.WaveformReader
import dev.pocketcut.media.WaveformResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WaveformDecoderTest {
    private fun readAsset(name: String): WaveformResult {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fixture = File.createTempFile("waveform-", ".mp4", context.cacheDir)
        try {
            instrumentation.context.assets.open("film-preview/$name.mp4").use { input ->
                fixture.outputStream().use { output -> input.copyTo(output) }
            }
            // Deliberately mute and speed up the clip: a source waveform must ignore output edits.
            val clip = VideoClip(uri = Uri.fromFile(fixture).toString(), name = name, sourceDurationMs = 1_000,
                trimStartMs = 250, trimEndMs = 750, volume = 0f, speed = 2f)
            return runBlocking { WaveformReader.read(context, clip) }
        } finally { fixture.delete() }
    }

    @Test fun nonzeroTrimDecodesThePackagedTone() {
        val loaded = readAsset("red")
        assertTrue("Expected decoded AAC, got $loaded", loaded is WaveformResult.Decoded)
        val envelope = (loaded as WaveformResult.Decoded).envelope
        assertTrue(requireNotNull(envelope.peakSourceMs) in 250L until 750L)
        assertTrue("Most bins should contain the tone", (0 until envelope.binCount).count { envelope.magnitudeAt(it) > 200 } > envelope.binCount * 0.8)
    }

    @Test fun videoOnlyFixtureHasNoTrackNotAnInventedSilentWaveform() {
        assertEquals(WaveformResult.NoTrack, readAsset("blue"))
    }
}
