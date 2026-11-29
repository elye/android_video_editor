package dev.pocketcut

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pocketcut.core.*
import dev.pocketcut.data.*
import dev.pocketcut.media.ExportEngine
import dev.pocketcut.speech.LocalCaptionTranscriber
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class EditorState(
    val project: Project,
    val selectedId: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val dirty: Boolean = false,
    val busy: Boolean = false,
    val exporting: Boolean = false,
    val captioning: Boolean = false,
    val captionProgress: Int? = null,
    val captionStage: String = "",
    val progress: Int? = null,
    val exportStage: String = "",
    val exportedUri: Uri? = null,
    val message: String? = null,
    val savedProjects: List<SavedProject> = emptyList(),
) {
    val selected: VideoClip? get() = project.clips.find { it.id == selectedId }
    val locked: Boolean get() = busy || exporting || captioning
}

class EditorViewModel(application: Application) : AndroidViewModel(application) {
    private val history = ProjectHistory(Project(matchFirstVideo = true))
    private var savedSnapshot = history.current
    private val repository = ProjectRepository(application)
    private val media = MediaRepository(application)
    private val exporter = ExportEngine(application)
    private val transcriber = LocalCaptionTranscriber(application)
    private val mutableState = MutableStateFlow(EditorState(history.current))
    val state = mutableState.asStateFlow()
    private var exportJob: Job? = null
    private var captionJob: Job? = null

    private fun refresh() = mutableState.update {
        it.copy(project = history.current,
            selectedId = it.selectedId?.takeIf { id -> history.current.clips.any { clip -> clip.id == id } }
                ?: history.current.clips.firstOrNull()?.id,
            canUndo = history.canUndo, canRedo = history.canRedo, dirty = history.current != savedSnapshot)
    }
    fun message(value: String) { mutableState.update { it.copy(message = value) } }
    fun consumeMessage() { mutableState.update { it.copy(message = null) } }
    fun select(id: String) { if (!state.value.locked) mutableState.update { it.copy(selectedId = id) } }
    fun change(edit: (Project) -> Project) {
        if (state.value.locked) return
        try { history.apply(edit(history.current)); refresh() }
        catch (e: Exception) { message(e.message ?: "This edit could not be applied") }
    }
    /** Apply exactly one undo entry. Never use a stale strip's selection after an import or project change. */
    fun editSegment(snapshot: Project, selectedId: String, filmMs: Long, action: SegmentAction, toIndex: Int): Long? {
        if (state.value.locked || history.current !== snapshot) return null
        return try {
            val result = SegmentEditor(snapshot, selectedId, filmMs).apply(action, toIndex)
            history.apply(result.project)
            mutableState.update { it.copy(selectedId = result.selectedId) }; refresh()
            result.positionMs
        } catch (e: IllegalArgumentException) { message(e.message ?: "Cannot edit this segment"); null }
    }

    fun updateClip(edit: (VideoClip) -> VideoClip) {
        val id = state.value.selectedId ?: return
        change { Timeline.update(it, id, edit) }
    }
    fun undo() { if (!state.value.locked) { history.undo(); refresh() } }
    fun redo() { if (!state.value.locked) { history.redo(); refresh() } }
    fun newProject() {
        if (state.value.locked) return
        history.reset(Project(matchFirstVideo = true)); savedSnapshot = history.current
        mutableState.update { EditorState(history.current, savedProjects = it.savedProjects) }
    }

