package dev.pocketcut.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pocketcut.core.*
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Drafts belong to the selected clip, not its URI (two clips may use the same source). */
@Composable
internal fun MusicClipInspector(tracks: List<MusicTrack>, track: MusicTrack, layout: Result<List<PlacedMusic>>, auditioning: Boolean,
    onAudition: (Boolean) -> Unit, onSelect: (String) -> Unit, onUpdate: (String, (MusicTrack) -> MusicTrack) -> Unit,
    onMove: (String, String, Boolean) -> Unit, onPick: (String?) -> Unit, onRemove: (String) -> Unit, onDismiss: () -> Unit) {
    val i = tracks.indexOfFirst { it.id == track.id }
    val previous = tracks.getOrNull(i - 1)
    val next = tracks.getOrNull(i + 1)
    val placement = layout.getOrNull()?.firstOrNull { it.track.id == track.id }
    val plan = placement?.plan
    var choosing by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Music clip ${i + 1} of ${tracks.size}") }, text = {
        key(track.id) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box {
                    OutlinedButton(onClick = { choosing = true }, modifier = Modifier.fillMaxWidth().testTag("music-clip-selector")) {
                        Text("${track.name} ▾", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(choosing, { choosing = false }, modifier = Modifier.heightIn(max = 300.dp)) {
                        tracks.forEachIndexed { index, t -> DropdownMenuItem(text = { Text("${index + 1} · ${t.name}") },
                            modifier = Modifier.testTag("select-music-${t.id}"), onClick = { choosing = false; onSelect(t.id) }) }
                    }
                }
                if (layout.isFailure) Text(layout.exceptionOrNull()?.message ?: "Check music timing", color = MaterialTheme.colorScheme.error)
                else if (plan == null || plan.durationMs == 0L) {
                    Text("Not heard in the film. Shorten earlier clips, move this one earlier, reduce its gap, or add footage.", color = MaterialTheme.colorScheme.error)
                    if (previous != null) TextButton(onClick = { onSelect(previous.id) }, modifier = Modifier.testTag("edit-previous-music")) {
                        Text("Edit previous clip: ${previous.name}")
                    }
                } else {
                    Text("In film: ${TimeInput.seconds(plan.startAtMs)}–${TimeInput.seconds(plan.startAtMs + plan.durationMs)} s",
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("music-film-range"))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(enabled = previous != null, onClick = { previous?.let { onMove(track.id, it.id, false) } },
                        modifier = Modifier.weight(1f).testTag("music-move-before")) { Text("Move earlier") }
                    OutlinedButton(enabled = next != null, onClick = { next?.let { onMove(track.id, it.id, true) } },
                        modifier = Modifier.weight(1f).testTag("music-move-after")) { Text("Move later") }
                }
                val sourceEnd = track.trimEndMs
                val sourceDuration = track.sourceDurationMs
                if (sourceDuration != null && sourceEnd != null) {
                    Text("Source trim", style = MaterialTheme.typography.titleSmall)
                    TimeRangeEditor(track.trimStartMs, sourceEnd, sourceDuration, true, "Trim song", onApply = { start, end ->
                        onUpdate(track.id) { it.copy(trimStartMs = start, trimEndMs = end) }
                    }, tagPrefix = "music-trim")
                } else Text("Reopen the project or replace this clip to read its source duration.")
                TimeSetting(if (previous == null) "Lead-in (s)" else "Gap after previous (s)", "music-gap", track.startAtMs, 86_400_000L) { gap ->
                    onUpdate(track.id) { it.copy(startAtMs = gap) }
                }
                if (next == null) FilterChip(selected = track.loop, onClick = { onUpdate(track.id) { it.copy(loop = !it.loop) } },
                    label = { Text("Loop last clip to film end") })
                else Text("This clip plays once. Only the last music clip can loop.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("Mix", style = MaterialTheme.typography.titleSmall)
                CommitSlider("Volume", track.volume, 0f..1f, true, { "${(it * 100).roundToInt()}%" }) { gain ->
                    onUpdate(track.id) { it.copy(volume = gain) }
                }
                FilterChip(selected = track.volume == 0f, onClick = { onUpdate(track.id) { it.copy(volume = if (it.volume == 0f) .35f else 0f) } },
                    label = { Text("Mute this clip") })
                MusicFadeSlider("Fade in", track.fadeInMs) { fade -> onUpdate(track.id) { it.copy(fadeInMs = fade) } }
                MusicFadeSlider("Fade out", track.fadeOutMs) { fade -> onUpdate(track.id) { it.copy(fadeOutMs = fade) } }
                if (placement != null && plan != null && plan.durationMs > 0) Text(
                    "Clip fades: ${TimeInput.seconds(placement.envelope.fadeInMs)} s in / ${TimeInput.seconds(placement.envelope.fadeOutMs)} s out. These also apply during a crossfade.",
                    style = MaterialTheme.typography.bodySmall)
                if (next != null) {
                    HorizontalDivider()
                    Text("Join to ${next.name}", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = track.crossfadeToNextMs == 0L, onClick = { onUpdate(track.id) { it.copy(crossfadeToNextMs = 0) } },
                            modifier = Modifier.testTag("music-join-cut"), label = { Text("Cut") })
                        FilterChip(selected = track.crossfadeToNextMs > 0L, onClick = {
                            if (track.crossfadeToNextMs == 0L) onUpdate(track.id) { it.copy(crossfadeToNextMs = 1_000L) }
                        }, modifier = Modifier.testTag("music-join-overlap"), label = { Text("Crossfade") })
                    }
                    if (track.crossfadeToNextMs > 0L) {
                        TimeSetting("Overlap (s)", "music-overlap", track.crossfadeToNextMs, 10_000L) { overlap ->
                            onUpdate(track.id) { it.copy(crossfadeToNextMs = overlap) }
                        }
                        if (next.startAtMs > 0L) Text("This join has a gap. Set the next clip’s gap to 0 to hear the overlap.",
                            color = MaterialTheme.colorScheme.error)
                        else placement?.let { Text("Both clips play for ${TimeInput.seconds(it.envelope.overlapOutMs)} s at this join. One fades out as the next fades in.", style = MaterialTheme.typography.bodySmall) }
                    }
                }
                OutlinedButton(onClick = { onAudition(!auditioning) }, enabled = sourceEnd != null) {
                    Text(if (auditioning) "Stop song audition" else "Audition this clip")
                }
                Text("Audition plays the trimmed source alone. Use the film player for the full mix. Lower volumes if the mix clips.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { onPick(track.id) }) { Text("Replace this clip…") }
                TextButton(onClick = { onRemove(track.id) }) { Text("Remove this clip", color = MaterialTheme.colorScheme.error) }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("close-music-inspector")) { Text("Done") } },
        dismissButton = { TextButton(onClick = { onPick(null) }) { Text("+ Add clip") } })
}

