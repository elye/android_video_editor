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
                    OutlinedTextField(name, { if (it.length <= 100) name = it }, label = { Text("New project name") },
                        placeholder = { Text(DEFAULT_PROJECT_NAME) }, singleLine = true, isError = !anotherName,
                        modifier = Modifier.fillMaxWidth().testTag("save-as-name"))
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