    private fun withBusy(block: suspend () -> Unit) {
        if (state.value.locked) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message(e.message ?: "Operation failed") }
            finally { mutableState.update { it.copy(busy = false) } }
        }
    }

    fun importVideos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        withBusy {
            require(history.current.clips.size + uris.size <= 200) { "This version supports at most 200 clips" }
            val imported = mutableListOf<ImportedVideo>()
            val failures = mutableListOf<String>()
            for (uri in uris) {
                try {
                    val video = media.video(uri)
                    Project(clips = listOf(video.clip)).validate()
                    imported.add(video)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { failures.add(e.message ?: "Unsupported video") }
            }
            if (imported.isNotEmpty()) {
                history.apply(history.current.appendVideos(imported.map { it.clip }, imported.first().canvas))
                mutableState.update { it.copy(selectedId = imported.first().clip.id) }
                refresh()
            }
            message(if (failures.isEmpty()) "Added ${imported.size} video(s)" else "Added ${imported.size}; ${failures.size} failed: ${failures.first()}")
        }
    }
    fun importMusic(uri: Uri) = withBusy {
        val music = media.music(uri)
        history.apply(history.current.copy(music = music)); refresh()
    }
    fun save() = withBusy {
        val snapshot = history.current
        repository.save(snapshot)
        savedSnapshot = snapshot
        refresh()
        message("Project saved on this device")
    }
    fun listProjects() = withBusy {
        val listing = repository.list()
        mutableState.update { it.copy(savedProjects = listing.projects) }
        if (listing.unreadableCount > 0) message("${listing.unreadableCount} unreadable or newer project(s) were left untouched")
    }
    fun load(id: String) = withBusy {
        val project = media.resolveLegacyMusic(repository.load(id))
        media.verifyAccess(project.clips.map { it.uri } + listOfNotNull(project.music?.uri))
        history.reset(project); savedSnapshot = project
        mutableState.update { it.copy(selectedId = project.clips.firstOrNull()?.id, exportedUri = null) }
        refresh()
    }
    fun export() {
        if (state.value.locked || history.current.clips.isEmpty()) return
        val snapshot = history.current
        mutableState.update { it.copy(exporting = true, progress = null, exportStage = "Checking source files", exportedUri = null) }
        exportJob = viewModelScope.launch {
            try {
                media.verifyAccess(snapshot.clips.map { it.uri } + listOfNotNull(snapshot.music?.uri))
                val uri = exporter.export(media.resolveLegacyMusic(snapshot)) { progress, stage ->
                    mutableState.update { it.copy(progress = progress, exportStage = stage) }
                }
                mutableState.update { it.copy(exportedUri = uri) }
                message("MP4 saved to Movies/PocketCut")
            } catch (e: CancellationException) {
                message("Export cancelled")
                throw e
            } catch (e: IllegalArgumentException) {
                message("Export needs attention: ${e.message}")
            } catch (e: Exception) {
                message("Export failed: ${e.message ?: "unsupported media or device codec"}. Try 720p or another source file.")
            } finally {
                mutableState.update { it.copy(exporting = false, progress = null, exportStage = "") }
            }
        }
    }
    fun cancelExport() { exportJob?.cancel() }

    fun generateCaptions() {
        if (state.value.locked) return
        val clip = state.value.selected ?: return
        mutableState.update { it.copy(captioning = true, captionProgress = null, captionStage = "Checking source audio") }
        captionJob = viewModelScope.launch {
            try {
                media.verifyAccess(listOf(clip.uri))
                val cues = transcriber.transcribe(clip) { progress, stage ->
                    mutableState.update { it.copy(captionProgress = progress, captionStage = stage) }
                }
                ensureActive()
                if (cues.isEmpty()) {
                    message("No speech detected. Existing subtitles were left unchanged.")
                } else {
                    history.apply(Timeline.update(history.current, clip.id) { it.copy(captions = cues, captionsEnabled = true) })
                    refresh()
                    message("Generated ${cues.size} English subtitles locally. Review the text, then save your project.")
                }
            } catch (e: CancellationException) {
                message("Transcription cancelled; existing subtitles were left unchanged")
                throw e
            } catch (e: Exception) {
                message("Could not generate subtitles: ${e.message ?: "unsupported audio"}. Existing subtitles were left unchanged.")
            } finally {
                mutableState.update { it.copy(captioning = false, captionProgress = null, captionStage = "") }
            }
        }
    }
    fun cancelCaptions() { captionJob?.cancel() }
}
