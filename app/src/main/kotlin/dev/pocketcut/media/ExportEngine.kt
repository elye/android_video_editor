package dev.pocketcut.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.*
import dev.pocketcut.core.Project
import dev.pocketcut.core.newId
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*

@androidx.annotation.OptIn(UnstableApi::class)
class ExportEngine(private val context: Context) {
    /** Main-looper Transformer lifecycle; disk work is always dispatched to IO. */
    suspend fun export(project: Project, onProgress: (Int?, String) -> Unit): Uri = withContext(Dispatchers.Main.immediate) {
        val directory = File(context.cacheDir, "exports")
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create export cache" }
        val output = File(directory, "${newId()}.mp4")
        try {
            render(project, output, onProgress)
            onProgress(100, "Saving to Movies/PocketCut")
            publish(output, project.name)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { output.delete() }
        }
    }

    private suspend fun render(project: Project, output: File, onProgress: (Int?, String) -> Unit) = coroutineScope {
        val composition = CompositionFactory.create(project)
        var transformer: Transformer? = null
        val poller = launch {
            val holder = ProgressHolder()
            while (isActive) {
                delay(250)
                val available = transformer?.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE
                onProgress(if (available) holder.progress else null, "Rendering on device")
            }
        }
        try {
            suspendCancellableCoroutine<Unit> { continuation ->
                val instance = Transformer.Builder(context)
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
                continuation.invokeOnCancellation {
                    if (Looper.myLooper() == Looper.getMainLooper()) instance.cancel()
                    else Handler(Looper.getMainLooper()).post { instance.cancel() }
                }
                try { instance.start(composition, output.absolutePath) }
                catch (e: Exception) { if (continuation.isActive) continuation.resumeWithException(e) }
            }
        } finally {
            poller.cancel()
            transformer?.cancel()
        }
    }

    private suspend fun publish(file: File, projectName: String): Uri = withContext(Dispatchers.IO) {
        check(file.isFile && file.length() > 0) { "Encoder produced no output" }
        val resolver = context.contentResolver
        val safeName = projectName.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(60)
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$safeName-${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/PocketCut")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create an entry in Movies/PocketCut")
        try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            } ?: error("Cannot write to Movies/PocketCut")
            ensureActive()
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null) == 1) {
                "Cannot publish the exported video"
            }
            uri
        } catch (e: Exception) {
            // Only the new entry owned by this export is removed; never touch source media.
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }
}
