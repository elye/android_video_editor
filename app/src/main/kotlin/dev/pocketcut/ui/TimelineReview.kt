package dev.pocketcut.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.pocketcut.core.ReviewRuler
import dev.pocketcut.core.TimeInput
import dev.pocketcut.core.VideoClip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private data class Sample(val uri: String, val sourceMs: Long)
private val slots = Semaphore(1)
private val bitmaps = object : LruCache<Sample, Bitmap>(4 * 1024 * 1024) {
    override fun sizeOf(key: Sample, value: Bitmap) = value.allocationByteCount
}

/** Small, read-only source images. Rendered previews (not these thumbnails) show edits. */
@Composable
internal fun SourceThumbnail(uri: String, sourceMs: Long, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val sample = remember(uri, sourceMs) { Sample(uri, sourceMs) }
    key(sample) {
        var image by remember { mutableStateOf(bitmaps.get(sample)) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(sample) {
            if (image != null) return@LaunchedEffect
            try {
                image = withContext(Dispatchers.IO) { slots.withPermit {
                    ensureActive()
                    bitmaps.get(sample) ?: MediaMetadataRetriever().use { retriever ->
                        retriever.setDataSource(context, Uri.parse(uri))
                        retriever.getScaledFrameAtTime(sourceMs * 1_000, MediaMetadataRetriever.OPTION_CLOSEST, 192, 108)
                    }?.also { bitmaps.put(sample, it) }
                } }
                failed = image == null
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
        }
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            val bitmap = image
            if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Text(if (failed) "No thumbnail" else "…", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** A continuous film-time scale, independent of clip count, trims or source speed. */
@Composable
internal fun TimelineReview(clips: List<VideoClip>, selected: VideoClip, enabled: Boolean, onSeek: (VideoClip, Long) -> Unit) {
    var zoom by rememberSaveable { mutableIntStateOf(1) }
    val ruler = remember(clips, zoom) { ReviewRuler(clips, zoom) }
    Text("Film timeline · ${TimeInput.seconds(ruler.stepMs)} s per thumbnail", style = MaterialTheme.typography.titleSmall)
    Text("Timeline zoom", style = MaterialTheme.typography.labelMedium)
    ChoiceRow(listOf(1, 2, 4, 8), zoom, enabled, { "${it}×" }) { zoom = it }
    val list = rememberLazyListState()
    var previousStep by remember { mutableLongStateOf(ruler.stepMs) }
    LaunchedEffect(ruler.stepMs) {
        if (previousStep != ruler.stepMs) list.scrollToItem(ruler.indexAt(list.firstVisibleItemIndex * previousStep))
        previousStep = ruler.stepMs
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = (maxWidth / 4).coerceAtLeast(64.dp)
        LazyRow(state = list) {
            items(ruler.count) { i ->
                val mark = ruler.mark(i)
                Column(Modifier.width((width * mark.widthFraction).coerceAtLeast(1.dp)).clickable(enabled = enabled, onClickLabel = "Seek clip ${mark.clipIndex + 1} at ${TimeInput.seconds(mark.filmMs)} seconds in film") { onSeek(mark.clip, mark.sourceMs) }.padding(1.dp)) {
                    SourceThumbnail(mark.clip.uri, mark.sourceMs, Modifier.fillMaxWidth().height(48.dp))
                    Text("${TimeInput.seconds(mark.filmMs)} s", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }
    Text("Film time · Swipe to review the sequence. Tap a thumbnail to select its clip and seek. Thumbnails show the source without effects.", style = MaterialTheme.typography.bodySmall)
    Text("Audio · ${selected.name}", style = MaterialTheme.typography.labelMedium)
    ClipWaveform(selected)
}
