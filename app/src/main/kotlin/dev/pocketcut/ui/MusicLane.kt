package dev.pocketcut.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pocketcut.core.*

/** A start edit can only express a lead-in or a nonnegative gap, never an arbitrary overlap. */
private fun gapAtPlayhead(tracks: List<MusicTrack>, placed: List<PlacedMusic>, id: String, cursor: Long): Long? {
    val index = tracks.indexOfFirst { it.id == id }
    if (index < 0) return null
    if (index == 0) return cursor.takeIf { it in 0..86_400_000L }
    val prev = tracks[index - 1]
    val start = placed.firstOrNull { it.track.id == prev.id }?.plan?.startAtMs ?: return null
    val end = prev.trimEndMs ?: return null
    val gap = cursor - (start + end - prev.trimStartMs)
    // Zero gap enables the predecessor's overlap, so it would not land on this tick.
    return gap.takeIf { it in 0..86_400_000L && (it != 0L || prev.crossfadeToNextMs == 0L) }
}

@Composable
internal fun MusicLane(tracks: List<MusicTrack>, selected: MusicTrack?, layout: Result<List<PlacedMusic>>,
    window: EditWindow, width: Dp, cursor: Long, enabled: Boolean, onSelect: (String) -> Unit,
    onInspect: (String) -> Unit, onPick: (String?) -> Unit, onStart: (String, Long) -> Unit, onRemove: (String) -> Unit) {
    val placed = layout.getOrNull().orEmpty()
    var menuId by remember(tracks) { mutableStateOf<String?>(null) }
    val overlap = remember(placed) { placed.zipWithNext().any { (a, b) ->
        b.plan.durationMs > 0 && b.plan.startAtMs < a.plan.startAtMs + a.plan.durationMs
    } }
    val band = 30.dp
    val visible = placed.filter { window.visible(it.plan.startAtMs, it.plan.startAtMs + it.plan.durationMs) != null }
    val indices = remember(tracks) { tracks.withIndex().associate { it.value.id to it.index } }
    fun showMenu(id: String) { onSelect(id); menuId = id }
    Box(Modifier.fillMaxWidth().height(if (overlap) band * 2 else band).clipToBounds().testTag("timeline-music")
        .clickable(enabled) { if (selected == null) onPick(null) else showMenu(selected.id) },
        contentAlignment = Alignment.TopStart) {
        if (visible.isEmpty()) Text(if (selected == null) "+ Music" else "♫ ${selected.name} ▾",
            Modifier.align(Alignment.CenterStart).padding(horizontal = 6.dp), maxLines = 1, style = MaterialTheme.typography.labelMedium)
        visible.forEach { p ->
            val i = indices.getValue(p.track.id)
            val start = p.plan.startAtMs
            val end = start + p.plan.durationMs
            val range = window.visible(start, end) ?: return@forEach
            val active = p.track.id == selected?.id
            val color = if (active) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline
            Box(Modifier.offset(x = width * range.start, y = if (overlap && i % 2 == 1) band else 0.dp)
                .width(width * (range.endInclusive - range.start)).height(band).clipToBounds()
                .background(if (active) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(if (active) 2.dp else 1.dp, color).testTag("music-interval-${p.track.id}").clickable(enabled) { showMenu(p.track.id) }
                .semantics { contentDescription = "Music clip ${i + 1}: ${p.track.name}, ${TimeInput.seconds(start)} to ${TimeInput.seconds(end)} seconds" },
                contentAlignment = Alignment.CenterStart) {
                Text("♫ ${i + 1} · ${p.track.name}", Modifier.padding(horizontal = 4.dp), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
            }
        }
        PlayheadLine(window.fraction(cursor), width, Modifier.fillMaxHeight())
        val target = tracks.firstOrNull { it.id == menuId }
        if (target != null) {
            val gap = gapAtPlayhead(tracks, placed, target.id, cursor)
            DropdownMenu(expanded = true, onDismissRequest = { menuId = null }) {
                DropdownMenuItem(text = { Text("Edit ${target.name}") }, modifier = Modifier.testTag("edit-music-clip"),
                    onClick = { menuId = null; onInspect(target.id) })
                DropdownMenuItem(text = { Text("Add another music clip") }, onClick = { menuId = null; onPick(null) })
                DropdownMenuItem(text = { Text("Replace music") }, onClick = { menuId = null; onPick(target.id) })
                DropdownMenuItem(text = { Text("Start music at playhead") }, enabled = gap != null,
                    onClick = { menuId = null; gap?.let { onStart(target.id, it) } })
                DropdownMenuItem(text = { Text("Remove music track") }, onClick = { menuId = null; onRemove(target.id) })
            }
        }
    }
    val notAudible = remember(tracks, layout) {
        if (layout.isFailure) emptyList() else {
            val audible = placed.filter { it.plan.durationMs > 0 }.map { it.track.id }.toSet()
            tracks.filterNot { it.id in audible }
        }
    }
    if (notAudible.isNotEmpty()) {
        val target = notAudible.firstOrNull { it.id == selected?.id } ?: notAudible.first()
        Text("${target.name} is beyond the film end. Tap to adjust timing.", Modifier.fillMaxWidth()
            .testTag("music-beyond-end").clickable(enabled) { onInspect(target.id) }.padding(4.dp),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
    }
    layout.exceptionOrNull()?.let { Text(it.message ?: "Check music timing", color = MaterialTheme.colorScheme.error) }
}
