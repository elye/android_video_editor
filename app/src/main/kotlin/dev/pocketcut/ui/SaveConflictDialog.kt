package dev.pocketcut.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.pocketcut.core.DEFAULT_PROJECT_NAME
import dev.pocketcut.data.ProjectSaveResult

@Composable
internal fun ExistingProjectSaveDialog(options: ProjectSaveResult.Existing, onUpdate: () -> Unit,
    onRename: () -> Unit, onSaveAs: (String) -> Unit, onCancel: () -> Unit) {
    val savedName = options.row.name
    var copying by rememberSaveable(options.row.id) { mutableStateOf(false) }
    if (copying) {
        var name by rememberSaveable(options.row.id, options.suggestedName) { mutableStateOf(options.suggestedName) }
        val anotherName = !name.trim().equals(savedName.trim(), ignoreCase = true)
        AlertDialog(onDismissRequest = onCancel, title = { Text("Save As") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Choose a different name for the copy. “$savedName” will stay unchanged.")
                CopyNameField(name, anotherName) { name = it }
            }
        }, confirmButton = {
            Button(onClick = { onSaveAs(name) }, enabled = anotherName, modifier = Modifier.testTag("save-as-copy")) {
                Text("Save a copy")
            }
        }, dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("saved-action-cancel")) { Text("Cancel") }
        })
    } else {
        AlertDialog(onDismissRequest = onCancel, title = { Text("Saved project") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SavedAction("Rename", "Change only the saved name, without saving your current edits.",
                    "saved-action-rename", onRename)
                SavedAction("Save As", "Save your edits as a new project and switch to it. Keep the original unchanged.",
                    "saved-action-copy") { copying = true }
                SavedAction("Save changes", "Replace the saved edits in “$savedName” with your current edits. Keep its saved name.",
                    "saved-action-update", onUpdate)
            }
        }, confirmButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("saved-action-cancel")) { Text("Cancel") }
        })
    }
}

@Composable
private fun SavedAction(label: String, description: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag(tag), shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CopyNameField(name: String, anotherName: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(name, { if (it.length <= 100) onChange(it) }, label = { Text("New project name") },
        placeholder = { Text(DEFAULT_PROJECT_NAME) }, singleLine = true, isError = !anotherName,
        modifier = Modifier.fillMaxWidth().testTag("save-as-name"))
}

@Composable
internal fun SaveConflictDialog(conflict: ProjectSaveResult.Conflict, activeId: String,
    onOverwrite: () -> Unit, onSaveAs: (String) -> Unit, onCancel: () -> Unit) {
    var choseAnotherName by rememberSaveable(conflict.name) { mutableStateOf(false) }
    val renaming = choseAnotherName || conflict.existing == null
    var name by rememberSaveable(conflict.suggestedName) { mutableStateOf(conflict.suggestedName) }
    val anotherName = !name.trim().equals(conflict.name, ignoreCase = true)
    AlertDialog(onDismissRequest = onCancel, title = { Text(if (renaming) "Save a copy" else "Overwrite saved project?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (renaming) {
                    Text("“${conflict.name}” is already in use. Choose another name to keep the existing save.")
                    CopyNameField(name, anotherName) { name = it }
                } else {
                    val existing = requireNotNull(conflict.existing)
                    val target = if (existing.id == activeId) "the saved version of this project" else "another saved project"
                    Text("“${existing.name}” is $target. Overwrite replaces its saved edits. Use another name to keep both versions.")
                }
            }
        }, confirmButton = {
            if (renaming) Button(onClick = { onSaveAs(name) }, enabled = anotherName,
                modifier = Modifier.testTag("save-as-copy")) { Text("Save a copy") }
            else TextButton(onClick = { choseAnotherName = true }, modifier = Modifier.testTag("save-conflict-rename")) { Text("Use another name") }
        }, dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("save-conflict-cancel")) { Text("Cancel") }
            if (!renaming) TextButton(onClick = onOverwrite, modifier = Modifier.testTag("save-conflict-overwrite")) {
                Text("Overwrite", color = MaterialTheme.colorScheme.error)
            }
        })
}
