package dev.pocketcut.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pocketcut.EditorViewModel
import dev.pocketcut.core.*

@Composable
internal fun CaptionControls(clip: VideoClip, enabled: Boolean, vm: EditorViewModel) {
    var confirmRegenerate by remember(clip.id) { mutableStateOf(false) }
    var editing by remember(clip.id) { mutableStateOf<CaptionCue?>(null) }
    var page by remember(clip.id) { mutableIntStateOf(0) }
    Text("Auto subtitles · English · offline", style = MaterialTheme.typography.titleMedium)
    Text("Extract speech from this clip's original audio, within the current trim. Music, mute and speed edits do not affect recognition. No audio is uploaded.", style = MaterialTheme.typography.bodySmall)
    Text("First use unpacks a bundled model (~71 MB). Keep the app open; recognition uses CPU and several hundred MB of memory. Maximum: 10 minutes per run.", style = MaterialTheme.typography.bodySmall)
    Button(onClick = { if (clip.captions.isNotEmpty()) confirmRegenerate = true else vm.generateCaptions() },
        enabled = enabled && clip.sourceSpanMs <= MAX_TRANSCRIPTION_MS) {
        Text(if (clip.captions.isEmpty()) "Generate subtitles from voice" else "Regenerate subtitles")
    }
    if (clip.sourceSpanMs > MAX_TRANSCRIPTION_MS) Text("Trim this clip to 10 minutes or less to generate subtitles.", color = MaterialTheme.colorScheme.error)
    Text("Automatic text can be wrong, especially with music, accents or noise. Review before sharing. Other languages and automatic punctuation are not included yet.", style = MaterialTheme.typography.bodySmall)
    if (clip.captions.isNotEmpty()) {
        FilterChip(selected = clip.captionsEnabled, onClick = { vm.updateClip { it.copy(captionsEnabled = !it.captionsEnabled) } }, enabled = enabled, label = { Text("Show subtitles in video") })
        CommitSlider("Subtitle size", clip.captionStyle.fontSize, 16f..64f, enabled) { size -> vm.updateClip { it.copy(captionStyle = it.captionStyle.copy(fontSize = size)) } }
        ChoiceRow(listOf(-0.85f, 0f, 0.65f), clip.captionStyle.verticalPosition, enabled, {
            when (it) { -0.85f -> "Bottom"; 0f -> "Middle"; else -> "Top" }
        }) { position -> vm.updateClip { it.copy(captionStyle = it.captionStyle.copy(verticalPosition = position)) } }
        val visible = clip.captions.count { it.endMs > clip.trimStartMs && it.startMs < clip.trimEndMs }
        Text("$visible visible in this trim · ${clip.captions.size} stored. Times below are original-source seconds.", style = MaterialTheme.typography.labelMedium)
        if (clip.effects.any { it.type == "caption" }) Text("Static Text may overlap subtitles. Change subtitle position or remove the static text.", style = MaterialTheme.typography.bodySmall)
        val pages = (clip.captions.size + 7) / 8
        val currentPage = page.coerceAtMost(pages - 1)
        clip.captions.drop(currentPage * 8).take(8).forEach { cue ->
            OutlinedCard(onClick = { editing = cue }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${TimeInput.seconds(cue.startMs)} → ${TimeInput.seconds(cue.endMs)} s", style = MaterialTheme.typography.labelSmall)
                    Text(cue.text)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { page = currentPage - 1 }, enabled = currentPage > 0) { Text("Previous") }
            Text("${currentPage + 1} / $pages", modifier = Modifier.padding(top = 12.dp))
            TextButton(onClick = { page = currentPage + 1 }, enabled = currentPage < pages - 1) { Text("Next") }
        }
        TextButton(onClick = { vm.updateClip { it.copy(captions = emptyList()) } }, enabled = enabled) { Text("Remove all subtitles (undo available)") }
    }
    if (confirmRegenerate) AlertDialog(
        onDismissRequest = { confirmRegenerate = false }, title = { Text("Replace this clip's subtitles?") },
        text = { Text("A successful transcription replaces this clip's existing subtitle text and timings, including manual corrections. Undo restores them. Cancellation, failure or no speech leaves them unchanged.") },
        confirmButton = { TextButton(onClick = { confirmRegenerate = false; vm.generateCaptions() }) { Text("Generate and replace") } },
        dismissButton = { TextButton(onClick = { confirmRegenerate = false }) { Text("Cancel") } },
    )
    editing?.let { cue ->
        CaptionEditDialog(cue, clip, enabled,
            onDismiss = { editing = null },
            onApply = { replacement -> vm.updateClip { it.copy(captions = it.captions.map { c -> if (c.id == cue.id) replacement else c }.sortedBy { it.startMs }) }; editing = null },
            onDelete = { vm.updateClip { it.copy(captions = it.captions.filterNot { c -> c.id == cue.id }) }; editing = null },
        )
    }
}

@Composable
private fun CaptionEditDialog(cue: CaptionCue, clip: VideoClip, enabled: Boolean, onDismiss: () -> Unit, onApply: (CaptionCue) -> Unit, onDelete: () -> Unit) {
    var text by remember(cue.id) { mutableStateOf(cue.text) }
    var start by remember(cue.id) { mutableStateOf(TimeInput.seconds(cue.startMs)) }
    var end by remember(cue.id) { mutableStateOf(TimeInput.seconds(cue.endMs)) }
    val startMs = TimeInput.parseSeconds(start)
    val endMs = TimeInput.parseSeconds(end)
    val valid = text.isNotBlank() && text.length <= 160 && startMs != null && endMs != null && endMs > startMs && endMs <= clip.sourceDurationMs &&
        clip.captions.filterNot { it.id == cue.id }.none { startMs < it.endMs && endMs > it.startMs }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Edit subtitle") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it.take(160) }, label = { Text("Text · up to 160 characters") }, enabled = enabled)
            OutlinedTextField(start, { start = it }, label = { Text("Source start (seconds)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), enabled = enabled)
            OutlinedTextField(end, { end = it }, label = { Text("Source end (seconds)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), enabled = enabled)
            if (!valid) Text("Use nonempty text and a valid range inside the source, without overlapping another subtitle.", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onDelete, enabled = enabled) { Text("Delete this subtitle") }
        }
    }, confirmButton = { TextButton(onClick = { onApply(cue.copy(text = text.trim(), startMs = requireNotNull(startMs), endMs = requireNotNull(endMs))) }, enabled = enabled && valid) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
