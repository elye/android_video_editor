package dev.pocketcut.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pocketcut.EditorViewModel
import dev.pocketcut.core.*

@Composable
internal fun PhotoDurationControls(clip: VideoClip, enabled: Boolean, vm: EditorViewModel) {
    var seconds by remember(clip.id, clip.outputDurationMs) { mutableStateOf(TimeInput.seconds(clip.outputDurationMs)) }
    val duration = TimeInput.parseSeconds(seconds)
    val valid = duration != null && duration in MIN_CLIP_MS..3_600_000L
    fun apply(ms: Long) { vm.change { Timeline.setPhotoDuration(it, clip.id, ms) } }
    Text("Give this moment time to breathe. Duration changes keep your animation stretched across the photo.", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(3_000L, 5_000L, 10_000L).forEach { ms ->
            FilterChip(selected = clip.outputDurationMs == ms, onClick = { apply(ms) }, enabled = enabled,
                label = { Text("${ms / 1_000} s") }, modifier = Modifier.testTag("photo-duration-$ms"))
        }
    }
    OutlinedTextField(seconds, { seconds = it }, label = { Text("Photo duration (seconds)") },
        supportingText = { Text("0.1–3600 seconds") }, singleLine = true, isError = !valid, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().testTag("photo-duration"))
    Button(onClick = { apply(requireNotNull(duration)) }, enabled = enabled && valid && duration != clip.outputDurationMs,
        modifier = Modifier.testTag("apply-photo-duration")) { Text("Set duration") }
    Text("Quick animation", style = MaterialTheme.typography.labelLarge)
    ChoiceRow(MotionPreset.entries, MotionPreset.entries.firstOrNull { it.on(clip) == clip.motion }, enabled, { it?.label.orEmpty() }) { preset ->
        if (preset != null) vm.updateClip { it.copy(motion = preset.on(it)) }
    }
    if (clip.motion != null) TextButton(onClick = { vm.updateClip { it.copy(motion = null) } }, enabled = enabled) { Text("Make still") }
    Text("Use Music to add a soundtrack. Photos have no original audio.", style = MaterialTheme.typography.bodySmall)
}
