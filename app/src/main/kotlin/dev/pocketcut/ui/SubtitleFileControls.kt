package dev.pocketcut.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import dev.pocketcut.EditorState
import dev.pocketcut.EditorViewModel
import dev.pocketcut.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** An in-flight result belongs to this editor snapshot, not merely to reusable persisted IDs. */
internal class SubtitleFileTarget(val project: Project, val clip: VideoClip) {
    fun isCurrent(state: EditorState) = !state.locked && state.project === project && state.selected === clip

    fun replace(current: Project, cues: List<CaptionCue>): Project {
        require(current === project) { "Project changed. Choose the SRT file again." }
        return Timeline.update(current, clip.id) { it.copy(captions = cues, captionsEnabled = true) }
    }
}

private sealed class Transfer(val target: SubtitleFileTarget) {
    class PickImport(t: SubtitleFileTarget) : Transfer(t)
    class Read(t: SubtitleFileTarget, val uri: Uri) : Transfer(t)
    class Review(t: SubtitleFileTarget, val cues: List<CaptionCue>) : Transfer(t)
    class Prepare(t: SubtitleFileTarget) : Transfer(t)
    class PickExport(t: SubtitleFileTarget, val bytes: ByteArray) : Transfer(t)
    class Write(t: SubtitleFileTarget, val bytes: ByteArray, val uri: Uri) : Transfer(t)
}

@Composable
internal fun SubtitleFileControls(clip: VideoClip, enabled: Boolean, vm: EditorViewModel) {
    val resolver = LocalContext.current.contentResolver
    // Deliberately not saveable: leaving this clip/panel, rotation or process death abandons the request.
    var task by remember(vm, clip.id) { mutableStateOf<Transfer?>(null) }
    fun current(target: SubtitleFileTarget): Boolean {
        if (target.isCurrent(vm.state.value)) return true
        vm.message("The selected clip or project changed. Start the subtitle operation again.")
        return false
    }
    fun start(newTask: Transfer) {
        if (task == null && current(newTask.target)) task = newTask
    }
    val opener = rememberLauncherForActivityResult(SubtitleFileDocuments.Open) { uri ->
        val pending = task as? Transfer.PickImport ?: return@rememberLauncherForActivityResult
        task = if (uri != null && current(pending.target)) Transfer.Read(pending.target, uri) else null
    }
    val creator = rememberLauncherForActivityResult(SubtitleFileDocuments.Create) { uri ->
        val pending = task as? Transfer.PickExport ?: return@rememberLauncherForActivityResult
        task = if (uri != null && current(pending.target)) Transfer.Write(pending.target, pending.bytes, uri) else null
    }

    val active = task
    LaunchedEffect(active) {
        if (active == null || active is Transfer.Review) return@LaunchedEffect
        try {
            if (!current(active.target)) { task = null; return@LaunchedEffect }
            when (active) {
                // SRT files have inconsistent provider MIME types. Detect the format from bounded UTF-8 content.
                is Transfer.PickImport -> opener.launch(arrayOf("*/*"))
                is Transfer.Read -> {
                    val cues = withContext(Dispatchers.IO) { SubtitleFileDocuments.read(resolver, active.uri, active.target.clip.sourceDurationMs) }
                    ensureActive()
                    if (task === active) task = if (current(active.target)) Transfer.Review(active.target, cues) else null
                }
                is Transfer.Prepare -> {
                    val bytes = withContext(Dispatchers.Default) { SubtitleFileCodec.write(active.target.clip) }
                    if (task === active) task = if (current(active.target)) Transfer.PickExport(active.target, bytes) else null
                }
                is Transfer.PickExport -> creator.launch("PocketCut-subtitles.srt")
                is Transfer.Write -> {
                    withContext(Dispatchers.IO) { SubtitleFileDocuments.writeNew(resolver, active.uri, active.target.project, active.bytes) }
                    if (task === active) { task = null; vm.message("Saved ${active.target.clip.captions.size} subtitles to the chosen SRT file") }
                }
                is Transfer.Review -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (task === active) {
                task = null
                vm.message("SRT operation failed: ${e.message ?: "could not access the document"}")
            }
        }
    }

    Text("Local SRT files · selected clip", style = MaterialTheme.typography.titleMedium)
    Text("SRT times are measured from the start of the original source (HH:MM:SS,mmm), not the trim or film. Export includes all stored cues, even hidden ones. Use numbered UTF-8 SRT: up to 256 KiB and $MAX_CAPTIONS_PER_CLIP cues.", style = MaterialTheme.typography.bodySmall)
    Column {
        OutlinedButton(onClick = { start(Transfer.PickImport(SubtitleFileTarget(vm.state.value.project, clip))) }, enabled = enabled && active == null) { Text("Import SRT…") }
        OutlinedButton(onClick = { start(Transfer.Prepare(SubtitleFileTarget(vm.state.value.project, clip))) }, enabled = enabled && active == null && clip.captions.isNotEmpty()) { Text("Export new SRT…") }
    }
    if (active is Transfer.Read) TextButton(onClick = { task = null }) { Text("Cancel SRT import") }
    if (active is Transfer.Write) Text("Writing subtitle file…")
    if (active is Transfer.Review) {
        val old = active.target.clip.captions.size
        AlertDialog(onDismissRequest = { task = null }, title = { Text(if (old == 0) "Import subtitles?" else "Replace $old subtitles?") },
            text = { Text("Import ${active.cues.size} source-timed subtitles into “${active.target.clip.name}” and show them in the video." +
                if (old == 0) "" else " This replaces all stored cues, including manual edits and cues outside the trim. Undo restores them.") },
            confirmButton = { TextButton(enabled = enabled, onClick = {
                if (task === active && current(active.target)) {
                    // No suspension between validating selection and committing a single undoable edit on main.
                    vm.change { active.target.replace(it, active.cues) }
                    if (vm.state.value.selected?.captions === active.cues) vm.message("Imported ${active.cues.size} subtitles")
                }
                task = null
            }) { Text(if (old == 0) "Import" else "Replace subtitles") } },
            dismissButton = { TextButton(onClick = { task = null }) { Text("Cancel") } },
        )
    }
}
