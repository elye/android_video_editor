package dev.pocketcut

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.*
import dev.pocketcut.data.MediaRepository
import dev.pocketcut.data.ProjectRepository
import dev.pocketcut.media.ImageSource
import dev.pocketcut.media.WaveformReader
import dev.pocketcut.media.WaveformResult
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoImportTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver get() = context.contentResolver
    private val created = mutableListOf<Uri>()

    private fun fixture(bytes: ByteArray, mime: String): Uri {
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "pocketcut-photo-fixture-${newId()}")
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }))
        created += uri
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
        context.grantUriPermission(context.packageName, uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        return uri
    }

    private fun clean() {
        created.forEach { uri ->
            if (resolver.persistedUriPermissions.any { it.uri == uri }) {
                resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            resolver.delete(uri, null, null)
        }
        created.clear()
    }

    private fun image(format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(Color.RED)
            ByteArrayOutputStream().use { stream ->
                check(bitmap.compress(format, 100, stream))
                stream.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    @Suppress("DEPRECATION")
    @Test fun importsSupportedPhotosRetainsGrantsAndPersistsMixedFilm() = runBlocking {
        val storage = ProjectRepository(context)
        var project: Project? = null
        try {
            val repository = MediaRepository(context)
            val clips = listOf(Bitmap.CompressFormat.JPEG to "image/jpeg", Bitmap.CompressFormat.PNG to "image/png",
                Bitmap.CompressFormat.WEBP to "image/webp").map { (format, mime) ->
                val uri = fixture(image(format), mime)
                val imported = repository.visual(uri)
                assertEquals(MediaKind.IMAGE, imported.clip.mediaKind)
                assertEquals(5_000L, imported.clip.sourceDurationMs)
                assertEquals(Canvas.LANDSCAPE, imported.canvas)
                assertTrue(resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission })
                val thumbnail = ImageSource(context).decode(uri, 20, 20)
                try { assertEquals(20, thumbnail.width); assertEquals(10, thumbnail.height) }
                finally { thumbnail.recycle() }
                imported.clip
            }
            val edited = Timeline.setPhotoDuration(Project(clips = clips), clips.first().id, 7_000)
            project = edited.copy(name = "Photo persistence fixture ${newId()}", clips = edited.clips +
                VideoClip(uri = "content://fixture/video/1", name = "Video", sourceDurationMs = 1_000))
            storage.save(project)
            assertEquals(project, storage.load(project.id))
        } finally {
            project?.let { context.filesDir.resolve("projects/${it.id}.json").delete() }
            clean()
        }
    }

    @Test fun exifOrientationDeterminesCanvasAndThumbnailWithoutDoubleRotation() = runBlocking {
        try {
            val jpeg = image(Bitmap.CompressFormat.JPEG)
            // APP1 EXIF, little-endian TIFF, one orientation=6 (90 degree clockwise) SHORT entry.
            val exif = intArrayOf(0xff, 0xe1, 0, 34, 0x45, 0x78, 0x69, 0x66, 0, 0,
                0x49, 0x49, 42, 0, 8, 0, 0, 0, 1, 0,
                0x12, 1, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0, 0, 0, 0, 0).map { it.toByte() }.toByteArray()
            val uri = fixture(jpeg.copyOfRange(0, 2) + exif + jpeg.copyOfRange(2, jpeg.size), "image/jpeg")
            val imported = MediaRepository(context).visual(uri)
            assertEquals(Canvas.PORTRAIT, imported.canvas)
            assertEquals(0, imported.clip.rotation)
            val info = ImageSource(context).inspect(uri)
            assertEquals(40, info.width); assertEquals(80, info.height)
            val thumbnail = ImageSource(context).decode(uri, 20, 20)
            try { assertEquals(10, thumbnail.width); assertEquals(20, thumbnail.height) }
            finally { thumbnail.recycle() }
        } finally { clean() }
    }

    @Test fun unsupportedAndMalformedImagesFailAndPhotosSkipAudioDecoding() = runBlocking {
        try {
            // A complete single-pixel GIF; animated and static GIF are both unsupported.
            val gif = android.util.Base64.decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7", android.util.Base64.DEFAULT)
            val unsupported = fixture(gif, "image/gif")
            val malformed = fixture(byteArrayOf(1, 2, 3, 4), "image/png")
            try {
                MediaRepository(context).visual(unsupported)
                fail("GIF must be rejected")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("JPEG, PNG or WebP"))
            }
            try {
                MediaRepository(context).visual(malformed)
                fail("Malformed image must be rejected")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("Cannot decode this photo"))
            }
            val photo = VideoClip(uri = "content://missing/photo", name = "No decoder access", sourceDurationMs = 5_000,
                mediaKind = MediaKind.IMAGE)
            assertEquals(WaveformResult.NoTrack, WaveformReader.read(context, photo))
        } finally { clean() }
    }
}
