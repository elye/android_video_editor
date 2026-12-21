package dev.pocketcut.ui

import android.app.Activity
import android.content.Intent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pocketcut.EditorViewModel
import dev.pocketcut.core.*
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: EditorViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var showProjects by rememberSaveable { mutableStateOf(false) }
    var pendingAction by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingOpenId by rememberSaveable { mutableStateOf<String?>(null) }
    var filmPosition by rememberSaveable(state.project.id) { mutableLongStateOf(0L) }
    val clock = remember(state.project.clips) { FilmClock(state.project.clips) }
    var inspectorTab by rememberSaveable { mutableIntStateOf(0) }
    var editingJoin by rememberSaveable(state.project.id) { mutableStateOf<Pair<String, String>?>(null) }
    val editorList = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showAddMedia by rememberSaveable { mutableStateOf(false) }
    var seekRequest by remember(state.project.id) { mutableStateOf<Long?>(null) }
    var expanded by rememberSaveable(state.project.id) { mutableStateOf(false) }
    val music = state.selectedMusic
    val musicLayout = remember(state.project.musicTracks, clock) {
        runCatching { MusicTimeline.create(state.project.musicTracks, state.project.durationMs) }
    }
    var editingMusic by rememberSaveable(state.project.id) { mutableStateOf(false) }
    var auditioning by remember(state.project.id, music?.id, music?.uri) { mutableStateOf(false) }
    fun revealTool(tab: Int) {
        inspectorTab = tab
        auditioning = false
        scope.launch { editorList.animateScrollToItem(1) }
    }
    LaunchedEffect(state.exporting, state.captioning) { if (state.exporting || state.captioning) auditioning = false }
    val musicPickerTarget = state.musicPicker
    fun openMusicLibrary(replaceId: String?) { auditioning = false; vm.openMusicPicker(replaceId) }
    fun inspectMusic(id: String) { vm.selectMusic(id); editingMusic = true }
    fun closeMusicInspector() { editingMusic = false; auditioning = false }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), vm::importVideos)
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), vm::importMusic)
    val enabled = !state.locked
    val showFilm = state.project.clips.isNotEmpty() && !state.exporting && !state.captioning && !auditioning && musicPickerTarget == null
    val immersive = showFilm && expanded
    var pausedAtFrame by remember(state.project.clips, state.project.musicTracks, state.project.output, showFilm) { mutableStateOf(false) }
    fun selectAt(id: String, filmMs: Long) {
        vm.select(id)
        auditioning = false
        pausedAtFrame = false
        filmPosition = filmMs
        seekRequest = filmMs
    }

    fun perform(action: String) {
        when (action) {
            "new" -> vm.newProject()
            "open" -> { pendingOpenId?.let(vm::load); pendingOpenId = null }
            "exit" -> (context as? Activity)?.finish()
        }
    }
    fun request(action: String) { if (state.dirty) pendingAction = action else perform(action) }

    LaunchedEffect(state.message) {
        state.message?.let { message ->
            snackbar.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Long)
            vm.consumeMessage()
        }
    }
    DisposableEffect(state.exporting, state.captioning) {
        val window = (context as? Activity)?.window
        if (state.exporting || state.captioning) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    BackHandler(enabled = immersive) { expanded = false }
    BackHandler(enabled = !immersive && (state.dirty || state.exporting || state.captioning)) {
        if (state.exporting || state.captioning) vm.message("Cancel or finish the current operation before leaving") else request("exit")
    }
    // Keep audition owned by the screen, not a LazyColumn item that can be disposed on scroll.
    if (auditioning && !state.exporting && !state.captioning && music != null) {
        MusicAudition(music.copy(loop = music.loop && state.project.musicTracks.lastOrNull()?.id == music.id), onStopped = { auditioning = false }, onError = vm::message)
    }

    Scaffold(
        snackbarHost = { if (!immersive) SnackbarHost(snackbar) },
        contentWindowInsets = if (immersive) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = { if (!immersive) TopAppBar(
            title = { Text("PocketCut", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, maxLines = 1) },
            actions = {
                TextButton(onClick = { request("new") }, enabled = enabled) { Text("New") }
                TextButton(onClick = { vm.listProjects(); showProjects = true }, enabled = enabled && !state.libraryBusy) { Text("Open") }
                FilledTonalButton(onClick = vm::export, enabled = enabled && state.project.clips.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Export MP4") }
            },
        ) },
        bottomBar = {
            if (!immersive) Surface(tonalElevation = 4.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { showAddMedia = true }, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).testTag("add-media")) { Text("+ Media", style = MaterialTheme.typography.labelMedium) }
                    FilledTonalButton(onClick = { openMusicLibrary(null) }, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).testTag("quick-music")) { Text("Music", style = MaterialTheme.typography.labelMedium) }
                    FilledTonalButton(onClick = { revealTool(6) }, enabled = enabled && state.selected != null, contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).testTag("quick-motion")) { Text("Animate", style = MaterialTheme.typography.labelMedium) }
                    FilledTonalButton(onClick = {
                        val selectedIndex = state.project.clips.indexOfFirst { it.id == state.selectedId }.coerceAtLeast(0)
                        val index = selectedIndex.coerceAtMost(state.project.clips.lastIndex - 1)
                        editingJoin = state.project.clips[index].id to state.project.clips[index + 1].id
                    }, enabled = enabled && state.project.clips.size > 1, contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1.3f).testTag("quick-transition")) { Text("Transitions", style = MaterialTheme.typography.labelMedium) }
                }
            }
        },
    ) { padding ->
        EditorWorkspace(padding, immersive, state.project.output, editorList, preview = { modifier ->
            if (showFilm) key(state.project.id) {
                FilmPreview(state.project, clock.displayedClip(filmPosition), immersive, modifier, onExpand = { expanded = !expanded },
                    initialPosition = { filmPosition }, seekMs = seekRequest, onSeekHandled = { if (seekRequest == it) seekRequest = null },
                    onPosition = { ms, paused ->
                        if (seekRequest == null || seekRequest == ms) { filmPosition = ms; pausedAtFrame = paused }
                    })
            }
        }) {
            // Keep a stable first list item: adding the timeline must neither scroll past it
            // on import nor dispose the focused name field on its first edit.
            item(key = "timeline") {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (!state.exporting && !state.captioning && (state.project.clips.isNotEmpty() || state.canUndo || state.canRedo)) {
                        val cursor = (seekRequest ?: filmPosition).coerceIn(0, state.project.durationMs)
                        fun resetCursor(ms: Long) {
                            auditioning = false; pausedAtFrame = false; filmPosition = ms
                            seekRequest = ms.takeIf { vm.state.value.project.clips.isNotEmpty() }
                        }
                        LiveTimeline(state.project, state.selectedId, cursor, enabled, state.canUndo, state.canRedo,
                            onUndo = { vm.undo(); resetCursor(cursor.coerceAtMost(vm.state.value.project.durationMs)) },
                            onRedo = { vm.redo(); resetCursor(cursor.coerceAtMost(vm.state.value.project.durationMs)) },
                            onSeek = { ms -> clock.displayedClip(ms)?.let { selectAt(it.id, ms) } },
                            onEdit = { id, action, dest -> vm.editSegment(state.project, id, cursor, action, dest)?.let(::resetCursor) }, onJoin = { left, right -> editingJoin = left to right },
                            musicLane = { window, width, line ->
                                MusicLane(state.project.musicTracks, music, musicLayout, window, width, line, enabled,
                                    onSelect = vm::selectMusic, onInspect = ::inspectMusic, onPick = ::openMusicLibrary,
                                    onStart = { id, gap -> vm.updateMusic(id) { it.copy(startAtMs = gap) } },
                                    onRemove = vm::removeMusic)
                            })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = state.nameDraft, onValueChange = vm::editProjectName,
                            label = { Text(if (state.dirty) "Project · unsaved" else "Project") },
                            placeholder = { Text(DEFAULT_PROJECT_NAME) },
                            singleLine = true, enabled = enabled, modifier = Modifier.weight(1f).testTag("project-name"),
                        )
                        TextButton(onClick = vm::save, enabled = enabled, modifier = Modifier.testTag("save-project")) { Text("Save") }
                    }
                }
            }
            if (state.captioning) {
                item {
                    Section("Generating local subtitles") {
                        Text(state.captionStage)
                        val progress = state.captionProgress
                        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else { LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth()); Text("$progress%") }
                        Text("Your audio stays on this device. Keep the app open. Cancelling preserves existing subtitles.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = vm::cancelCaptions) { Text("Cancel transcription") }
                    }
                }
            } else if (state.exporting) {
                item {
                    Section("Exporting your film") {
                        Text(state.exportStage)
                        val progress = state.progress
                        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else { LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth()); Text("$progress%") }
                        Text("Keep the app open. Rendering uses this device's codecs and does not upload your footage.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = vm::cancelExport) { Text("Cancel export") }
                    }
                }
            } else {
                if (state.project.clips.isEmpty()) {
                    item {
                        Section("Turn moments into a film") {
                            Text("Photos. Video. Music. One timeline.", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("Add your favourite moments, bring pictures to life with motion, then connect them with a transition.", style = MaterialTheme.typography.bodyLarge)
                            Button(onClick = { showAddMedia = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Add photos & videos") }
                            Text("01  Add media    ·    02  Animate    ·    03  Add music", style = MaterialTheme.typography.labelMedium)
                            Text("On your device. No account. No uploads.", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (auditioning) item { TextButton(onClick = { auditioning = false }) { Text("Stop song audition · Return to film") } }
                state.selected?.let { clip ->
                    item(key = "inspector") {
                        val playhead = if (pausedAtFrame && seekRequest == null) clock.relativeSourceMs(clip.id, filmPosition) else null
                        key(clip.id) { ClipInspector(state.project, clip, playhead, enabled, inspectorTab, { inspectorTab = it }, vm) }
                    }
                }
                item {
                    Section("Canvas & output") {
                        ChoiceRow(Canvas.entries, state.project.output.canvas, enabled, { when (it) {
                            Canvas.LANDSCAPE -> "16:9"; Canvas.PORTRAIT -> "9:16"; Canvas.SQUARE -> "1:1"
                        } }) { canvas -> vm.change { it.selectCanvas(canvas) } }
                        if (state.project.matchFirstVideo) Text("The first photo or video sets the canvas unless you choose one here.", style = MaterialTheme.typography.bodySmall)
                        ChoiceRow(listOf(720, 1080), state.project.output.shortEdge, enabled, { "${it}p" }) { size ->
                            vm.change { it.copy(output = it.output.copy(shortEdge = size)) }
                        }
                        Text("${state.project.output.width} × ${state.project.output.height} · H.264 / AAC · Fit with letterboxing", style = MaterialTheme.typography.bodySmall)
                    }
                }
                item {
                    Section("Music clips") {
                        Text(if (music == null) "Choose bundled music or a local audio file." else
                            "${state.project.musicTracks.size} music clip(s) · Selected: ${music.name}", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { openMusicLibrary(null) }, enabled = enabled) { Text("+ Add music") }
                            if (music != null) OutlinedButton(onClick = { inspectMusic(music.id) }, enabled = enabled) { Text("Edit music") }
                        }
                    }
                }
            }
            state.exportedUri?.let { uri ->
                item {
                    Section("Film saved") {
                        Text("Your MP4 is in Movies/PocketCut.")
                        Button(onClick = {
                            try { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                            catch (_: Exception) { vm.message("Open the exported film from your gallery or Files app") }
                        }) { Text("Play exported film") }
                    }
                }
            }
            item { Text("Made on your device · Photos, motion, transitions and music. Review your film before exporting.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }

    if (showAddMedia && enabled) {
        ModalBottomSheet(onDismissRequest = { showAddMedia = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Add to your story", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Select several files at once. Arrange them on the timeline after import.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { showAddMedia = false; videoPicker.launch(arrayOf("image/jpeg", "image/png", "image/webp", "video/*")) },
                    modifier = Modifier.fillMaxWidth().testTag("pick-mixed-media")) { Text("Photos & videos") }
                OutlinedButton(onClick = { showAddMedia = false; videoPicker.launch(arrayOf("image/jpeg", "image/png", "image/webp")) },
                    modifier = Modifier.fillMaxWidth().testTag("pick-photos")) { Text("Photos · JPEG, PNG, WebP") }
                OutlinedButton(onClick = { showAddMedia = false; videoPicker.launch(arrayOf("video/*")) },
                    modifier = Modifier.fillMaxWidth()) { Text("Videos") }
                Text("Photos start at 5 seconds. Change duration and add pan or zoom in clip tools.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (editingMusic && music != null && enabled && musicPickerTarget == null) {
        MusicClipInspector(state.project.musicTracks, music, musicLayout, auditioning, onAudition = { auditioning = it },
            onSelect = vm::selectMusic, onUpdate = vm::updateMusic, onMove = vm::moveMusic,
            onPick = ::openMusicLibrary, onRemove = { id -> closeMusicInspector(); vm.removeMusic(id) }, onDismiss = ::closeMusicInspector)
    }
    if (musicPickerTarget != null && !musicPickerTarget.pickingFile && enabled) MusicLibraryDialog(replacing = musicPickerTarget.replaceId != null,
        onPickFile = { vm.chooseMusicFile(); musicPicker.launch(arrayOf("audio/*")) },
        onUse = { song -> vm.useLibraryMusic(song.track(context)) }, onDismiss = vm::dismissMusicPicker)
    editingJoin?.let { (fromId, toId) ->
        val index = state.project.clips.indexOfFirst { it.id == fromId }
        val from = state.project.clips.getOrNull(index)
        val to = state.project.clips.getOrNull(index + 1)
        if (from != null && to != null && to.id == toId && enabled) {
            key(fromId, toId) {
                JoinTransitionDialog(index, from, to, onDismiss = { editingJoin = null }) { spec ->
                    vm.change { project ->
                        val i = project.clips.indexOfFirst { it.id == fromId }
                        require(i >= 0 && project.clips.getOrNull(i + 1)?.id == toId) { "This join has changed. Select it again." }
                        Timeline.update(project, fromId) { it.copy(transitionToNext = spec) }
                    }
                    editingJoin = null
                }
            }
        } else LaunchedEffect(editingJoin) { editingJoin = null }
    }
    state.saveOptions?.let { options -> ExistingProjectSaveDialog(options, onUpdate = vm::updateSavedProject,
        onRename = vm::renameFromSave, onSaveAs = vm::saveAs, onCancel = vm::dismissSavePrompt) }
    state.saveConflict?.let { conflict -> SaveConflictDialog(conflict, state.project.id,
        onOverwrite = vm::confirmOverwrite, onSaveAs = vm::saveAs, onCancel = vm::dismissSavePrompt) }
    state.rename?.let { RenameProjectDialog(it, !state.processing && !state.libraryBusy, vm::editRename, vm::confirmRename, vm::cancelRename) }
    state.deletion?.let { DeleteProjectDialog(it.target, isActive = it.target.id == state.project.id,
        busy = state.busy || state.libraryBusy, error = it.error, onConfirm = vm::confirmDelete, onCancel = vm::cancelDelete) }
    if (showProjects) {
        val pickerList = rememberLazyListState()
        if (state.rename == null && state.deletion == null) OpenProjectDialog(state.savedProjects, loading = state.libraryBusy, enabled = enabled && !state.libraryBusy, listState = pickerList, notice = state.libraryNotice,
            onOpen = { id -> showProjects = false; pendingOpenId = id; request("open") },
            onRename = vm::beginRename, onDelete = vm::beginDelete, onDismiss = { showProjects = false })
    }
    pendingAction?.let { action -> AlertDialog(
        onDismissRequest = { pendingAction = null; pendingOpenId = null }, title = { Text("Unsaved edits") },
        text = { Text("Save this project first if you want to keep these edits. Discarding will not change your source videos or existing saved project.") },
        confirmButton = { TextButton(onClick = { pendingAction = null; perform(action) }) { Text("Discard edits") } },
        dismissButton = { TextButton(onClick = { pendingAction = null; pendingOpenId = null }) { Text("Keep editing") } },
    ) }
}

@Composable
private fun EditorWorkspace(padding: PaddingValues, expanded: Boolean, output: OutputSettings, list: LazyListState,
    preview: @Composable (Modifier) -> Unit, editor: LazyListScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
        val inlineHeight = minOf(maxWidth * (output.height.toFloat() / output.width), maxHeight * 0.4f, 340.dp)
        Column(Modifier.fillMaxSize()) {
            preview(if (expanded) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(inlineHeight))
            if (!expanded) LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("editor-list"), state = list,
                contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = editor)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClipInspector(project: Project, clip: VideoClip, playhead: Long?, enabled: Boolean, tab: Int, onTab: (Int) -> Unit, vm: EditorViewModel) {
    Section(if (clip.mediaKind == MediaKind.IMAGE) "Photo tools" else "Clip tools") {
        Text(clip.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text("${if (clip.mediaKind == MediaKind.IMAGE) "PHOTO" else "VIDEO"} · ${formatTime(clip.outputDurationMs)}", style = MaterialTheme.typography.labelSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(if (clip.mediaKind == MediaKind.IMAGE) "Duration" else "Cut", "Look", "Text", "Audio", "Transition", "Subtitles", "Motion").forEachIndexed { index, title ->
                if (clip.mediaKind != MediaKind.IMAGE || index !in listOf(3, 5)) {
                    FilterChip(selected = tab == index, onClick = { onTab(index) }, enabled = enabled, label = { Text(title) })
                }
            }
        }
        when (if (clip.mediaKind == MediaKind.IMAGE && tab in listOf(3, 5)) 0 else tab) {
            0 -> {
                if (clip.mediaKind == MediaKind.IMAGE) {
                    PhotoDurationControls(clip, enabled, vm)
                } else {
                    CutControls(clip, playhead, enabled, vm)
                    Text("Speed", style = MaterialTheme.typography.labelLarge)
                    ChoiceRow(listOf(0.5f, 1f, 1.5f, 2f), clip.speed, enabled, { "${it}x" }) { speed -> vm.updateClip { it.copy(speed = speed) } }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.change { Timeline.move(it, clip.id, -1) } }, enabled = enabled) { Text("Move left") }
                    OutlinedButton(onClick = { vm.change { Timeline.move(it, clip.id, 1) } }, enabled = enabled) { Text("Move right") }
                    OutlinedButton(onClick = { vm.change { Timeline.duplicate(it, clip.id) } }, enabled = enabled) { Text("Duplicate") }
                }
                TextButton(onClick = { vm.change { Timeline.remove(it, clip.id) } }, enabled = enabled) { Text("Remove clip", color = MaterialTheme.colorScheme.error) }
            }
            1 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.updateClip { it.copy(rotation = (it.rotation + 90) % 360) } }, enabled = enabled) { Text("Rotate · ${clip.rotation}°") }
                    FilterChip(selected = clip.mirrored, onClick = { vm.updateClip { it.copy(mirrored = !it.mirrored) } }, enabled = enabled, label = { Text("Mirror") })
                }
                EffectCatalog.definitions.filter { !it.acceptsText }.forEach { definition ->
                    val existing = clip.effects.find { it.type == definition.id }
                    if (definition.parameters.isEmpty()) {
                        FilterChip(selected = existing != null, onClick = {
                            vm.updateClip { c -> if (existing == null) Timeline.setEffect(c, definition.defaultSpec()) else c.copy(effects = c.effects.filterNot { it.type == definition.id }) }
                        }, enabled = enabled, label = { Text(definition.label) })
                    } else definition.parameters.forEach { parameter ->
                        val spec = existing ?: definition.defaultSpec()
                        CommitSlider(parameter.label, spec.values.getValue(parameter.key), parameter.min..parameter.max, enabled) { value ->
                            vm.updateClip { Timeline.setEffect(it, spec.copy(values = spec.values + (parameter.key to value))) }
                        }
                    }
                }
                TextButton(onClick = { vm.updateClip { it.copy(rotation = 0, mirrored = false, effects = it.effects.filter { e -> e.type == "caption" }) } }, enabled = enabled) { Text("Reset look") }
            }
            2 -> {
                val caption = clip.effects.find { it.type == "caption" } ?: EffectCatalog.definition("caption").defaultSpec()
                var text by remember(clip.id, caption.text) { mutableStateOf(caption.text) }
                OutlinedTextField(value = text, onValueChange = { text = it.take(200) }, enabled = enabled, label = { Text("Caption · up to 200 characters") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { vm.updateClip { if (text.isBlank()) it.copy(effects = it.effects.filterNot { e -> e.type == "caption" }) else Timeline.setEffect(it, caption.copy(text = text)) } }, enabled = enabled) { Text("Apply caption") }
                CommitSlider("Text size", caption.values.getValue("size"), 16f..72f, enabled) { size ->
                    vm.updateClip { Timeline.setEffect(it, caption.copy(values = mapOf("size" to size), text = text)) }
                }
                Text("Static lower-centre text for this entire clip. Use Subtitles to generate timed captions from voice.", style = MaterialTheme.typography.bodySmall)
            }
            3 -> {
                ClipWaveform(clip)
                CommitSlider("Original audio volume", clip.volume, 0f..1f, enabled, { "${(it * 100).toInt()}%" }) { volume -> vm.updateClip { it.copy(volume = volume) } }
                FilterChip(selected = clip.volume == 0f, onClick = { vm.updateClip { it.copy(volume = if (it.volume == 0f) 1f else 0f) } }, enabled = enabled, label = { Text("Mute original audio") })
            }
            4 -> TransitionControls(project, clip, enabled, vm)
            5 -> CaptionControls(clip, enabled, vm)
            6 -> MotionControls(clip, enabled, vm)
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
internal fun <T> ChoiceRow(values: List<T>, selected: T, enabled: Boolean, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { value -> FilterChip(selected = value == selected, onClick = { onSelect(value) }, enabled = enabled, label = { Text(label(value)) }) }
    }
}

@Composable
internal fun CommitSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, enabled: Boolean,
    formatValue: (Float) -> String = { String.format(Locale.ROOT, "%.2f", it) }, commit: (Float) -> Unit) {
    var pending by remember(value) { mutableFloatStateOf(value) }
    Column {
        val displayValue = formatValue(pending)
        Text("$label · $displayValue", style = MaterialTheme.typography.labelLarge)
        Slider(value = pending, onValueChange = { pending = it }, valueRange = range, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = label; stateDescription = displayValue },
            onValueChangeFinished = { commit(pending) })
    }
}

fun formatTime(ms: Long): String {
    val safe = ms.coerceAtLeast(0)
    return String.format(Locale.ROOT, "%d:%02d.%01d", safe / 60_000, safe / 1_000 % 60, safe / 100 % 10)
}
