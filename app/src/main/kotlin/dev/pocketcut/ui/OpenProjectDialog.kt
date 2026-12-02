package dev.pocketcut.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.pocketcut.SavedProjectRename
import dev.pocketcut.core.DEFAULT_PROJECT_NAME
import dev.pocketcut.data.SavedProject
import java.text.DateFormat
import java.util.Date

@Composable
internal fun OpenProjectDialog(projects: List<SavedProject>, loading: Boolean, enabled: Boolean, listState: LazyListState, notice: String?,
    onOpen: (String) -> Unit, onRename: (SavedProject) -> Unit, onDelete: (SavedProject) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Open project")
            if (notice != null) Text(notice, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }, text = {
        when {
            loading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Loading saved projects…")
            }
            projects.isEmpty() -> Text("No saved projects yet. Use Save to keep your edits.")
            else -> {
                val locale = LocalConfiguration.current.locales[0]
                val dateFormat = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale) }
                LazyColumn(state = listState,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).testTag("saved-project-list")
                        .projectScrollIndicator(listState, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(end = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(projects, key = { it.id }) { project ->
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.medium) {
                            Column(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().testTag("saved-project-${project.id}")
                                    .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Open ${project.name}") { onOpen(project.id) }
                                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(project.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val count = if (project.clips == 1) "1 clip" else "${project.clips} clips"
                                    Text("$count · Saved ${dateFormat.format(Date(project.modifiedAt))}",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                                    TextButton(onClick = { onRename(project) }, enabled = enabled, modifier = Modifier
                                        .testTag("rename-project-${project.id}").semantics { contentDescription = "Rename ${project.name}" }) { Text("Rename") }
                                    TextButton(onClick = { onDelete(project) }, enabled = enabled,
                                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), modifier = Modifier
                                            .testTag("delete-project-${project.id}").semantics { contentDescription = "Delete ${project.name}" }) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}

@Composable
internal fun DeleteProjectDialog(target: SavedProject, isActive: Boolean, busy: Boolean, error: String?,
    onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(onDismissRequest = { if (!busy) onCancel() }, title = { Text("Delete saved project?") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Permanently delete the local save of “${target.name}”? Your source files and exported videos will not be changed.")
            if (isActive) Text("Your current edits will stay open as an unsaved draft.")
            if (error != null) Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("delete-project-error"))
        }
    }, confirmButton = {
        if (error == null) Button(onClick = onConfirm, enabled = !busy, modifier = Modifier.testTag("delete-project-confirm"),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) {
            Text("Delete")
        }
    }, dismissButton = {
        TextButton(onClick = onCancel, enabled = !busy, modifier = Modifier.testTag("delete-project-cancel")) { Text("Cancel") }
    })
}

@Composable
internal fun RenameProjectDialog(draft: SavedProjectRename, enabled: Boolean, onChange: (String) -> Unit,
    onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(onDismissRequest = onCancel, title = { Text("Rename project") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Change the saved name of “${draft.target.name}”. This won’t save any edits open in the editor.")
            OutlinedTextField(draft.name, onValueChange = onChange, label = { Text("New project name") },
                placeholder = { Text(DEFAULT_PROJECT_NAME) }, singleLine = true, enabled = enabled, isError = draft.error != null,
                modifier = Modifier.fillMaxWidth().testTag("rename-project-name"))
            draft.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("rename-project-error")) }
        }
    }, confirmButton = {
        Button(onClick = onConfirm, enabled = enabled && draft.name.trim() != draft.target.name,
            modifier = Modifier.testTag("rename-project-confirm")) { Text("Rename") }
    }, dismissButton = {
        TextButton(onClick = onCancel, enabled = enabled, modifier = Modifier.testTag("rename-project-cancel")) { Text("Cancel") }
    })
}

/** Draw in the list's end gutter. Fractional indices account for partially visible rows of different heights. */
private fun Modifier.projectScrollIndicator(state: LazyListState, color: Color) = drawBehind {
    if (!state.canScrollBackward && !state.canScrollForward) return@drawBehind
    val layout = state.layoutInfo
    val first = layout.visibleItemsInfo.firstOrNull() ?: return@drawBehind
    val last = layout.visibleItemsInfo.last()
    val start = first.index + ((layout.viewportStartOffset - first.offset) / first.size.toFloat()).coerceIn(0f, 1f)
    val end = last.index + ((layout.viewportEndOffset - last.offset) / last.size.toFloat()).coerceIn(0f, 1f)
    val visible = end - start
    val thumb = (size.height * visible / layout.totalItemsCount).coerceIn(16.dp.toPx().coerceAtMost(size.height), size.height)
    val progress = (start / (layout.totalItemsCount - visible).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
    val width = 3.dp.toPx()
    val x = if (layoutDirection == LayoutDirection.Ltr) size.width - width else 0f
    val radius = CornerRadius(width / 2)
    drawRoundRect(color.copy(alpha = 0.18f), Offset(x, 0f), Size(width, size.height), radius)
    drawRoundRect(color, Offset(x, progress * (size.height - thumb)), Size(width, thumb), radius)
}
