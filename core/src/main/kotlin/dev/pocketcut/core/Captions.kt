package dev.pocketcut.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.math.roundToLong

const val MAX_CAPTIONS_PER_CLIP = 500
const val MAX_TRANSCRIPTION_MS = 600_000L

/** Original-source coordinates survive trimming, splits, duplication and speed changes. */
@Serializable
data class CaptionCue(val id: String = newId(), val startMs: Long, val endMs: Long, val text: String)

@Serializable
data class CaptionStyle(val fontSize: Float = 36f, val verticalPosition: Float = -0.85f)

object Captions {
    fun validate(clip: VideoClip) {
        require(clip.captions.size <= MAX_CAPTIONS_PER_CLIP) { "At most $MAX_CAPTIONS_PER_CLIP subtitles per clip" }
        require(clip.captions.map { it.id }.distinct().size == clip.captions.size) { "Duplicate subtitle IDs" }
        var previousEnd = 0L
        clip.captions.forEach {
            require(it.id.isNotBlank()) { "Missing subtitle ID" }
            require(it.startMs >= previousEnd && it.endMs > it.startMs && it.endMs <= clip.sourceDurationMs) { "Subtitle times must be ordered, non-overlapping and inside the source" }
            require(it.text.isNotBlank() && it.text.length <= 160) { "Subtitle text must contain 1–160 characters" }
            previousEnd = it.endMs
        }
        require(clip.captionStyle.fontSize.isFinite() && clip.captionStyle.fontSize in 16f..64f) { "Subtitle size must be between 16 and 64" }
        require(clip.captionStyle.verticalPosition.isFinite() && clip.captionStyle.verticalPosition in -0.9f..0.8f) { "Subtitle position is out of range" }
    }
}

data class RecognizedWord(val startMs: Long, val endMs: Long, val text: String)

/** Vosk result timestamps are seconds from the beginning of the supplied PCM stream. */
object SpeechResultParser {
    fun words(result: String): List<RecognizedWord> {
        require(result.length <= 1_000_000) { "Speech result is too large" }
        val objectValue = Json.parseToJsonElement(result).jsonObject
        val entries = objectValue["result"]?.jsonArray
        if (entries == null) {
            require(objectValue["text"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) { "Speech engine returned text without word timings" }
            return emptyList()
        }
        require(entries.size <= 10_000) { "Too many recognized words" }
        return entries.map {
            val word = it.jsonObject
            val start = requireNotNull(word["start"]?.jsonPrimitive?.doubleOrNull)
            val end = requireNotNull(word["end"]?.jsonPrimitive?.doubleOrNull)
            val text = requireNotNull(word["word"]?.jsonPrimitive?.contentOrNull).trim()
            require(start.isFinite() && end.isFinite() && start >= 0 && end > start && end <= 86_400) { "Invalid speech timestamps" }
            require(text.isNotBlank() && text.length <= 80) { "Invalid recognized word" }
            RecognizedWord((start * 1_000).roundToLong(), (end * 1_000).roundToLong(), text)
        }
    }
}

object CaptionBuilder {
    fun fromWords(words: List<RecognizedWord>, sourceStartMs: Long, sourceEndMs: Long): List<CaptionCue> {
        require(sourceStartMs >= 0 && sourceEndMs > sourceStartMs)
        require(words.size <= 10_000) { "Too much speech; trim a shorter range" }
        val result = mutableListOf<CaptionCue>()
        val group = mutableListOf<RecognizedWord>()
        fun flush() {
            if (group.isNotEmpty()) {
                result.add(CaptionCue(startMs = group.first().startMs, endMs = group.last().endMs, text = group.joinToString(" ") { it.text }))
                group.clear()
            }
        }
        var previousEnd = sourceStartMs
        words.forEach { word ->
            require(word.startMs >= 0 && word.endMs >= word.startMs && word.text.isNotBlank() && word.text.length <= 80)
            val start = maxOf(sourceStartMs + word.startMs, previousEnd)
            val end = minOf(sourceStartMs + word.endMs, sourceEndMs)
            if (end <= start) return@forEach
            val normalized = word.copy(startMs = start, endMs = end)
            if (group.isNotEmpty() && (group.size >= 6 || end - group.first().startMs > 3_500 ||
                start - group.last().endMs > 600 || group.sumOf { it.text.length + 1 } + word.text.length > 42)) flush()
            group.add(normalized)
            previousEnd = end
        }
        flush()
        require(result.size <= MAX_CAPTIONS_PER_CLIP) { "Too many subtitles; trim a shorter clip and try again" }
        return result
    }
}

data class PositionedCaption(val startMs: Double, val endMs: Double, val text: String, val style: CaptionStyle)

/** Shared by preview and export. Lookup is stateless and handles backward seeks. */
class CaptionTimeline(project: Project) {
    val clipStartsMs: List<Double>
    val cues: List<PositionedCaption>
    init {
        var position = 0.0
        clipStartsMs = project.clips.map { clip -> position.also { position += clip.outputDurationExactMs } }
        cues = project.clips.flatMapIndexed { index, clip ->
            if (!clip.captionsEnabled) emptyList() else clip.captions.mapNotNull { cue ->
                val start = maxOf(cue.startMs, clip.trimStartMs)
                val end = minOf(cue.endMs, clip.trimEndMs)
                if (end <= start) null else PositionedCaption(
                    clipStartsMs[index] + (start - clip.trimStartMs) / clip.speed.toDouble(),
                    clipStartsMs[index] + (end - clip.trimStartMs) / clip.speed.toDouble(), cue.text, clip.captionStyle,
                )
            }
        }
    }
    fun at(projectPositionMs: Double): PositionedCaption? {
        var low = 0; var high = cues.lastIndex; var found = -1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (cues[middle].startMs <= projectPositionMs) { found = middle; low = middle + 1 } else high = middle - 1
        }
        return cues.getOrNull(found)?.takeIf { projectPositionMs < it.endMs }
    }
}
