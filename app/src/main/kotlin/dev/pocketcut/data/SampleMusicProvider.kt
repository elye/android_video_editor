package dev.pocketcut.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FileNotFoundException

/** App-private, read-only catalogue. AFD offsets/lengths allow Media3 to seek inside the APK. */
class SampleMusicProvider : ContentProvider() {
    override fun onCreate() = true
    private fun song(uri: Uri) = SampleMusic.entries.firstOrNull { it.uri(requireNotNull(context)) == uri }
        ?: throw FileNotFoundException("Unknown PocketCut music track")
    override fun getType(uri: Uri): String { song(uri); return "audio/mp4" }
    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Built-in music is read-only")
        return requireNotNull(context).resources.openRawResourceFd(song(uri).audio)
            ?: throw FileNotFoundException("Music resource is not seekable")
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
        val track = song(uri)
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns, 1).apply {
            addRow(columns.map { when (it) {
                OpenableColumns.DISPLAY_NAME -> "${track.title}.m4a"
                OpenableColumns.SIZE -> openAssetFile(uri, "r").use { fd -> fd.length }
                else -> null
            } })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException("Read-only music")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Read-only music")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Read-only music")
}
