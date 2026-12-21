package dev.pocketcut.media

import android.content.Context
import dev.pocketcut.core.MediaKind
import dev.pocketcut.core.VideoClip
import dev.pocketcut.core.WaveformAccumulator
import dev.pocketcut.core.WaveformEnvelope
import dev.pocketcut.speech.VideoSpeechDecoder
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface WaveformResult {
    data class Decoded(val envelope: WaveformEnvelope) : WaveformResult
    data object NoTrack : WaveformResult
    data object EmptyTrim : WaveformResult
    data class Unavailable(val reason: String) : WaveformResult
}

/** Shares the caption decoder's trim/gap logic, not the speech model. Never writes media. */
internal object WaveformReader {
    // Rapid clip switches must not accumulate codecs while earlier loads are releasing theirs.
    private val decoderSlot = Mutex()

    suspend fun read(context: Context, clip: VideoClip): WaveformResult = withContext(Dispatchers.IO) {
        if (clip.mediaKind == MediaKind.IMAGE) return@withContext WaveformResult.NoTrack
        if (clip.sourceSpanMs !in 1..WaveformAccumulator.MAX_DURATION_MS) {
            return@withContext WaveformResult.Unavailable("Choose a trim of 10 minutes or less to load a waveform.")
        }
        try {
            withTimeoutOrNull(90_000L) {
                decoderSlot.withLock {
                    val bins = WaveformAccumulator(clip.trimStartMs, clip.trimEndMs)
                    VideoSpeechDecoder(context).decode(clip, onProgress = {}, consume = bins::accept)
                    bins.finish()?.let { WaveformResult.Decoded(it) } ?: WaveformResult.EmptyTrim
                }
            } ?: WaveformResult.Unavailable("Reading the audio timed out. Try a shorter trim.")
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            WaveformResult.Unavailable("Access to this source was lost. Select the local file again.")
        } catch (_: FileNotFoundException) {
            WaveformResult.Unavailable("The source file could not be opened. Check that it is still available.")
        } catch (e: Exception) {
            // The shared decoder currently uses these diagnostics rather than typed no-audio results.
            when (e.message) {
                "This video has no audio track to transcribe" -> WaveformResult.NoTrack
                "No audio samples exist in this trimmed range" -> WaveformResult.EmptyTrim
                else -> WaveformResult.Unavailable("Couldn’t read this audio. Check the source file or try a shorter trim.")
            }
        }
    }
}
