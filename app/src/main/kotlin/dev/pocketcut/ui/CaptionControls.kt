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

private data class CueDraft(val cue: CaptionCue, val adding: Boolean = false)

/** Prefer free space in the current trim; source cues outside it are editable too. */
private fun firstFreeSpan(cues: List<CaptionCue>, start: Long, end: Long): Pair<Long, Long>? {
    var free = start
    for (cue in cues) {
        if (cue.startMs >= end) break
        if (cue.startMs > free) return free to minOf(cue.startMs, free + 2_000)
        free = maxOf(free, cue.endMs)
        if (free >= end) return null
    }
    return if (free < end) free to minOf(end, free + 2_000) else null
}

@Composable
internal fun CaptionControls(clip: VideoClip, enabled: Boolean, vm: EditorViewModel) {
    var confirmRegenerate by remember(clip.id) { mutableStateOf(false) }
    var editing by remember(clip) { mutableStateOf<CueDraft?>(null) }
    var confirmClear by remember(clip) { mutableStateOf(false) }
    val freeSpan = remember(clip) { firstFreeSpan(clip.captions, clip.trimStartMs, clip.trimEndMs)
        ?: firstFreeSpan(clip.captions, 0, clip.sourceDurationMs) }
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
    SubtitleFileControls(clip, enabled, vm)
    Text("Manual timed subtitles", style = MaterialTheme.typography.titleMedium)
    Text("Enter original-source seconds, with up to 3 decimal places (milliseconds). Start is inclusive; end is exclusive.", style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = {
        freeSpan?.let { (start, end) -> editing = CueDraft(CaptionCue(startMs = start, endMs = end, text = ""), adding = true) }
    }, enabled = enabled && freeSpan != null && clip.captions.size < MAX_CAPTIONS_PER_CLIP) { Text("Add timed subtitle") }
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
            OutlinedCard(onClick = { editing = CueDraft(cue) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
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
        TextButton(onClick = { confirmClear = true }, enabled = enabled) { Text("Remove all subtitles…") }
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Remove all subtitles?") },
        text = { Text("Remove all ${clip.captions.size} stored cues from this clip, including cues outside the trim. Undo restores them.") },
        confirmButton = { TextButton(enabled = enabled, onClick = { confirmClear = false; vm.updateClip { it.copy(captions = emptyList()) } }) { Text("Remove subtitles") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
    if (confirmRegenerate) AlertDialog(
        onDismissRequest = { confirmRegenerate = false }, title = { Text("Replace this clip's subtitles?") },
        text = { Text("A successful transcription replaces this clip's existing subtitle text and timings, including manual corrections. Undo restores them. Cancellation, failure or no speech leaves them unchanged.") },
        confirmButton = { TextButton(onClick = { confirmRegenerate = false; vm.generateCaptions() }) { Text("Generate and replace") } },
        dismissButton = { TextButton(onClick = { confirmRegenerate = false }) { Text("Cancel") } },
    )
    editing?.let { draft ->
        CaptionEditDialog(draft.cue, clip, enabled,
            onDismiss = { editing = null },
            onApply = { replacement ->
                vm.updateClip { current ->
                    require(current === clip) { "Clip changed. Edit the subtitle again." }
                    val cues = if (draft.adding) current.captions + replacement else current.captions.map { if (it.id == replacement.id) replacement else it }
                    current.copy(captions = cues.sortedBy { it.startMs }, captionsEnabled = current.captions.isEmpty() || current.captionsEnabled)
                }
                editing = null
            },
            onDelete = if (draft.adding) null else ({ vm.updateClip { it.copy(captions = it.captions.filterNot { c -> c.id == draft.cue.id }) }; editing = null }),
        )
    }
}

@Composable
private fun CaptionEditDialog(cue: CaptionCue, clip: VideoClip, enabled: Boolean, onDismiss: () -> Unit, onApply: (CaptionCue) -> Unit, onDelete: (() -> Unit)?) {
    var text by remember(cue.id) { mutableStateOf(cue.text) }
    var start by remember(cue.id) { mutableStateOf(TimeInput.seconds(cue.startMs)) }
    var end by remember(cue.id) { mutableStateOf(TimeInput.seconds(cue.endMs)) }
    val startMs = TimeInput.parseSeconds(start)
    val endMs = TimeInput.parseSeconds(end)
    val valid = text.isNotBlank() && text.length <= 160 && startMs != null && endMs != null && endMs > startMs && endMs <= clip.sourceDurationMs &&
        clip.captions.filterNot { it.id == cue.id }.none { startMs < it.endMs && endMs > it.startMs }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (onDelete == null) "Add timed subtitle" else "Edit subtitle") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it.take(160) }, label = { Text("Text · up to 160 characters") }, enabled = enabled)
            OutlinedTextField(start, { start = it }, label = { Text("Source start (seconds)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), enabled = enabled)
            OutlinedTextField(end, { end = it }, label = { Text("Source end (seconds)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), enabled = enabled)
            if (!valid) Text("Use nonempty text and a valid range inside the source, without overlapping another subtitle.", color = MaterialTheme.colorScheme.error)
            if (onDelete != null) TextButton(onClick = onDelete, enabled = enabled) { Text("Delete this subtitle") }
        }
    }, confirmButton = { TextButton(onClick = { onApply(cue.copy(text = text.trim(), startMs = requireNotNull(startMs), endMs = requireNotNull(endMs))) }, enabled = enabled && valid) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
