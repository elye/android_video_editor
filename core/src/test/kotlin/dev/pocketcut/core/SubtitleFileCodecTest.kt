package dev.pocketcut.core

import java.io.ByteArrayInputStream
import kotlin.test.*
import org.junit.Test

class SubtitleFileCodecTest {
    private val timing = "00:00:01,001 --> 00:00:02,002"
    private val first = "1\n$timing\nfirst\n"
    private fun read(text: String, duration: Long = 10_000) = SubtitleFileCodec.read(text.byteInputStream(), duration)
    private fun clip(cues: List<CaptionCue>) = VideoClip(uri = "content://video", name = "Video", sourceDurationMs = 7_200_000,
        trimStartMs = 4000, trimEndMs = 10_000, speed = 2f, captions = cues, captionsEnabled = false)

    @Test fun `round trip preserves all source intervals multiline text and unicode but not internal IDs`() {
        val input = "\uFEFF1\r\n$timing\r\n 界 \r\nA🙂\r\n\r\n2\r\n01:09:59,999 --> 01:10:00,000\r\nLater"
        val expected = "1\n$timing\n 界 \nA🙂\n\n2\n01:09:59,999 --> 01:10:00,000\nLater\n\n"
        val cues = read(input, 7_200_000)
        assertEquals(1_001L, cues.first().startMs)
        assertEquals(2_002L, cues.first().endMs)
        assertEquals(4_199_999L, cues.last().startMs)
        assertEquals(4_200_000L, cues.last().endMs)
        assertEquals(" 界 \nA🙂", cues.first().text)
        assertContentEquals(expected.encodeToByteArray(), SubtitleFileCodec.write(clip(cues)))
        val restored = read(expected, 7_200_000)
        assertEquals(cues, restored.mapIndexed { i, cue -> cue.copy(id = cues[i].id) })
        assertNotEquals(cues.first().id, restored.first().id)
    }

    @Test fun `adjacent cues and exact source boundaries are valid`() {
        val text = "1\n00:00:00,000 --> 00:00:00,001\na\n\n2\n00:00:00,001 --> 00:00:10,000\nb"
        assertEquals(listOf(0L, 1L), read(text).map { it.startMs })
    }

    @Test fun `bad blocks late errors overflow and unordered or overlapping intervals reject entire file`() {
        val suffix = "2\n00:00:02,002 --> 00:00:03,003\nnext"
        listOf("", "\uFEFF\n", "1", first.replace("1\n", "0\n"), first.replace(",001", ".001"),
            first.replace(":01,001", ":60,001"), first.replace("00:00:01", "00:60:01"), first.replace("-->", "->"),
            first.replace("first", "  "), first.replace("first", "a\u0000b"), first.replace("first", "x".repeat(161)),
            first + suffix, first + "\n" + suffix.replaceFirst("2\n", "5\n"), first + "\n" + suffix.replace("next", ""),
            first + "\n" + suffix.replace("02,002", "02,001"), first + "\n" + suffix.replace("03,003", "02,002"),
            first + "\n" + suffix.replace("03,003", "01,000"), first + "\n" + suffix.replace("03,003", "10,001"),
            first + "\n2\n00:00:00,000 --> 00:00:00,600\nunordered")
            .forEach { assertFailsWith<IllegalArgumentException>(it) { read(it) } }
    }

    @Test fun `byte and count limits include the boundary but reject a single excess byte or cue`() {
        val exact = first.toByteArray() + ByteArray(SubtitleFileCodec.MAX_BYTES - first.toByteArray().size) { 32 }
        assertEquals(1, SubtitleFileCodec.read(exact.inputStream(), 10_000).size)
        val over = ByteArrayInputStream(exact + ByteArray(1000))
        assertFailsWith<IllegalArgumentException> { SubtitleFileCodec.read(over, 10_000) }
        assertEquals(999, over.available(), "Reader must stop after detecting the first excess byte")
        val cues = List(MAX_CAPTIONS_PER_CLIP) { CaptionCue(startMs = it.toLong(), endMs = it + 1L, text = "界".repeat(160)) }
        val atLimit = SubtitleFileCodec.write(clip(cues))
        assertEquals(500, SubtitleFileCodec.read(atLimit.inputStream(), 1000).size)
        val tooMany = atLimit + "501\n00:00:00,500 --> 00:00:00,501\nadditional\n".encodeToByteArray()
        assertFailsWith<IllegalArgumentException> { SubtitleFileCodec.read(tooMany.inputStream(), 1000) }
    }

    @Test fun `invalid encoding and unrepresentable SRT text fail instead of silently changing text`() {
        val invalid = "1\n$timing\n".encodeToByteArray() + byteArrayOf(0xc3.toByte(), 0x28)
        assertFailsWith<IllegalArgumentException> { SubtitleFileCodec.read(invalid.inputStream(), 10_000) }
        val cue = read(first).single()
        listOf("one\n\ntwo", "one\n", "\none", "\uD800", "a\rb", "a\u0000b", timing).forEach { bad ->
            assertFailsWith<IllegalArgumentException> { SubtitleFileCodec.write(clip(listOf(cue.copy(text = bad)))) }
        }
        assertFailsWith<IllegalArgumentException> { SubtitleFileCodec.write(clip(emptyList())) }
    }
}
