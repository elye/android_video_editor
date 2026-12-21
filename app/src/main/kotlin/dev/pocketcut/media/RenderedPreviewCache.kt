package dev.pocketcut.media

import android.content.Context
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import dev.pocketcut.core.DEFAULT_PROJECT_NAME
import dev.pocketcut.core.Project
import dev.pocketcut.core.newId
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*

/** One private render, retained only while its consumer is alive. Never publishes to MediaStore. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class RenderedPreviewCache(
    private val context: Context,
    private val transformerBuilder: () -> Transformer.Builder = { Transformer.Builder(context) },
) {
    companion object {
        /** Editor labels and viewport/selection state do not change rendered pixels or audio. */
        fun snapshot(project: Project): Project = project.copy(
            name = DEFAULT_PROJECT_NAME,
            clips = project.clips.map { it.copy(name = "") },
            musicTracks = project.musicTracks.map { it.copy(name = "") },
            matchFirstVideo = false,
        )
    }

    suspend fun <T> withPreview(
        project: Project,
        onProgress: (Int?) -> Unit = {},
        onPictureAspect: ((String, Float) -> Unit)? = null,
        use: suspend (File) -> T,
    ): T = withContext(Dispatchers.Main.immediate) {
        val directory = File(context.cacheDir, "film-previews/${newId()}")
        check(directory.mkdirs()) { "Cannot create film preview cache" }
        val output = File(directory, "preview.mp4")
        var transformer: Transformer? = null
        try {
            val composition = CompositionFactory.create(project, onPictureAspect)
            coroutineScope {
                val poller = launch {
                    val progress = ProgressHolder()
                    while (isActive) {
                        delay(250)
                        val available = transformer?.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE
                        onProgress(if (available) progress.progress else null)
                    }
                }
                try {
                    suspendCancellableCoroutine<Unit> { continuation ->
                        val instance = transformerBuilder()
                            .setVideoMimeType(MimeTypes.VIDEO_H264)
                            .setAudioMimeType(MimeTypes.AUDIO_AAC)
                            .addListener(object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                    if (continuation.isActive) continuation.resume(Unit)
                                }
                                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                    if (continuation.isActive) continuation.resumeWithException(exportException)
                                }
                            }).build()
                        transformer = instance
                        try {
                            instance.start(composition, output.absolutePath)
                            onProgress(null)
                        } catch (e: Exception) { if (continuation.isActive) continuation.resumeWithException(e) }
                    }
                } finally {
                    poller.cancel()
                    // This scope resumes on the main looper even when cancelled from another thread.
                    transformer?.cancel()
                    transformer = null
                }
            }
            ensureActive()
            check(output.isFile && output.length() > 0) { "Encoder produced no preview" }
            use(output)
        } finally {
            transformer?.cancel()
            withContext(NonCancellable + Dispatchers.IO) {
                output.delete()
                directory.delete()
            }
        }
    }
}
