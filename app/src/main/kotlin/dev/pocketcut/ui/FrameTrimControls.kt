package dev.pocketcut.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.pocketcut.core.FrameTrimIndex
import dev.pocketcut.core.MediaKind
import dev.pocketcut.core.TimeInput
import dev.pocketcut.core.VideoClip
import dev.pocketcut.media.FrameTrimSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
internal fun FrameTrimControls(clip: VideoClip, relativePlayheadMs: Long, enabled: Boolean, onApply: (Long, Long) -> Unit) {
    if (clip.mediaKind == MediaKind.IMAGE) return
    var openingMs by remember(clip.id, clip.uri, clip.trimStartMs, clip.trimEndMs, enabled) { mutableStateOf<Long?>(null) }
    OutlinedButton(onClick = { openingMs = clip.trimStartMs + relativePlayheadMs.coerceIn(0, clip.sourceSpanMs) }, enabled = enabled) {
        Text("Inspect source frames")
    }
    val initialMs = openingMs ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) openingMs = null }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val resolver = LocalContext.current.contentResolver
    val source = remember(resolver) { FrameTrimSource(resolver) }
    val uri = remember(clip.uri) { Uri.parse(clip.uri) }
    var index by remember { mutableStateOf<FrameTrimIndex?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(source, uri, clip.sourceDurationMs) {
        try { index = source.index(uri, clip.sourceDurationMs) }
        catch (e: CancellationException) { throw e }
        catch (e: SecurityException) { error = "Permission lost. Re-import the original local video." }
        catch (e: Exception) { error = e.localizedMessage ?: "Cannot read video samples from this file." }
    }
    AlertDialog(
        onDismissRequest = { openingMs = null },
        title = { Text("Inspect source frames") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(clip.name, style = MaterialTheme.typography.titleSmall)
                val frames = index
                when {
                    error != null -> Text("Frame trim unavailable: $error Use the source time fields instead.")
                    frames == null -> { Text("Reading video sample times…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    else -> FrameTrimSelection(clip, uri, source, frames, initialMs) { start, end ->
                        onApply(start, end)
                        openingMs = null
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { openingMs = null }) { Text(if (index == null && error == null) "Cancel lookup" else "Close") } },
    )
}

@Composable
private fun FrameTrimSelection(clip: VideoClip, uri: Uri, source: FrameTrimSource, index: FrameTrimIndex, initialMs: Long, onApply: (Long, Long) -> Unit) {
    var selected by remember(index) { mutableIntStateOf(index.inspectAt(initialMs, clip.trimStartMs, clip.trimEndMs)) }
    val ptsUs = index.presentationTimeUs(selected)
    val label = "Frame ${selected + 1} of ${index.size} · source ${ptsUs / 1_000_000}.${(ptsUs % 1_000_000).toString().padStart(6, '0')} s"
    Text(label, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    // Key the entire thumbnail state, so a previous frame is never labeled as the new selection.
    key(index, selected) {
        var image by remember { mutableStateOf<Bitmap?>(null) }
        var failure by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(source, uri, ptsUs) {
            delay(100) // Coalesce slider drags and repeated steps before touching the decoder.
            try { image = source.thumbnail(uri, ptsUs) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure = e.localizedMessage ?: "Unsupported decoder output." }
        }
        val bitmap = image
        // Reserve the same space while decoding: repeated frame steps must not move Apply under a finger.
        Box(Modifier.fillMaxWidth().height(104.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
            if (bitmap != null) Image(bitmap.asImageBitmap(), "Source image for frame ${selected + 1}, without edits", Modifier.fillMaxSize())
            else Text(if (failure != null) "Thumbnail unavailable: $failure You can still trim by timestamp." else "Loading source frame…", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (index.size > 1) Slider(value = selected.toFloat(), onValueChange = { selected = it.roundToInt().coerceIn(0, index.size - 1) },
        valueRange = 0f..(index.size - 1).toFloat(), modifier = Modifier.semantics { contentDescription = "Browse source frames" })
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { selected-- }, enabled = selected > 0, modifier = Modifier.weight(1f)) { Text("Previous frame") }
        OutlinedButton(onClick = { selected++ }, enabled = selected + 1 < index.size, modifier = Modifier.weight(1f)) { Text("Next frame") }
    }
    val startMs = index.startMsFor(selected, clip.trimEndMs)
    val endMs = index.endMsFor(selected, clip.trimStartMs)
    Text("Keep this frame as the first or last. The other trim edge stays fixed. Cuts need a distinct millisecond boundary and must keep at least 0.1 s.", style = MaterialTheme.typography.bodySmall)
    Button(onClick = { onApply(requireNotNull(startMs), clip.trimEndMs) }, enabled = startMs != null && startMs != clip.trimStartMs, modifier = Modifier.fillMaxWidth()) {
        Text("Apply start at frame" + (startMs?.let { " · ${TimeInput.seconds(it)} s" } ?: ""))
    }
    Button(onClick = { onApply(clip.trimStartMs, requireNotNull(endMs)) }, enabled = endMs != null && endMs != clip.trimEndMs, modifier = Modifier.fillMaxWidth()) {
        Text("Apply end after frame" + (endMs?.let { " · ${TimeInput.seconds(it)} s" } ?: ""))
    }
}
