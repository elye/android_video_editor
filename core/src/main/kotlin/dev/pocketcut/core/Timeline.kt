package dev.pocketcut.core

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
                it.copy(trimEndMs = sourcePositionMs),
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
        if (it.id == clipId) listOf(it, it.copy(id = newId())) else listOf(it)
    }).also { it.validate() }

    fun remove(project: Project, clipId: String): Project = project.copy(clips = project.clips.filterNot { it.id == clipId })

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
    fun reset(project: Project) {
        project.validate()
        current = project
        past.clear()
        future.clear()
    }
}
