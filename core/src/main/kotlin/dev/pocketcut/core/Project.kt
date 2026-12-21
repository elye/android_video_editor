package dev.pocketcut.core

import java.util.UUID
import kotlin.math.roundToLong
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

const val PROJECT_VERSION = 6
const val DEFAULT_PHOTO_DURATION_MS = 5_000L

@Serializable
enum class MediaKind { VIDEO, IMAGE }
const val DEFAULT_PROJECT_NAME = "Untitled film"
const val MAX_MUSIC_TRACKS = 200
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
    val transitionToNext: TransitionSpec = TransitionSpec(),
    val captions: List<CaptionCue> = emptyList(),
    val captionsEnabled: Boolean = true,
    val captionStyle: CaptionStyle = CaptionStyle(),
    val motion: ClipMotion? = null,
    val mediaKind: MediaKind = MediaKind.VIDEO,
) {
    val sourceSpanMs: Long get() = trimEndMs - trimStartMs
    val outputDurationExactMs: Double get() = sourceSpanMs / speed.toDouble()
    val outputDurationMs: Long get() = outputDurationExactMs.roundToLong()
}

@Serializable
data class MusicTrack(
    val uri: String,
    val name: String,
    val volume: Float = 0.35f,
    // v1 did not store duration. Resolve from local media on open, never invent a value.
    val sourceDurationMs: Long? = null,
    val trimStartMs: Long = 0,
    val trimEndMs: Long? = sourceDurationMs,
    // Lead-in from film start for the first clip, from the preceding clip's end thereafter.
    val startAtMs: Long = 0,
    val loop: Boolean = true,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    @Required val id: String = newId(),
    val crossfadeToNextMs: Long = 0,
) {
    fun validate() {
        require(id.isNotBlank()) { "Missing music clip ID" }
        require(crossfadeToNextMs in 0..10_000L) { "Music crossfade must be between 0 and 10 seconds" }
        require(uri.startsWith("content://")) { "Music must be a local document URI" }
        require(volume.isFinite() && volume in 0f..1f) { "Music volume must be between 0 and 1" }
        require(startAtMs in 0..86_400_000L) { "Music start must be between 0 and 24 hours" }
        require(fadeInMs in 0..10_000L && fadeOutMs in 0..10_000L) { "Music fades must be between 0 and 10 seconds" }
        if (sourceDurationMs == null) {
            require(trimStartMs == 0L && trimEndMs == null) { "Resolve music duration before trimming" }
        } else {
            require(sourceDurationMs in MIN_CLIP_MS..86_400_000L) { "Music duration must be between 0.1 seconds and 24 hours" }
            require(trimEndMs != null && trimEndMs in 0..sourceDurationMs && trimStartMs in 0..trimEndMs && trimEndMs - trimStartMs >= MIN_CLIP_MS) { "Invalid music trim boundaries" }
        }
    }
}

internal fun List<MusicTrack>.validateMusicTracks() {
    require(size <= MAX_MUSIC_TRACKS) { "At most $MAX_MUSIC_TRACKS music clips per project" }
    require(distinctBy { it.id }.size == size) { "Duplicate music clip IDs" }
    forEach { it.validate() }
}

@Serializable
enum class Canvas {
    LANDSCAPE, PORTRAIT, SQUARE;

    companion object {
        fun fromVideo(width: Int?, height: Int?, rotationDegrees: Int?): Canvas? {
            if (width == null || width <= 0 || height == null || height <= 0) return null
            val quarterTurn = Math.floorMod(rotationDegrees ?: 0, 180) == 90
            return when {
                width == height -> SQUARE
                (width > height) != quarterTurn -> LANDSCAPE
                else -> PORTRAIT
            }
        }
    }
}

@Serializable
data class OutputSettings(val canvas: Canvas = Canvas.LANDSCAPE, val shortEdge: Int = 720) {
    val width: Int get() = if (canvas == Canvas.LANDSCAPE) shortEdge * 16 / 9 else shortEdge
    val height: Int get() = if (canvas == Canvas.PORTRAIT) shortEdge * 16 / 9 else shortEdge
}

