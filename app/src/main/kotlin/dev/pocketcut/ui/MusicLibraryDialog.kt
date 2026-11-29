package dev.pocketcut.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pocketcut.data.SampleMusic
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicLibraryDialog(replacing: Boolean, onPickFile: () -> Unit, onUse: (SampleMusic) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var song by rememberSaveable { mutableStateOf(SampleMusic.entries.first()) }
    var expanded by remember { mutableStateOf(false) }
    // Only the selection survives recreation. Switching songs disposes the old audition;
    // neither choosing a menu item nor auditioning it changes the project's music bed.
    var preview by remember(song) { mutableStateOf(false) }
    var playing by remember(song, preview) { mutableStateOf(false) }
    var error by remember(song) { mutableStateOf<String?>(null) }
    if (preview) {
        val audition = remember(context, song) { song.track(context).copy(volume = 0.7f, loop = false) }
        MusicAudition(audition, onStopped = { preview = false },
            onError = { error = it }, onPlayingChanged = { playing = it })
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Music library") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("PocketCut Originals · Included offline", style = MaterialTheme.typography.titleSmall)
            Text("Use these tracks in personal or commercial videos. No royalties or credit required.",
                style = MaterialTheme.typography.bodySmall)
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                OutlinedTextField(value = song.title, onValueChange = {}, readOnly = true, singleLine = true,
                    label = { Text("Track") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable).testTag("sample-selector"))
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    SampleMusic.entries.forEach { option ->
                        DropdownMenuItem(text = {
                            Column {
                                Text(option.title)
                                Text(option.style, style = MaterialTheme.typography.bodySmall)
                            }
                        },
                            modifier = Modifier.testTag("select-${option.slug}").semantics { selected = option == song },
                            onClick = { song = option; expanded = false })
                    }
                }
            }
            val duration = String.format(Locale.ROOT, "%d:%02d", song.seconds / 60, song.seconds % 60)
            Text(if (playing) "Playing preview · $duration" else "$duration · ${song.style}",
                style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(modifier = Modifier.testTag("preview-${song.slug}"), onClick = { error = null; preview = !preview }) {
                    Text(if (preview) "Stop" else "Preview")
                }
                Button(modifier = Modifier.testTag("use-${song.slug}"), onClick = { onUse(song) }) {
                    Text(if (replacing) "Replace track" else "Use track")
                }
            }
        }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = onPickFile) { Text("Choose audio file…") } })
}
