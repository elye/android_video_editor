package dev.pocketcut.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pocketcut.core.*
import kotlin.math.roundToLong

private data class StripSegment(val clip: VideoClip, val start: Long, val end: Long)
private enum class StripMenu { CLIPS, TRIM, MOVE, MUSIC, ZOOM }

/** Only compose the visible time window. A 24-hour source never becomes a giant Android View. */
@Composable
internal fun LiveTimeline(project: Project, selectedId: String?, positionMs: Long, enabled: Boolean,
    canUndo: Boolean, canRedo: Boolean, onUndo: () -> Unit, onRedo: () -> Unit,
    onSeek: (Long) -> Unit, onEdit: (String, SegmentAction, Int) -> Unit, onJoin: (String, String) -> Unit,
    onPickMusic: () -> Unit, onStartMusic: () -> Unit, onRemoveMusic: () -> Unit) {
    val clips = project.clips
    val duration = remember(clips) { project.durationMs }
    val clock = remember(clips) { FilmClock(clips) }
    val segments = remember(clips) {
        clips.mapIndexed { i, c -> StripSegment(c, clock.startMs(c.id)!!, clips.getOrNull(i + 1)?.let { clock.startMs(it.id) } ?: duration) }
    }
    val selectedIndex = clips.indexOfFirst { it.id == selectedId }
    val editor = remember(project, selectedId, positionMs) { SegmentEditor(project, selectedId, positionMs, clock) }
    val underLine = clock.displayedClip(positionMs)
    val canSplit = if (underLine?.id == selectedId) editor.can(SegmentAction.SPLIT) else
        SegmentEditor(project, underLine?.id, positionMs, clock).can(SegmentAction.SPLIT)
    var zoom by rememberSaveable(project.id) { mutableIntStateOf(1) }
    var menu by remember { mutableStateOf<StripMenu?>(null) }
    val span = if (zoom == 0) maxOf(1, duration) else (duration.coerceAtMost(8_000) / zoom).coerceAtLeast(1L)
    val music = project.music
    val bed = remember(music, duration) { music?.let { runCatching { MusicPlan.create(it, duration) }.getOrNull() } }
    var dragTime by remember(clips, zoom) { mutableStateOf<Long?>(null) }
    // Null means follow the player. Browsing snapshots both panes so a subsequent playback
    // tick or tap-to-seek cannot silently scroll the untouched pane under the user's finger.
    var rulerCenter by rememberSaveable(project.id) { mutableStateOf<Double?>(null) }
    var stripCenter by rememberSaveable(project.id) { mutableStateOf<Double?>(null) }
    var moving by remember(clips) { mutableStateOf<StripSegment?>(null) }
    var destination by remember(clips) { mutableIntStateOf(-1) }
    var moveAnchor by remember(clips) { mutableStateOf<Long?>(null) }
    val cursor = (dragTime ?: positionMs).coerceIn(0, duration)
    val rulerWindow = EditWindow(duration, rulerCenter?.roundToLong() ?: cursor, span)
    val stripWindow = EditWindow(duration, moveAnchor ?: stripCenter?.roundToLong() ?: cursor, span)
    fun holdWindows() {
        if (span >= duration) return
        if (rulerCenter == null) rulerCenter = rulerWindow.centerMs.toDouble()
        if (stripCenter == null) stripCenter = stripWindow.centerMs.toDouble()
    }
    fun pan(ruler: Boolean, widths: Double) {
        if (span >= duration) return
        val window = if (ruler) rulerWindow else stripWindow
        val from = (if (ruler) rulerCenter else stripCenter) ?: window.centerMs.toDouble()
        val next = window.pannedCenter(from, widths)
        if (next != from) {
            holdWindows()
            if (ruler) rulerCenter = next else stripCenter = next
        }
    }
    val edit by rememberUpdatedState(onEdit)
    val seek by rememberUpdatedState(onSeek)
    val current by rememberUpdatedState(cursor)
    val currentRuler by rememberUpdatedState(rulerWindow)
    val currentStrip by rememberUpdatedState(stripWindow)
    val hold by rememberUpdatedState(::holdWindows)

    Column(Modifier.fillMaxWidth().testTag("edit-timeline")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Timeline · ${formatTime(cursor)} / ${formatTime(duration)}", Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium, maxLines = 1)
            if (clips.isNotEmpty()) Box {
                StripButton(if (zoom == 0) "Fit" else "${zoom}×", enabled) { menu = StripMenu.ZOOM }
                DropdownMenu(menu == StripMenu.ZOOM, { menu = null }) {
                    listOf(0,1,2,4,8).forEach { z -> DropdownMenuItem(text = { Text(if (z == 0) "Show whole film" else "Timeline zoom ${z}×") },
                        onClick = { zoom = z; menu = null }) }
                }
            }
            StripButton("Undo", enabled && canUndo, onUndo); StripButton("Redo", enabled && canRedo, onRedo)
        }
        if (clips.isEmpty()) return@Column
        BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            val width = maxWidth
            val accent = MaterialTheme.colorScheme.primary
            val widthPx = constraints.maxWidth.coerceAtLeast(1)
            val tap: (Long) -> Unit = { time -> holdWindows(); seek(time) }
            Column {
                Box(Modifier.fillMaxWidth().height(32.dp).clipToBounds().testTag("edit-ruler")
                    .browseWindow(rulerWindow, widthPx, enabled, { pan(true, it) }, tap)
                    .pointerInput(enabled, span, clips) {
                        if (!enabled) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val view = currentRuler
                            val fraction = view.fraction(current)
                            val half = minOf(14.dp.toPx(), size.width / 2f)
                            val handleX = (size.width * fraction).coerceIn(half, size.width - half)
                            if (fraction !in 0f..1f || kotlin.math.abs(down.position.x - handleX) > half ||
                                down.position.y < size.height / 2f) return@awaitEachGesture
                            // Work in the stationary ruler's coordinates, not the moving handle's.
                            val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                                ?: return@awaitEachGesture
                            hold()
                            dragTime = view.timeAt(start.position.x / size.width); seek(requireNotNull(dragTime))
                            var lastSeek = SystemClock.uptimeMillis()
                            try {
                                horizontalDrag(start.id) { change ->
                                    change.consume(); dragTime = view.timeAt(change.position.x / size.width)
                                    if (SystemClock.uptimeMillis() - lastSeek >= 64) { seek(requireNotNull(dragTime)); lastSeek = SystemClock.uptimeMillis() }
                                }
                                dragTime?.let(seek)
                            } finally { dragTime = null }
                        }
                    }.semantics {
                        contentDescription = "Film playhead"; progressBarRangeInfo = ProgressBarRangeInfo(cursor.toFloat(), 0f..duration.toFloat())
                        if (enabled) setProgress { value -> tap(value.roundToLong().coerceIn(0, duration)); true }
                    }) {
                    val step = rulerWindow.tickStepMs; val start = rulerWindow.timeAt(0f) / step * step
                    repeat(6) { n -> val ms = start + n * step; val x = rulerWindow.fraction(ms)
                        if (ms <= duration && x in 0f..1f) Text("│${TimeInput.seconds(ms)}s", Modifier.offset(x = width * x),
                            style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                    val fraction = rulerWindow.fraction(cursor)
                    if (fraction in 0f..1f) {
                        PlayheadLine(fraction, width, Modifier.fillMaxHeight())
                        val handleWidth = 28.dp.coerceAtMost(width)
                        Box(Modifier.offset(x = (width * fraction - handleWidth / 2).coerceIn(0.dp, width - handleWidth))
                            .width(handleWidth).height(16.dp).align(Alignment.BottomStart).testTag("scrub-handle"),
                            contentAlignment = Alignment.Center) { Text("▼", color = accent, style = MaterialTheme.typography.labelSmall) }
                    }
                }
                Box(Modifier.fillMaxWidth().height(54.dp).clipToBounds().testTag("video-strip")
                    .browseWindow(stripWindow, widthPx, enabled, { pan(false, it) }, tap)
                    .semantics { contentDescription = "Video thumbnails" }
                    .pointerInput(clips, enabled, span) {
                        if (!enabled || clips.size < 2) return@pointerInput
                        fun indexAt(x: Float): Int {
                            val id = clock.displayedClip(currentStrip.timeAt(x / size.width))?.id
                            return segments.indexOfFirst { it.clip.id == id }
                        }
                        fun clear() { moving = null; destination = -1; moveAnchor = null }
                        detectDragGesturesAfterLongPress(onDragStart = { p ->
                            moveAnchor = currentStrip.centerMs; destination = indexAt(p.x); moving = segments.getOrNull(destination)
                        }, onDrag = { change, _ -> change.consume(); destination = indexAt(change.position.x) },
                            onDragCancel = ::clear, onDragEnd = {
                                moving?.let { from -> if (destination >= 0 && segments[destination] != from)
                                    edit(from.clip.id, SegmentAction.MOVE, destination) }; clear()
                            })
                    }) {
                    val cell = (span / 6).coerceAtLeast(1)
                    segments.forEachIndexed { i, s ->
                        val visible = stripWindow.visible(s.start, s.end) ?: return@forEachIndexed
                        val w = width * (visible.endInclusive - visible.start)
                        Box(Modifier.offset(x = width * visible.start).width(w).fillMaxHeight().clipToBounds()) {
                            // Anchor samples to the film grid, not the current pixel/scroll offset.
                            val first = maxOf(s.start, stripWindow.timeAt(0f)) / cell * cell
                            repeat(8) { n ->
                                val t = maxOf(s.start, first + n * cell)
                                val slice = stripWindow.visible(t, minOf(s.end, first + (n + 1) * cell))
                                if (slice != null && t < s.end) {
                                    val source = s.clip.trimStartMs + (clock.relativeSourceMs(s.clip.id, t) ?: 0L)
                                    SourceThumbnail(s.clip.uri, source, Modifier.offset(x = width * (slice.start - visible.start))
                                        .width(width * (slice.endInclusive - slice.start)).fillMaxHeight())
                                }
                            }
                            Text("${i + 1} · ${s.clip.name}", Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = .7f))
                                .padding(horizontal = 3.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            val highlighted = s.clip.id == (moving?.clip?.id ?: selectedId)
                            Box(Modifier.fillMaxSize().border(if (highlighted) 2.dp else 1.dp,
                                if (highlighted) accent else MaterialTheme.colorScheme.outline))
                            if (moving != null && i == destination) Box(Modifier.fillMaxSize().background(accent.copy(alpha = .4f)),
                                contentAlignment = Alignment.Center) { Text("Move here", maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    // Join controls and the music band belong to the footage's time window.
                    segments.dropLast(1).forEachIndexed { i, segment ->
                        val x = stripWindow.fraction(segment.end)
                        if (x in 0f..1f) Box(Modifier.offset(x = (width * x - 14.dp).coerceIn(0.dp, (width - 28.dp).coerceAtLeast(0.dp)))
                            .size(28.dp).background(MaterialTheme.colorScheme.secondaryContainer)
                            .clickable(enabled) { onJoin(segment.clip.id, clips[i + 1].id) }
                            .semantics { contentDescription = "Transition: ${segment.clip.transitionToNext.kind.label}, clips ${i+1} and ${i+2}" },
                            contentAlignment = Alignment.Center) { Text("◇") }
                    }
                    PlayheadLine(stripWindow.fraction(cursor), width, Modifier.fillMaxHeight())
                }
                Box(Modifier.fillMaxWidth().height(30.dp).testTag("timeline-music").clickable(enabled) {
                    if (music == null) onPickMusic() else menu = StripMenu.MUSIC
                }, contentAlignment = Alignment.CenterStart) {
                    if (bed != null) stripWindow.visible(bed.startAtMs, bed.startAtMs + bed.durationMs)?.let { visible ->
                        Box(Modifier.offset(x = width * visible.start).width(width * (visible.endInclusive - visible.start)).fillMaxHeight()
                            .testTag("music-interval").background(MaterialTheme.colorScheme.tertiaryContainer).border(1.dp, MaterialTheme.colorScheme.tertiary))
                    }
                    Text(if (music == null) "+ Music" else "♫ ${music.name}", modifier = Modifier.padding(horizontal = 6.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = .85f)), maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    PlayheadLine(stripWindow.fraction(cursor), width, Modifier.fillMaxHeight())
                    DropdownMenu(menu == StripMenu.MUSIC, { menu = null }) {
                        DropdownMenuItem(text = { Text("Start music at playhead") }, enabled = cursor <= 86_400_000, onClick = { menu = null; onStartMusic() })
                        DropdownMenuItem(text = { Text("Replace music") }, onClick = { menu = null; onPickMusic() })
                        DropdownMenuItem(text = { Text("Remove music track") }, onClick = { menu = null; onRemoveMusic() })
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            StripButton("Split", enabled && canSplit) { underLine?.let { onEdit(it.id, SegmentAction.SPLIT, -1) } }
            StripButton("Remove", enabled && editor.can(SegmentAction.REMOVE)) { selectedId?.let { onEdit(it, SegmentAction.REMOVE, -1) } }
            Box {
                StripButton("Trim", enabled && selectedId != null) { menu = StripMenu.TRIM }
                DropdownMenu(menu == StripMenu.TRIM, { menu = null }) {
                    for ((a,label) in listOf(SegmentAction.TRIM_START to "Trim start to line", SegmentAction.TRIM_END to "Trim end to line"))
                        DropdownMenuItem(text = { Text(label) }, enabled = editor.can(a), onClick = { menu = null; selectedId?.let { onEdit(it, a, -1) } })
                }
            }
            Box {
                StripButton("Move", enabled && clips.size > 1 && selectedId != null) { menu = StripMenu.MOVE }
                DropdownMenu(menu == StripMenu.MOVE, { menu = null }, modifier = Modifier.heightIn(max = 280.dp)) {
                    clips.forEachIndexed { i, c -> DropdownMenuItem(text = { Text("Position ${i+1} · ${c.name}", maxLines = 1) },
                        enabled = editor.can(SegmentAction.MOVE, i), onClick = { menu = null; selectedId?.let { onEdit(it, SegmentAction.MOVE, i) } }) }
                }
            }
            Box {
                StripButton("Clip ${selectedIndex + 1} ▾", enabled) { menu = StripMenu.CLIPS }
                DropdownMenu(menu == StripMenu.CLIPS, { menu = null }, modifier = Modifier.heightIn(max = 280.dp)) {
                    segments.forEachIndexed { i, s -> DropdownMenuItem(text = { Text("Select ${i+1} · ${s.clip.name}", maxLines = 1) },
                        onClick = {
                            menu = null; holdWindows()
                            if (stripWindow.fraction(s.start) !in 0f..1f) stripCenter = s.start.toDouble()
                            seek(s.start)
                        }) }
                }
            }
        }
        if (rulerCenter != null || stripCenter != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Footage ${formatTime(stripWindow.timeAt(0f))}–${formatTime(stripWindow.timeAt(1f))}", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                StripButton("Follow playhead", enabled) { rulerCenter = null; stripCenter = null }
            }
        } else Text(if (span >= duration) "Whole film visible · Zoom in to scroll · Tap to seek" else "Swipe either row to browse · Tap to seek · Drag ▼ to scrub",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Modifier.browseWindow(window: EditWindow, widthPx: Int, enabled: Boolean, pan: (Double) -> Unit, tap: (Long) -> Unit): Modifier {
    val view by rememberUpdatedState(window)
    val move by rememberUpdatedState(pan)
    val select by rememberUpdatedState(tap)
    return this.pointerInput(enabled) {
        if (enabled) detectTapGestures { point -> select(view.timeAt(point.x / size.width)) }
    }.pointerInput(enabled, window.durationMs, window.spanMs) {
        if (enabled) detectHorizontalDragGestures { change, dx ->
            change.consume(); move(-dx.toDouble() / size.width)
        }
    }.semantics {
        stateDescription = "Showing ${formatTime(window.timeAt(0f))} to ${formatTime(window.timeAt(1f))}"
        horizontalScrollAxisRange = ScrollAxisRange(value = { view.timeAt(0f).toFloat() },
            maxValue = { (view.durationMs - view.spanMs).coerceAtLeast(0L).toFloat() })
        if (enabled && window.durationMs > window.spanMs) scrollBy { x, _ -> move(x.toDouble() / widthPx); true }
    }
}

@Composable
private fun PlayheadLine(fraction: Float, width: Dp, height: Modifier) {
    if (fraction in 0f..1f) Box(height.offset(x = (width * fraction - 1.dp).coerceIn(0.dp, (width - 2.dp).coerceAtLeast(0.dp)))
        .width(2.dp).background(Color.White))
}

@Composable
private fun StripButton(label: String, enabled: Boolean, click: () -> Unit) {
    TextButton(onClick = click, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
        Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge)
    }
}
