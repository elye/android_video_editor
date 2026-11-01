package dev.pocketcut.speech

import android.app.ActivityManager
import android.content.Context
import dev.pocketcut.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.vosk.LibVosk
import org.vosk.Model
import org.vosk.Recognizer

class LocalCaptionTranscriber(private val context: Context) {
    suspend fun transcribe(clip: VideoClip, progress: (Int?, String) -> Unit): List<CaptionCue> = withContext(Dispatchers.Default) {
        require(clip.sourceSpanMs <= MAX_TRANSCRIPTION_MS) { "Trim to 10 minutes or less before generating subtitles" }
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        require(!memory.lowMemory && memory.availMem >= 400L * 1024 * 1024) { "Local transcription needs about 400 MB of available memory. Close other apps and try again." }
        val directory = OfflineSpeechModel(context).prepare { progress(it, "Preparing bundled English model") }
        currentCoroutineContext().ensureActive()
        progress(null, "Loading offline speech recognizer")
        try {
            LibVosk.vosk_set_log_level(-1)
            Model(directory.absolutePath).use { model ->
                currentCoroutineContext().ensureActive()
                Recognizer(model, 16_000f).use { recognizer ->
                    recognizer.setWords(true)
                    val words = mutableListOf<RecognizedWord>()
                    fun append(result: String) {
                        words.addAll(SpeechResultParser.words(result))
                        require(words.size <= 10_000) { "Too much speech; trim a shorter range" }
                    }
                    VideoSpeechDecoder(context).decode(clip, { progress(it, "Transcribing English speech on this device") }) { bytes, count ->
                        if (recognizer.acceptWaveForm(bytes, count)) append(recognizer.result)
                    }
                    currentCoroutineContext().ensureActive()
                    append(recognizer.finalResult)
                    CaptionBuilder.fromWords(words, clip.trimStartMs, clip.trimEndMs)
                }
            }
        } catch (e: LinkageError) {
            throw IllegalStateException("The offline speech engine could not load on this device's CPU architecture", e)
        }
    }
}
