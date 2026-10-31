package dev.pocketcut.data

import android.content.Context
import android.util.AtomicFile
import dev.pocketcut.core.Project
import dev.pocketcut.core.ProjectCodec
import java.io.File
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SavedProject(val id: String, val name: String, val clips: Int, val modifiedAt: Long)
data class ProjectListing(val projects: List<SavedProject>, val unreadableCount: Int)

class ProjectRepository(context: Context) {
    private val directory = File(context.filesDir, "projects")
    private val mutex = Mutex()
    private fun file(id: String): File {
        require(id.matches(Regex("[a-zA-Z0-9-]{1,80}"))) { "Invalid project ID" }
        return File(directory, "$id.json")
    }

    suspend fun save(project: Project) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val bytes = ProjectCodec.encode(project).toByteArray(Charsets.UTF_8)
            check(directory.isDirectory || directory.mkdirs()) { "Cannot create project storage" }
            val atomic = AtomicFile(file(project.id))
            val stream = atomic.startWrite()
            try {
                stream.write(bytes)
                atomic.finishWrite(stream)
            } catch (e: Exception) {
                atomic.failWrite(stream)
                throw e
            }
        }
    }

    suspend fun load(id: String): Project = withContext(Dispatchers.IO) {
        mutex.withLock { read(file(id)) }
    }

    suspend fun list(): ProjectListing = withContext(Dispatchers.IO) {
        mutex.withLock {
            var failures = 0
            val projects = directory.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { file ->
                try {
                    val project = read(file)
                    SavedProject(project.id, project.name, project.clips.size, file.lastModified())
                } catch (_: Exception) { failures++; null }
            }.sortedByDescending { it.modifiedAt }
            ProjectListing(projects, failures)
        }
    }

    private fun read(file: File): Project = AtomicFile(file).openRead().use { stream ->
        // Bounded read also covers a recovered AtomicFile backup.
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= 2_000_000) { "Project file exceeds the 2 MB limit" }
            bytes.write(buffer, 0, count)
        }
        ProjectCodec.decode(bytes.toString("UTF-8"))
    }
}
