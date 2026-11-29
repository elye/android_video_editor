package dev.pocketcut.ui

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.result.contract.ActivityResultContracts
import dev.pocketcut.core.Project
import dev.pocketcut.core.SubtitleFileCodec

internal object SubtitleFileDocuments {
    object Open : ActivityResultContracts.OpenDocument() {
        override fun createIntent(context: Context, input: Array<String>): Intent =
            super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    }

    object Create : ActivityResultContracts.CreateDocument("application/x-subrip") {
        override fun createIntent(context: Context, input: String): Intent =
            super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    }

    fun read(resolver: ContentResolver, uri: Uri, durationMs: Long) = run {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Choose a document from local storage" }
        requireNotNull(resolver.openInputStream(uri)) { "Cannot read the selected document" }
            .use { SubtitleFileCodec.read(it, durationMs) }
    }

    /** Never request truncation. Some providers can return an existing URI from CreateDocument. */
    fun writeNew(resolver: ContentResolver, uri: Uri, project: Project, bytes: ByteArray) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Choose a document in local storage" }
        val destination = uri.toString()
        require(project.clips.none { it.uri == destination } && project.musicTracks.none { it.uri == destination }) {
            "Cannot write subtitles to a project media file. Choose a new .srt file."
        }
        requireNotNull(resolver.openFileDescriptor(uri, "rw")) { "Cannot open the new subtitle document" }.use { fd ->
            require(fd.statSize == 0L) { "Choose a new, empty .srt file in local storage; the destination must report its size" }
            ParcelFileDescriptor.AutoCloseOutputStream(fd).use { it.write(bytes) }
        }
    }
}
