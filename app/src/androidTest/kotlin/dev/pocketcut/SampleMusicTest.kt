package dev.pocketcut

import android.content.ContentValues
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.*
import dev.pocketcut.data.*
import dev.pocketcut.media.ExportEngine
import dev.pocketcut.media.WaveformReader
import dev.pocketcut.media.WaveformResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SampleMusicTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun everyBundledTrackIsSeekableStereoMusicWithItsAdvertisedDuration() = runBlocking {
        assertEquals(3, SampleMusic.entries.map { it.slug }.distinct().size)
        for (song in SampleMusic.entries) {
            val track = song.track(context)
            assertTrue(track.sourceDurationMs!! in 60_000L..180_000L)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, song.uri(context), null)
                assertEquals(1, extractor.trackCount)
                val format = extractor.getTrackFormat(0)
                assertEquals("audio/mp4a-latm", format.getString(MediaFormat.KEY_MIME))
                assertEquals(2, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                assertTrue("Unexpected duration for ${song.title}", kotlin.math.abs(song.seconds * 1_000_000L - format.getLong(MediaFormat.KEY_DURATION)) <= 50_000L)
            } finally { extractor.release() }
            // Decode from the final two seconds, not just the easily reachable first AAC packet.
            val end = song.seconds * 1000L
            val window = VideoClip(uri = track.uri, name = track.name, sourceDurationMs = end, trimStartMs = end-2000, trimEndMs = end-1000)
            val wave = WaveformReader.read(context, window)
            assertTrue("Unreadable audio in ${song.title}: $wave", wave is WaveformResult.Decoded)
            val env = (wave as WaveformResult.Decoded).envelope
            assertTrue((0 until env.binCount).any { env.magnitudeAt(it) > 40 })
        }
        val unknown = SampleMusic.LANTERNS.uri(context).buildUpon().appendPath("unknown").build()
        assertThrows(java.io.FileNotFoundException::class.java) { context.contentResolver.openAssetFileDescriptor(unknown,"r")?.close() }
        Unit
    }

    @Test fun reopenedSampleProjectExportsAudibleMusicOverASilentVideo() = runBlocking {
        val resolver = context.contentResolver
        val source = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "sample-music-fixture-blue.mp4"); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        val clip = VideoClip(uri = source.toString(), name = "Silent blue", sourceDurationMs = 1000)
        val project = Project(name = "Bundled music fixture", clips = listOf(clip),
            music = SampleMusic.STEPS.track(context).copy(trimStartMs = 36_000, trimEndMs = 37_000, loop = false))
        var export: Uri? = null
        try {
            instrumentation.context.assets.open("film-preview/blue.mp4").use { input -> requireNotNull(resolver.openOutputStream(source)).use { input.copyTo(it) } }
            ProjectRepository(context).save(project)
            val reopened = ProjectRepository(context).load(project.id)
            assertEquals(project, reopened)
            MediaRepository(context).verifyAccess(listOf(reopened.music!!.uri, clip.uri))
            val result = withTimeout(60_000) { ExportEngine(context).export(reopened) { _, _ -> } }
            export = result
            val wave = WaveformReader.read(context, clip.copy(uri = result.toString(), trimStartMs = 100, trimEndMs = 900))
            assertTrue("Expected decoded music in export: $wave", wave is WaveformResult.Decoded)
            val env = (wave as WaveformResult.Decoded).envelope
            assertTrue("Silent export", (0 until env.binCount).count { env.magnitudeAt(it) > 40 } > env.binCount/2)
        } finally {
            export?.let { resolver.delete(it, null, null) }; resolver.delete(source, null, null)
            context.filesDir.resolve("projects/${project.id}.json").delete()
        }
    }
}
