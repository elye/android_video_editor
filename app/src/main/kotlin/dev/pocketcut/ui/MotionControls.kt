package dev.pocketcut.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pocketcut.EditorViewModel
import dev.pocketcut.core.MotionCurve
import dev.pocketcut.core.MotionKeyframe
import dev.pocketcut.core.MotionPreset
import dev.pocketcut.core.TimeInput
import dev.pocketcut.core.VideoClip
import kotlin.math.roundToInt

/** Inspector content; each finished edit is one ordinary undoable project change. */
@Composable
fun MotionControls(clip: VideoClip, enabled: Boolean, vm: EditorViewModel) {
    val motion = clip.motion
    Text(if (motion == null) "Motion is off. Choose a preset to animate this clip." else "Replace motion with a preset",
        style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MotionPreset.entries.forEach { preset ->
            OutlinedButton(onClick = { vm.updateClip { it.copy(motion = preset.on(it)) } }, enabled = enabled) { Text(preset.label) }
        }
    }
    if (motion == null) return
    var editStart by rememberSaveable(clip.id) { mutableStateOf(true) }
    ChoiceRow(MotionCurve.entries, motion.curve, enabled, { it.label }) { curve ->
        vm.updateClip { it.copy(motion = motion.copy(curve = curve)) }
    }
    Text("Edit keyframe", style = MaterialTheme.typography.labelLarge)
    ChoiceRow(listOf(true, false), editStart, enabled, { if (it) "Start" else "End" }) { editStart = it }
    key(clip.id, editStart) {
        val frame = if (editStart) motion.start else motion.end
        fun save(value: MotionKeyframe) {
            vm.updateClip { it.copy(motion = if (editStart) motion.copy(start = value) else motion.copy(end = value)) }
        }
        var seconds by remember(frame.sourceMs) { mutableStateOf(TimeInput.seconds(frame.sourceMs)) }
        val ms = TimeInput.parseSeconds(seconds)
        val valid = ms != null && ms <= clip.sourceDurationMs && (if (editStart) ms < motion.end.sourceMs else ms > motion.start.sourceMs)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(seconds, { seconds = it }, label = { Text("Source time (s)") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                enabled = enabled, isError = !valid, modifier = Modifier.weight(1f))
            TextButton(onClick = { save(frame.copy(sourceMs = requireNotNull(ms))) }, enabled = enabled && valid && ms != frame.sourceMs) { Text("Set time") }
        }
        if (!valid) Text("Use ordered start and end times inside the source.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        CommitSlider("Zoom", frame.zoom, 1f..3f, enabled, { "${(it * 100).roundToInt()}%" }) { save(frame.copy(zoom = it)) }
        if (frame.zoom > 1f) {
            val percent: (Float) -> String = { "${(it * 100).roundToInt()}%" }
            CommitSlider("Focus · left to right", frame.focusX, -1f..1f, enabled, percent) { save(frame.copy(focusX = it)) }
            CommitSlider("Focus · top to bottom", frame.focusY, -1f..1f, enabled, percent) { save(frame.copy(focusY = it)) }
        }
    }
    Text("Motion holds outside its keyframes. Trims and splits keep their original source times; choosing a preset spans the current trim.", style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { vm.updateClip { it.copy(motion = null) } }, enabled = enabled) { Text("Remove motion") }
}
