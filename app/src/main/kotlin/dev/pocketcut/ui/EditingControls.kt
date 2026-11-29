package dev.pocketcut.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pocketcut.EditorViewModel
import dev.pocketcut.core.*
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeRangeEditor(
    startMs: Long, endMs: Long, durationMs: Long, enabled: Boolean,
    applyLabel: String, onApply: (Long, Long) -> Unit, onDelete: ((Long, Long) -> Unit)? = null,
) {
    var startText by remember(startMs, endMs, durationMs) { mutableStateOf(TimeInput.seconds(startMs)) }
    var endText by remember(startMs, endMs, durationMs) { mutableStateOf(TimeInput.seconds(endMs)) }
    val start = TimeInput.parseSeconds(startText)
    val end = TimeInput.parseSeconds(endText)
    val valid = start != null && end != null && start >= 0 && end <= durationMs && end - start >= MIN_CLIP_MS
    val sliderRange = (start ?: startMs).coerceIn(0, durationMs).toFloat()..
        (end ?: endMs).coerceIn(0, durationMs).toFloat()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(startText, { startText = it }, label = { Text("Source start (s)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
            enabled = enabled, isError = !valid, modifier = Modifier.weight(1f))
        OutlinedTextField(endText, { endText = it }, label = { Text("Source end (s)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
            enabled = enabled, isError = !valid, modifier = Modifier.weight(1f))
    }
    RangeSlider(
        value = if (sliderRange.start <= sliderRange.endInclusive) sliderRange else startMs.toFloat()..endMs.toFloat(),
        onValueChange = { startText = TimeInput.seconds(it.start.roundToLong()); endText = TimeInput.seconds(it.endInclusive.roundToLong()) },
        valueRange = 0f..durationMs.toFloat(), enabled = enabled,
    )
    if (!valid) Text("Enter decimal seconds (up to 3 decimal places), keeping at least 0.1 seconds inside the source.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onApply(requireNotNull(start), requireNotNull(end)) }, enabled = enabled && valid) { Text(applyLabel) }
        onDelete?.let { delete ->
            OutlinedButton(onClick = { delete(requireNotNull(start), requireNotNull(end)) }, enabled = enabled && valid) { Text("Delete range") }
        }
    }
}

@Composable
internal fun CutControls(clip: VideoClip, playhead: Long?, enabled: Boolean, vm: EditorViewModel) {
    Text("Choose source times to keep or ripple-delete. The original file is never changed.", style = MaterialTheme.typography.bodySmall)
    key(clip.id) {
        TimeRangeEditor(clip.trimStartMs, clip.trimEndMs, clip.sourceDurationMs, enabled, "Keep range",
            onApply = { start, end -> vm.change { Timeline.trim(it, clip.id, start, end) } },
            onDelete = { start, end -> vm.change { Timeline.removeRange(it, clip.id, start, end) } })
    }
    FrameTrimControls(clip, playhead ?: 0L, enabled) { start, end ->
        vm.change { Timeline.trim(it, clip.id, start, end) }
    }
    if (playhead == null) Text("Pause the film inside this clip to split or trim at the playhead.", style = MaterialTheme.typography.bodySmall)
    val splitAt = clip.trimStartMs + (playhead ?: 0L)
    val canSplit = enabled && playhead != null && splitAt - clip.trimStartMs >= MIN_CLIP_MS && clip.trimEndMs - splitAt >= MIN_CLIP_MS
    Button(onClick = { vm.change { Timeline.split(it, clip.id, splitAt) } }, enabled = canSplit) {
        Text(if (playhead == null) "Split at playhead" else "Split at playhead · ${formatTime(playhead)}")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.change { Timeline.trim(it, clip.id, splitAt, clip.trimEndMs) } }, enabled = canSplit) { Text("Trim start here") }
        OutlinedButton(onClick = { vm.change { Timeline.trim(it, clip.id, clip.trimStartMs, splitAt) } }, enabled = canSplit) { Text("Trim end here") }
    }
}

@Composable
internal fun TransitionControls(project: Project, clip: VideoClip, enabled: Boolean, vm: EditorViewModel) {
    val index = project.clips.indexOfFirst { it.id == clip.id }
    if (index == project.clips.lastIndex) {
        Text("Add or select a following clip to create a transition. The last clip has no outgoing transition.")
        return
    }
    val spec = clip.transitionToNext
    Text("To ${project.clips[index + 1].name}", style = MaterialTheme.typography.labelLarge)
    ChoiceRow(TransitionKind.entries, spec.kind, enabled, { it.label }) { kind ->
        vm.updateClip { it.copy(transitionToNext = spec.copy(kind = kind)) }
    }
    if (spec.kind != TransitionKind.NONE) {
        CommitSlider("Total transition", spec.durationMs / 1_000f, 0.1f..3f, enabled, { "${TimeInput.seconds((it * 1_000).roundToLong())} s" }) { seconds ->
            vm.updateClip { it.copy(transitionToNext = spec.copy(durationMs = (seconds * 1_000).roundToLong())) }
        }
        val effective = minOf(spec.durationMs.toDouble(), clip.outputDurationExactMs, project.clips[index + 1].outputDurationExactMs)
        Text("Effective duration: ${TimeInput.seconds(effective.roundToLong())} s. Short clips automatically shorten the fade.", style = MaterialTheme.typography.bodySmall)
    }
    OutlinedButton(onClick = { vm.change { p -> p.copy(clips = p.clips.mapIndexed { i, c -> c.copy(transitionToNext = if (i < p.clips.lastIndex) spec else TransitionSpec()) }) } }, enabled = enabled) {
        Text("Apply to every cut")
    }
    Text("Visual fade through a solid colour, not an overlapping cross-dissolve. Film length is unchanged; original audio keeps its cut. The main player previews both sides of the transition.", style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun MusicControls(
    music: MusicTrack?, projectDurationMs: Long, enabled: Boolean, auditioning: Boolean,
    onAudition: (Boolean) -> Unit, onPick: () -> Unit, vm: EditorViewModel,
) {
    Section("Music & song volume") {
        if (music == null) Text("Add a local song, choose the part you want and mix it with the original video audio.", style = MaterialTheme.typography.bodySmall)
        else {
            Text(music.name, style = MaterialTheme.typography.titleSmall)
            CommitSlider("Song volume", music.volume, 0f..1f, enabled, { "${(it * 100).roundToLong()}%" }) { volume -> vm.change { it.copy(music = music.copy(volume = volume)) } }
            FilterChip(selected = music.volume == 0f, onClick = { vm.change { it.copy(music = music.copy(volume = if (music.volume == 0f) 0.35f else 0f)) } }, enabled = enabled, label = { Text("Mute song") })
            val duration = music.sourceDurationMs
            val trimEnd = music.trimEndMs
            if (duration != null && trimEnd != null) {
                key(music.uri) {
                    TimeRangeEditor(music.trimStartMs, trimEnd, duration, enabled, "Trim song", { start, end ->
                        vm.change { it.copy(music = music.copy(trimStartMs = start, trimEndMs = end)) }
                    })
                }
                var offset by remember(music.startAtMs, music.uri) { mutableStateOf(TimeInput.seconds(music.startAtMs)) }
                val offsetMs = TimeInput.parseSeconds(offset)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(offset, { offset = it }, label = { Text("Start in film (s)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                        enabled = enabled, isError = offsetMs == null || offsetMs > 86_400_000, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.change { it.copy(music = music.copy(startAtMs = requireNotNull(offsetMs))) } }, enabled = enabled && offsetMs != null && offsetMs <= 86_400_000) { Text("Set start") }
                }
                FilterChip(selected = music.loop, onClick = { vm.change { it.copy(music = music.copy(loop = !music.loop)) } }, enabled = enabled, label = { Text("Loop song to film end") })
                CommitSlider("Fade in", music.fadeInMs / 1_000f, 0f..10f, enabled, { "${TimeInput.seconds((it * 1_000).roundToLong())} s" }) { value ->
                    vm.change { it.copy(music = music.copy(fadeInMs = (value * 1_000).roundToLong())) }
                }
                CommitSlider("Fade out", music.fadeOutMs / 1_000f, 0f..10f, enabled, { "${TimeInput.seconds((it * 1_000).roundToLong())} s" }) { value ->
                    vm.change { it.copy(music = music.copy(fadeOutMs = (value * 1_000).roundToLong())) }
                }
                val plan = runCatching { MusicPlan.create(music, projectDurationMs) }
                plan.fold(onSuccess = {
                    Text(if (it.durationMs == 0L) "Music starts at or after the film end and will not be exported."
                        else "Music plays for ${formatTime(it.durationMs)}. Fades span the whole bed and shorten to fit short films.", style = MaterialTheme.typography.bodySmall)
                }, onFailure = { Text(it.message ?: "Adjust the music range", color = MaterialTheme.colorScheme.error) })
                OutlinedButton(onClick = { onAudition(!auditioning) }, enabled = enabled) { Text(if (auditioning) "Stop song audition" else "Audition song") }
                Text("Audition plays the trimmed song alone at this volume. Use the main player to hear it with the original audio, start time and fades.", style = MaterialTheme.typography.bodySmall)
            } else Text("Reopen this project or replace the music to read its duration.")
            TextButton(onClick = { onAudition(false); vm.change { it.copy(music = null) } }, enabled = enabled) { Text("Remove music") }
        }
        OutlinedButton(onClick = { onAudition(false); onPick() }, enabled = enabled) { Text(if (music == null) "+ Add music" else "Replace music") }
        Text("Lower both song and original-audio volumes to avoid clipping when mixed.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