private val musicFadePresetsMs = listOf(2_500L, 5_000L, 7_500L)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MusicFadeSlider(label: String, durationMs: Long, onCommit: (Long) -> Unit) {
    Column {
        CommitSlider(label, durationMs / 1_000f, 0f..10f, enabled = true,
            formatValue = { "${TimeInput.seconds((it * 1_000).roundToLong())} s" }) { seconds ->
            onCommit((seconds * 1_000).roundToLong())
        }
        FlowRow(Modifier.semantics { contentDescription = "$label presets" }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            musicFadePresetsMs.forEach { ms ->
                FilterChip(selected = ms == durationMs, onClick = { if (ms != durationMs) onCommit(ms) },
                    label = { Text("${TimeInput.seconds(ms)} s") })
            }
        }
    }
}

@Composable
private fun TimeSetting(label: String, tag: String, value: Long, maxMs: Long, apply: (Long) -> Unit) {
    var draft by remember(value) { mutableStateOf(TimeInput.seconds(value)) }
    val ms = TimeInput.parseSeconds(draft)?.takeIf { it <= maxMs }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(draft, { draft = it }, modifier = Modifier.weight(1f).testTag(tag), label = { Text(label) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, isError = ms == null)
        TextButton(onClick = { ms?.let(apply) }, enabled = ms != null && ms != value, modifier = Modifier.testTag("apply-$tag")) { Text("Set") }
    }
    if (ms == null) Text("Enter 0–${TimeInput.seconds(maxMs)} seconds, up to 3 decimal places.", color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall)
}
