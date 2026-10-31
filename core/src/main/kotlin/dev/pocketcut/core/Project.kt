package dev.pocketcut.core

import java.util.UUID
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val PROJECT_VERSION = 1
const val MIN_CLIP_MS = 100L
fun newId(): String = UUID.randomUUID().toString()

@Serializable
data class EffectSpec(
    val type: String,
    val values: Map<String, Float> = emptyMap(),
    val text: String = "",
)

@Serializable
data class VideoClip(
    val id: String = newId(),
    val uri: String,
    val name: String,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0,
    val trimEndMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val rotation: Int = 0,
    val mirrored: Boolean = false,
    val effects: List<EffectSpec> = emptyList(),
) {
    val sourceSpanMs: Long get() = trimEndMs - trimStartMs
    val outputDurationMs: Long get() = (sourceSpanMs / speed.toDouble()).roundToLong()
}

@Serializable
data class MusicTrack(val uri: String, val name: String, val volume: Float = 0.35f)

@Serializable
enum class Canvas { LANDSCAPE, PORTRAIT, SQUARE }

@Serializable
data class OutputSettings(val canvas: Canvas = Canvas.LANDSCAPE, val shortEdge: Int = 720) {
    val width: Int get() = if (canvas == Canvas.LANDSCAPE) shortEdge * 16 / 9 else shortEdge
    val height: Int get() = if (canvas == Canvas.PORTRAIT) shortEdge * 16 / 9 else shortEdge
}

@Serializable
data class Project(
    val schemaVersion: Int = PROJECT_VERSION,
    val id: String = newId(),
    val name: String = "Untitled film",
    val clips: List<VideoClip> = emptyList(),
    val music: MusicTrack? = null,
    val output: OutputSettings = OutputSettings(),
) {
    val durationMs: Long get() = clips.sumOf { it.outputDurationMs }

    fun validate() {
        require(schemaVersion == PROJECT_VERSION) { "Unsupported project version $schemaVersion. This app supports $PROJECT_VERSION." }
        require(id.matches(Regex("[a-zA-Z0-9-]{1,80}"))) { "Invalid project ID" }
        require(name.isNotBlank() && name.length <= 100) { "Project name must contain 1–100 characters" }
        require(clips.size <= 200) { "This version supports at most 200 clips" }
        require(clips.map { it.id }.distinct().size == clips.size) { "Duplicate clip IDs" }
        require(output.shortEdge in listOf(720, 1080)) { "Unsupported output resolution" }
        clips.forEach { clip ->
            require(clip.id.isNotBlank()) { "Missing clip ID" }
            require(clip.uri.startsWith("content://")) { "Only local document URIs are supported" }
            require(clip.sourceDurationMs in MIN_CLIP_MS..86_400_000L) { "Source duration must be between 0.1 seconds and 24 hours" }
            require(clip.trimStartMs >= 0 && clip.trimEndMs <= clip.sourceDurationMs && clip.sourceSpanMs >= MIN_CLIP_MS) { "Invalid trim boundaries" }
            require(clip.speed.isFinite() && clip.speed in 0.5f..2f) { "Speed must be between 0.5x and 2x" }
            require(clip.volume.isFinite() && clip.volume in 0f..1f) { "Clip volume must be between 0 and 1" }
            require(clip.rotation in listOf(0, 90, 180, 270)) { "Rotation must be a right angle" }
            require(clip.effects.map { it.type }.distinct().size == clip.effects.size) { "Duplicate effect type" }
            clip.effects.forEach(EffectCatalog::validate)
        }
        music?.let {
            require(it.uri.startsWith("content://")) { "Music must be a local document URI" }
            require(it.volume.isFinite() && it.volume in 0f..1f) { "Music volume must be between 0 and 1" }
        }
    }
}

object ProjectCodec {
    private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = false }
    fun encode(project: Project): String {
        project.validate()
        return json.encodeToString(Project.serializer(), project)
    }
    fun decode(text: String): Project {
        require(text.length <= 2_000_000) { "Project file exceeds the 2 MB limit" }
        return json.decodeFromString(Project.serializer(), text).also { it.validate() }
    }
}
