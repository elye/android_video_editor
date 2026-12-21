package dev.pocketcut.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pocketcut.core.*
import kotlin.math.roundToLong

/** Own the draft in the dialog, not the clip selection or the off-screen inspector. */
@Composable
internal fun JoinTransitionDialog(index: Int, from: VideoClip, to: VideoClip, onDismiss: () -> Unit, onApply: (TransitionSpec) -> Unit) {
    var kind by rememberSaveable { mutableStateOf(from.transitionToNext.kind) }
    var durationMs by rememberSaveable { mutableLongStateOf(from.transitionToNext.durationMs) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit transition") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Clip ${index + 1}: ${from.name}")
                Text("Clip ${index + 2}: ${to.name}")
                Spacer(Modifier.height(8.dp))
                Column(Modifier.selectableGroup()) {
                    TransitionKind.entries.forEach { option ->
                        Row(Modifier.fillMaxWidth().selectable(selected = option == kind, role = Role.RadioButton,
                            onClick = { kind = option }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = option == kind, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(option.label)
                        }
                    }
                }
                if (kind != TransitionKind.NONE) {
                    Text("Duration: ${TimeInput.seconds(durationMs)} s")
                    Slider(value = durationMs / 1_000f, valueRange = 0.1f..3f, steps = 28,
                        onValueChange = { durationMs = (it * 1_000).roundToLong().coerceIn(100, 3_000) },
                        modifier = Modifier.semantics { contentDescription = "Transition duration in seconds" })
                    val effective = if (kind == TransitionKind.CROSS_DISSOLVE)
                        minOf(durationMs.toDouble(), from.outputDurationExactMs / 2, to.outputDurationExactMs / 2)
                    else minOf(durationMs.toDouble(), from.outputDurationExactMs, to.outputDurationExactMs)
                    if (effective < durationMs) Text("Shortened to ${TimeInput.seconds(effective.roundToLong())} s to fit these clips.")
                    Text(if (kind == TransitionKind.CROSS_DISSOLVE)
                        "Both clips play together for ${TimeInput.seconds(effective.roundToLong())} s. The film becomes shorter by this overlap."
                    else "Fades through a solid colour. Film length stays the same.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { Button(onClick = { onApply(TransitionSpec(kind, durationMs)) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
