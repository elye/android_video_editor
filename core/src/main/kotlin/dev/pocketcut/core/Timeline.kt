package dev.pocketcut.core

import kotlin.math.roundToLong

object Timeline {
    fun update(project: Project, clipId: String, edit: (VideoClip) -> VideoClip): Project {
        require(project.clips.any { it.id == clipId }) { "Clip not found" }
        return project.copy(clips = project.clips.map { if (it.id == clipId) edit(it) else it }).also { it.validate() }
    }

    /** Split uses an absolute source timestamp, NOT a speed-adjusted timeline position. */
    fun split(project: Project, clipId: String, sourcePositionMs: Long): Project {
        val clip = project.clips.single { it.id == clipId }
        require(sourcePositionMs - clip.trimStartMs >= MIN_CLIP_MS && clip.trimEndMs - sourcePositionMs >= MIN_CLIP_MS) {
            "Split must leave at least 0.1 seconds on each side"
        }
        return project.copy(clips = project.clips.flatMap {
            if (it.id != clipId) listOf(it) else listOf(
                it.copy(trimEndMs = sourcePositionMs, transitionToNext = TransitionSpec()),
                it.copy(id = newId(), trimStartMs = sourcePositionMs),
            )
        }).also { it.validate() }
    }

    fun move(project: Project, clipId: String, delta: Int): Project {
        val clips = project.clips.toMutableList()
        val from = clips.indexOfFirst { it.id == clipId }
        require(from >= 0) { "Clip not found" }
        val to = (from + delta).coerceIn(clips.indices)
        clips.add(to, clips.removeAt(from))
        return project.copy(clips = clips).also { it.validate() }
    }

    fun duplicate(project: Project, clipId: String): Project = project.copy(clips = project.clips.flatMap {
        if (it.id == clipId) listOf(it.copy(transitionToNext = TransitionSpec()), it.copy(id = newId())) else listOf(it)
    }).also { it.validate() }

    fun remove(project: Project, clipId: String): Project = project.copy(clips = project.clips.filterNot { it.id == clipId })

    fun trim(project: Project, clipId: String, startMs: Long, endMs: Long): Project =
        update(project, clipId) { it.copy(trimStartMs = startMs, trimEndMs = endMs) }

    /** Set an image's duration at 1x, reset its trim, and proportionally retime source annotations. */
    fun setPhotoDuration(project: Project, clipId: String, durationMs: Long): Project = update(project, clipId) { clip ->
        require(clip.mediaKind == MediaKind.IMAGE) { "Only photos have an editable source duration" }
        require(durationMs in MIN_CLIP_MS..86_400_000L) { "Photo duration must be between 0.1 seconds and 24 hours" }
        fun retime(sourceMs: Long) = (sourceMs.toDouble() * durationMs / clip.sourceDurationMs).roundToLong()
        val motion = clip.motion?.let {
            val start = retime(it.start.sourceMs).coerceAtMost(durationMs - 1)
            it.copy(start = it.start.copy(sourceMs = start),
                end = it.end.copy(sourceMs = retime(it.end.sourceMs).coerceAtLeast(start + 1)))
        }
        val captions = clip.captions.map { it.copy(startMs = retime(it.startMs), endMs = retime(it.endMs)) }
        clip.copy(sourceDurationMs = durationMs, trimStartMs = 0, trimEndMs = durationMs, speed = 1f,
            motion = motion, captions = captions)
    }

    /** Ripple-delete a selected source range, retaining only nonempty pieces. */
    fun removeRange(project: Project, clipId: String, startMs: Long, endMs: Long): Project {
        val clip = project.clips.single { it.id == clipId }
        require(startMs >= clip.trimStartMs && endMs <= clip.trimEndMs && endMs - startMs >= MIN_CLIP_MS) { "Choose at least 0.1 seconds inside this clip" }
        val left = startMs - clip.trimStartMs
        val right = clip.trimEndMs - endMs
        require((left == 0L || left >= MIN_CLIP_MS) && (right == 0L || right >= MIN_CLIP_MS)) { "Retained pieces must be at least 0.1 seconds" }
        val pieces = buildList {
            if (left > 0) add(clip.copy(trimEndMs = startMs, transitionToNext = if (right > 0) TransitionSpec() else clip.transitionToNext))
            if (right > 0) add(clip.copy(id = if (left > 0) newId() else clip.id, trimStartMs = endMs))
        }
        return project.copy(clips = project.clips.flatMap { if (it.id == clipId) pieces else listOf(it) }).also { it.validate() }
    }

    fun setEffect(clip: VideoClip, spec: EffectSpec): VideoClip {
        EffectCatalog.validate(spec)
        return clip.copy(effects = clip.effects.filterNot { it.type == spec.type } + spec)
    }
}

/** Immutable snapshots, bounded memory, no platform or rendering dependencies. */
class ProjectHistory(initial: Project = Project(), private val limit: Int = 50) {
    init { require(limit > 0); initial.validate() }
    var current: Project = initial
        private set
    private val past = ArrayDeque<Project>()
    private val future = ArrayDeque<Project>()
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun apply(next: Project) {
        next.validate()
        if (current == next) return
        past.addLast(current)
        if (past.size > limit) past.removeFirst()
        current = next
        future.clear()
    }
    fun undo(): Project {
        if (past.isNotEmpty()) { future.addLast(current); current = past.removeLast() }
        return current
    }
    fun redo(): Project {
        if (future.isNotEmpty()) { past.addLast(current); current = future.removeLast() }
        return current
    }
    /** A library rename isn't a timeline edit. Keep undo/redo and any separately edited title. */
    fun renameSavedTitle(id: String, from: String, to: String) {
        require(to.isNotBlank() && to.length <= 100)
        if (from == to) return
        fun relabel(p: Project) = if (p.id == id && p.name == from) p.copy(name = to) else p
        current = relabel(current)
        for (i in past.indices) past[i] = relabel(past[i])
        for (i in future.indices) future[i] = relabel(future[i])
    }
    fun reset(project: Project) {
        project.validate()
        current = project
        past.clear()
        future.clear()
    }
}
