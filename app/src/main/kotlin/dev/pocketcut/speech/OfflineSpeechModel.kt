package dev.pocketcut.speech

import android.content.Context
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Copies bundled, pinned weights to a native-readable path. No network or user-media writes. */
class OfflineSpeechModel(private val context: Context) {
    companion object {
        const val MODEL_ID = "vosk-model-small-en-us-0.15"
        const val ARCHIVE_SHA256 = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
    }
    suspend fun prepare(onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val parent = File(context.noBackupFilesDir, "speech-models").apply { check(isDirectory || mkdirs()) }
        val directory = File(parent, MODEL_ID)
        val marker = File(directory, ".complete")
        if (marker.isFile && marker.readText() == ARCHIVE_SHA256 && File(directory, "am/final.mdl").isFile) return@withContext directory
        val manifest = context.assets.open("caption-model/manifest.json").bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        check(manifest.getValue("archiveSha256").jsonPrimitive.content == ARCHIVE_SHA256) { "Bundled speech model version mismatch" }
        val files = manifest.getValue("files").jsonArray
        check(files.size in 1..200)
        val staging = File(parent, "$MODEL_ID.staging")
        // Only this feature's own incomplete cache is cleaned; never user-selected media.
        if (staging.exists()) check(staging.deleteRecursively()) { "Cannot clean incomplete model cache" }
        check(staging.mkdirs()) { "Cannot create model cache" }
        try {
            files.forEachIndexed { index, item ->
                currentCoroutineContext().ensureActive()
                val entry = item.jsonObject
                val path = entry.getValue("path").jsonPrimitive.content
                require(!path.startsWith('/') && '\\' !in path && path.split('/').none { it == ".." || it.isEmpty() })
                val output = File(staging, path)
                check(output.canonicalPath.startsWith(staging.canonicalPath + File.separator))
                check(output.parentFile!!.isDirectory || output.parentFile!!.mkdirs())
                val expectedBytes = entry.getValue("bytes").jsonPrimitive.long
                check(expectedBytes in 0..100_000_000)
                val digest = MessageDigest.getInstance("SHA-256")
                var count = 0L
                context.assets.open("caption-model/$path").use { input ->
                    output.outputStream().use { target ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            count += read
                            check(count <= expectedBytes) { "Unexpected speech model file size" }
                            digest.update(buffer, 0, read); target.write(buffer, 0, read)
                        }
                    }
                }
                val hash = digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
                check(count == expectedBytes && hash == entry.getValue("sha256").jsonPrimitive.content) { "Bundled speech model checksum failed" }
                onProgress((index + 1) * 100 / files.size)
            }
            File(staging, ".complete").writeText(ARCHIVE_SHA256)
            currentCoroutineContext().ensureActive()
            if (directory.exists()) check(directory.deleteRecursively()) { "Cannot replace incomplete model cache" }
            check(staging.renameTo(directory)) { "Cannot activate speech model cache" }
            directory
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }
}
