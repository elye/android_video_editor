package dev.pocketcut.core

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import java.util.Locale

/** Numbered, plain-text SubRip. Times are half-open intervals in the original source, not film time. */
object SubtitleFileCodec {
    const val MAX_BYTES = 256 * 1024
    private const val STAMP = "[0-9]{2}:[0-5][0-9]:[0-5][0-9],[0-9]{3}"
    private val timing = Regex("($STAMP)[ \\t]+-->[ \\t]+($STAMP)")

    /** Does not close [input]. No cues are returned until the entire stream passes validation. */
    fun read(input: InputStream, sourceDurationMs: Long): List<CaptionCue> {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES + 1 - bytes.size()))
            if (count < 0) break
            require(count > 0) { "Could not read the subtitle file" }
            require(bytes.size() + count <= MAX_BYTES) { "SRT exceeds 256 KiB" }
            bytes.write(buffer, 0, count)
        }
        val text = try {
            bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            throw IllegalArgumentException("SRT must use UTF-8 encoding")
        }
        val lines = text.removePrefix("\uFEFF").lineSequence().iterator()
        val result = mutableListOf<CaptionCue>()
        var previousEnd = 0L
        while (lines.hasNext()) {
            val index = lines.next().trim()
            if (index.isEmpty()) continue
            val number = result.size + 1
            require(number <= MAX_CAPTIONS_PER_CLIP) { "At most $MAX_CAPTIONS_PER_CLIP subtitles per clip" }
            require(index == number.toString()) { "Expected SRT cue number $number" }
            val match = if (lines.hasNext()) timing.matchEntire(lines.next().trim()) else null
            requireNotNull(match) { "Cue $number needs HH:MM:SS,mmm --> HH:MM:SS,mmm" }
            val start = millis(match.groupValues[1]); val end = millis(match.groupValues[2])
            checkRange(number, start, end, previousEnd, sourceDurationMs)
            val body = StringBuilder()
            while (lines.hasNext()) {
                val line = lines.next()
                if (line.isBlank()) break
                checkTextLine(number, line)
                if (body.isNotEmpty()) body.append('\n')
                require(body.length + line.length <= 160) { "Cue $number exceeds 160 characters" }
                body.append(line)
            }
            require(body.isNotEmpty()) { "Cue $number has no text" }
            result += CaptionCue(startMs = start, endMs = end, text = body.toString())
            previousEnd = end
        }
        require(result.isNotEmpty()) { "SRT contains no subtitles" }
        return result
    }

    /** All stored cues, even when hidden or outside the trim; IDs, visibility and style are not SRT fields. */
    fun write(clip: VideoClip): ByteArray {
        Captions.validate(clip)
        require(clip.captions.isNotEmpty()) { "There are no subtitles to export" }
        val output = buildString {
            clip.captions.forEachIndexed { index, cue ->
                val number = index + 1
                require(cue.endMs < 360_000_000L) { "Cue $number exceeds the two-digit SRT hour range" }
                cue.text.split('\n').forEach { checkTextLine(number, it) }
                appendLine(number)
                append(stamp(cue.startMs)).append(" --> ").appendLine(stamp(cue.endMs))
                appendLine(cue.text).append('\n')
            }
        }
        val bytes = try {
            output.encodeToByteArray(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            throw IllegalArgumentException("Subtitle text cannot be encoded as UTF-8")
        }
        require(bytes.size <= MAX_BYTES) { "SRT exceeds 256 KiB" }
        return bytes
    }

    private fun checkRange(number: Int, start: Long, end: Long, previousEnd: Long, duration: Long) {
        require(start >= previousEnd && end > start && end <= duration) {
            "Cue $number must be in order, not overlap, and end inside the original source"
        }
    }

    private fun checkTextLine(number: Int, line: String) {
        require(line.isNotBlank() && line.none { it.isISOControl() && it != '\t' }) {
            "Cue $number contains a blank line or unsupported control character"
        }
        require(!timing.matches(line.trim())) { "Cue $number contains a timing line in its text; separate cues with a blank line" }
    }

    private fun millis(s: String) = s.substring(0, 2).toLong() * 3_600_000 + s.substring(3, 5).toInt() * 60_000 +
        s.substring(6, 8).toInt() * 1_000 + s.substring(9, 12).toInt()

    private fun stamp(ms: Long) = String.format(Locale.ROOT, "%02d:%02d:%02d,%03d",
        ms / 3_600_000, ms / 60_000 % 60, ms / 1_000 % 60, ms % 1_000)
}
