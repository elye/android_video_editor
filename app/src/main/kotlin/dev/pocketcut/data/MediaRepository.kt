package dev.pocketcut.data

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import dev.pocketcut.core.MusicTrack
import dev.pocketcut.core.Project
import dev.pocketcut.core.VideoClip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

    suspend fun video(uri: Uri): VideoClip = withContext(Dispatchers.IO) {
        persist(uri)
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(context, uri)
            require(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes") { "Selected file has no supported video track" }
            val duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: error("Cannot read this video's duration")
            VideoClip(uri = uri.toString(), name = displayName(uri), sourceDurationMs = duration)
        } finally { metadata.release() }
    }

    suspend fun music(uri: Uri): MusicTrack = withContext(Dispatchers.IO) {
        persist(uri)
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(context, uri)
            require(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") { "Selected file has no supported audio track" }
            val duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: error("Audio duration is unavailable")
            MusicTrack(uri.toString(), displayName(uri), sourceDurationMs = duration).also { it.validate() }
        } finally { metadata.release() }
    }

    suspend fun resolveLegacyMusic(project: Project): Project {
        val track = project.music ?: return project
        if (track.sourceDurationMs != null) return project
        val resolved = music(track.uri.toUri())
        return project.copy(music = track.copy(sourceDurationMs = resolved.sourceDurationMs, trimEndMs = resolved.trimEndMs))
            .also { it.validate() }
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
