package dev.pocketcut.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.pocketcut.data.SampleMusic
import java.util.Locale

@Composable
internal fun MusicLibraryDialog(replacing: Boolean, onPickFile: () -> Unit, onUse: (SampleMusic) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Auditioning is transient: don't autoplay on recreation or change the project's music bed.
    var preview by remember { mutableStateOf<SampleMusic?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var playing by remember(preview) { mutableStateOf(false) }
    preview?.let { song -> key(song) {
        MusicAudition(song.track(context).copy(volume = 0.7f, loop = false), onStopped = { preview = null }, onError = { error = it },
            onPlayingChanged = { playing = it })
    } }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Music library") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("PocketCut Originals · Included offline", style = MaterialTheme.typography.titleSmall)
            Text("Use these tracks in personal or commercial videos. No royalties or credit required.",
                style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("sample-list"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(SampleMusic.entries.toList(), key = { it.slug }) { song ->
                    Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 2.dp) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Text(song.title, style = MaterialTheme.typography.titleMedium)
                            val duration = String.format(Locale.ROOT, "%d:%02d", song.seconds / 60, song.seconds % 60)
                            Text(if (preview == song && playing) "Playing preview · $duration" else "$duration · ${song.style}",
                                style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(modifier = Modifier.testTag("preview-${song.slug}"), onClick = {
                                    error = null; preview = if (preview == song) null else song
                                }) { Text(if (preview == song) "Stop" else "Preview") }
                                TextButton(modifier = Modifier.testTag("use-${song.slug}"), onClick = { onUse(song) }) {
                                    Text(if (replacing) "Replace track" else "Use track")
                                }
                            }
                        }
                    }
                }
            }
        }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = onPickFile) { Text("Choose audio file…") } })
}