@Serializable
data class Project(
    val schemaVersion: Int = PROJECT_VERSION,
    val id: String = newId(),
    val name: String = DEFAULT_PROJECT_NAME,
    val clips: List<VideoClip> = emptyList(),
    val musicTracks: List<MusicTrack> = emptyList(),
    val output: OutputSettings = OutputSettings(),
    // Session-only: a loaded project always owns its saved canvas, even when it has no clips.
    @kotlinx.serialization.Transient val matchFirstVideo: Boolean = false,
) {
    fun appendVideos(videos: List<VideoClip>, firstCanvas: Canvas?): Project {
        if (videos.isEmpty()) return this
        val canvas = if (matchFirstVideo && clips.isEmpty()) firstCanvas ?: output.canvas else output.canvas
        return copy(clips = clips + videos, output = output.copy(canvas = canvas), matchFirstVideo = false)
    }

    fun selectCanvas(canvas: Canvas) = copy(output = output.copy(canvas = canvas), matchFirstVideo = false)

    val durationMs: Long get() = FilmLayout(clips).durationMs

    fun validate() {
        require(schemaVersion == PROJECT_VERSION) { "Unsupported project version $schemaVersion. This app supports $PROJECT_VERSION." }
        require(id.matches(Regex("[a-zA-Z0-9-]{1,80}"))) { "Invalid project ID" }
        require(name.isNotBlank() && name.length <= 100) { "Project name must contain 1–100 characters" }
        require(clips.size <= 200) { "This version supports at most 200 clips" }
        require(clips.sumOf { it.captions.size } <= 5_000) { "At most 5,000 subtitles per project" }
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
            clip.transitionToNext.validate()
            Captions.validate(clip)
            clip.motion?.validate(clip.sourceDurationMs)
        }
        musicTracks.validateMusicTracks()
    }
}

object ProjectCodec {
    private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = false }
    fun encode(project: Project): String {
        project.validate()
        val text = json.encodeToString(Project.serializer(), project)
        require(text.toByteArray(Charsets.UTF_8).size <= 2_000_000) { "Project file exceeds the 2 MB limit" }
        return text
    }
    fun decode(text: String): Project {
        require(text.length <= 2_000_000) { "Project file exceeds the 2 MB limit" }
        val document = json.parseToJsonElement(text).jsonObject
        val version = if ("schemaVersion" !in document) 1 else
            requireNotNull(document["schemaVersion"]?.jsonPrimitive?.takeUnless { it.isString }?.intOrNull) { "Invalid project version" }
        require(version in 1..PROJECT_VERSION) { "Unsupported project version $version. This app supports $PROJECT_VERSION." }
        val musicMigrated = if (version < 5) migrateLegacyMusic(document) else document
        val migrated = if (version < PROJECT_VERSION) JsonObject(musicMigrated +
            ("schemaVersion" to JsonPrimitive(PROJECT_VERSION))) else musicMigrated
        return json.decodeFromJsonElement(Project.serializer(), migrated).also { it.validate() }
    }

    private fun migrateLegacyMusic(document: JsonObject): JsonObject {
        require("musicTracks" !in document) { "Ordered music requires schema 5" }
        val tracks = buildJsonArray {
            val legacy = document["music"]
            if (legacy != null && legacy != JsonNull) {
                val music = legacy.jsonObject
                require("id" !in music && "crossfadeToNextMs" !in music) { "Unexpected schema 5 fields in legacy music" }
                // The old format had exactly one music slot. Reopening unsaved legacy JSON must
                // yield the same ID; do not generate it from random defaults or local metadata.
                val key = "pocketcut:legacy-music:${document["id"]}:${music["uri"]}"
                val id = UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)).toString()
                add(JsonObject(music + ("id" to JsonPrimitive(id))))
            }
        }
        // Preserve all other fields for strict decoding, including legacy metadata defaults.
        return JsonObject(document - "music" + mapOf(
            "musicTracks" to tracks, "schemaVersion" to JsonPrimitive(PROJECT_VERSION),
        ))
    }
}
