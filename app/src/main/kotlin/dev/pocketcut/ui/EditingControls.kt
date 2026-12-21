package dev.pocketcut.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pocketcut.EditorViewModel
import dev.pocketcut.core.*
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeRangeEditor(
    startMs: Long, endMs: Long, durationMs: Long, enabled: Boolean,
    applyLabel: String, onApply: (Long, Long) -> Unit, onDelete: ((Long, Long) -> Unit)? = null, tagPrefix: String? = null,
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
            enabled = enabled, isError = !valid, modifier = Modifier.weight(1f).then(if (tagPrefix == null) Modifier else Modifier.testTag("$tagPrefix-start")))
        OutlinedTextField(endText, { endText = it }, label = { Text("Source end (s)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
            enabled = enabled, isError = !valid, modifier = Modifier.weight(1f).then(if (tagPrefix == null) Modifier else Modifier.testTag("$tagPrefix-end")))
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
        val effective = if (spec.kind == TransitionKind.CROSS_DISSOLVE)
            minOf(spec.durationMs.toDouble(), clip.outputDurationExactMs / 2, project.clips[index + 1].outputDurationExactMs / 2)
        else minOf(spec.durationMs.toDouble(), clip.outputDurationExactMs, project.clips[index + 1].outputDurationExactMs)
        Text("Effective duration: ${TimeInput.seconds(effective.roundToLong())} s. Short clips automatically shorten the fade.", style = MaterialTheme.typography.bodySmall)
    }
    OutlinedButton(onClick = { vm.change { p -> p.copy(clips = p.clips.mapIndexed { i, c -> c.copy(transitionToNext = if (i < p.clips.lastIndex) spec else TransitionSpec()) }) } }, enabled = enabled) {
        Text("Apply to every cut")
    }
    Text(if (spec.kind == TransitionKind.CROSS_DISSOLVE)
        "Cross dissolves overlap the two moving clips and shorten the film. Later clips start earlier; music keeps its project-time placement."
    else "Colour fades keep film length unchanged and original audio keeps its cut. Choose Cross dissolve to blend adjacent clips.", style = MaterialTheme.typography.bodySmall)
}
