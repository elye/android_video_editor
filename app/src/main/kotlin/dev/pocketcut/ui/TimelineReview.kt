package dev.pocketcut.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import dev.pocketcut.core.MediaKind
import dev.pocketcut.media.ImageSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private data class Sample(val uri: String, val sourceMs: Long, val mediaKind: MediaKind)
private val slots = Semaphore(1)
private val bitmaps = object : LruCache<Sample, Bitmap>(4 * 1024 * 1024) {
    override fun sizeOf(key: Sample, value: Bitmap) = value.allocationByteCount
}

/** Small, read-only source images. Rendered previews (not these thumbnails) show edits. */
@Composable
internal fun SourceThumbnail(uri: String, sourceMs: Long, modifier: Modifier = Modifier, mediaKind: MediaKind = MediaKind.VIDEO) {
    val context = LocalContext.current.applicationContext
    val sample = remember(uri, sourceMs, mediaKind) { Sample(uri, if (mediaKind == MediaKind.IMAGE) 0 else sourceMs, mediaKind) }
    key(sample) {
        var image by remember { mutableStateOf(bitmaps.get(sample)) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(sample) {
            if (image != null) return@LaunchedEffect
            // Explicitly dispatch publication back to the UI thread, including under the
            // instrumentation frame clock. Rapid scrubbing starts and cancels many decodes.
            withContext(Dispatchers.Main) {
                try {
                    image = withContext(Dispatchers.IO) { slots.withPermit {
                        ensureActive()
                        bitmaps.get(sample) ?: (if (mediaKind == MediaKind.IMAGE) {
                            ImageSource(context).decode(Uri.parse(uri), 192, 108)
                        } else MediaMetadataRetriever().use { retriever ->
                            retriever.setDataSource(context, Uri.parse(uri))
                            retriever.getScaledFrameAtTime(sourceMs * 1_000, MediaMetadataRetriever.OPTION_CLOSEST, 192, 108)
                        })?.also { bitmaps.put(sample, it) }
                    } }
                    failed = image == null
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
            }
        }
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            val bitmap = image
            if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Text(if (failed) "No thumbnail" else "…", style = MaterialTheme.typography.labelSmall)
        }
    }
}
