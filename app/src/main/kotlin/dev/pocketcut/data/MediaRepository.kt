package dev.pocketcut.data

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import dev.pocketcut.core.Canvas
import dev.pocketcut.core.DEFAULT_PHOTO_DURATION_MS
import dev.pocketcut.core.MediaKind
import dev.pocketcut.media.ImageSource
import dev.pocketcut.core.MusicTrack
import dev.pocketcut.core.Project
import dev.pocketcut.core.VideoClip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ImportedVideo(val clip: VideoClip, val canvas: Canvas?)

class MediaRepository(private val context: Context) {
    private val resolver get() = context.contentResolver

    private fun persist(uri: Uri) {
        require(uri.scheme == "content") { "Choose a file using the Android document picker" }
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            throw IllegalArgumentException("This provider cannot retain access. Copy the file to local storage and select it in Files.", e)
        }
    }

    private fun displayName(uri: Uri): String = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: "Local media"

    internal suspend fun video(uri: Uri): ImportedVideo = withContext(Dispatchers.IO) {
        persist(uri)
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(context, uri)
            require(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes") { "Selected file has no supported video track" }
            val duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: error("Cannot read this video's duration")
            fun number(key: Int) = metadata.extractMetadata(key)?.toIntOrNull()
            val canvas = Canvas.fromVideo(number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT), number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION))
            ImportedVideo(VideoClip(uri = uri.toString(), name = displayName(uri), sourceDurationMs = duration), canvas)
        } finally { metadata.release() }
    }

    internal suspend fun visual(uri: Uri): ImportedVideo = withContext(Dispatchers.IO) {
        persist(uri)
        val images = ImageSource(context)
        val mimeType = resolver.getType(uri)
        if (mimeType?.startsWith("image/") == true ||
            (mimeType?.startsWith("video/") != true && images.mimeType(uri)?.startsWith("image/") == true)) {
            val info = try { images.inspect(uri) }
            catch (e: android.graphics.ImageDecoder.DecodeException) {
                throw IllegalArgumentException("Cannot decode this photo. Choose an intact JPEG, PNG or WebP image.", e)
            }
            ImportedVideo(VideoClip(uri = uri.toString(), name = displayName(uri),
                sourceDurationMs = DEFAULT_PHOTO_DURATION_MS, mediaKind = MediaKind.IMAGE),
                Canvas.fromVideo(info.width, info.height, 0))
        } else video(uri)
    }

    suspend fun music(uri: Uri): MusicTrack = withContext(Dispatchers.IO) {
        persist(uri)
        MusicTrack(uri.toString(), displayName(uri), sourceDurationMs = audioDuration(uri)).also { it.validate() }
    }

    private fun audioDuration(uri: Uri): Long {
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(context, uri)
            require(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") { "Selected file has no supported audio track" }
            return metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: error("Audio duration is unavailable")
        } finally { metadata.release() }
    }

    suspend fun resolveLegacyMusic(project: Project): Project {
        if (project.musicTracks.none { it.sourceDurationMs == null }) return project
        return withContext(Dispatchers.IO) {
            // Already-open projects have retained read access. Do not request picker grants again.
            project.copy(musicTracks = project.musicTracks.map { track ->
                if (track.sourceDurationMs != null) track else {
                    val duration = audioDuration(track.uri.toUri())
                    track.copy(sourceDurationMs = duration, trimEndMs = duration)
                }
            }).also { it.validate() }
        }
    }

    suspend fun verifyAccess(uris: List<String>) = withContext(Dispatchers.IO) {
        uris.distinct().forEach { value ->
            try {
                resolver.openAssetFileDescriptor(value.toUri(), "r")?.use { }
                    ?: error("Provider returned no file")
            } catch (e: Exception) {
                throw IllegalStateException("A source file is missing or its permission was revoked. Re-import the original media. ($value)", e)
            }
        }
    }
}
