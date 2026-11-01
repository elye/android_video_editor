package dev.pocketcut

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.*
import dev.pocketcut.media.TimedCaptionOverlay
import dev.pocketcut.speech.OfflineSpeechModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.vosk.LibVosk
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/** Opt-in device tests. Fixtures are generated in a unique test-owned cache directory. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class OfflineCaptionsTest {
    @Test fun bundledModelLoadsAndRecognizesSilenceWithoutNetwork() = runBlocking {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(target.cacheDir, "caption-model-test-${newId()}").apply { check(mkdirs()) }
        val isolated = object : ContextWrapper(target) { override fun getNoBackupFilesDir(): File = fixture }
        try {
            val directory = OfflineSpeechModel(isolated).prepare { }
            assertTrue(File(directory, "am/final.mdl").length() > 1_000_000)
            LibVosk.vosk_set_log_level(-1)
            Model(directory.absolutePath).use { model ->
                Recognizer(model, 16_000f).use { recognizer ->
                    recognizer.setWords(true)
                    recognizer.acceptWaveForm(ByteArray(32_000), 32_000)
                    assertTrue(SpeechResultParser.words(recognizer.finalResult).isEmpty())
                }
            }
        } finally { fixture.deleteRecursively() }
    }
    @Test fun bitmapCaptionAppearsOnlyWithinItsTimedRange() {
        val clip = VideoClip(uri = "content://fixture/video", name = "Fixture", sourceDurationMs = 5_000,
            captions = listOf(CaptionCue(startMs = 1_000, endMs = 2_000, text = "Local caption test")))
        val overlay = TimedCaptionOverlay(CaptionTimeline(Project(clips = listOf(clip))), OutputSettings())
        try {
            assertEquals(1, overlay.getBitmap(0).width)
            assertTrue(overlay.getBitmap(1_500_000).width > 1)
            assertTrue(overlay.getBitmap(1_500_000).height > 1)
            assertEquals(1, overlay.getBitmap(2_000_000).width)
            assertTrue(overlay.getBitmap(1_000_000).width > 1)
        } finally { overlay.release() }
    }
}
