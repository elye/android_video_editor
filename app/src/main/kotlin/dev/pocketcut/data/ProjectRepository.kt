package dev.pocketcut.data

import android.content.Context
import android.util.AtomicFile
import dev.pocketcut.core.DEFAULT_PROJECT_NAME
import dev.pocketcut.core.Project
import dev.pocketcut.core.ProjectCodec
import dev.pocketcut.core.newId
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.CharacterCodingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

data class SavedProject(val id: String, val name: String, val clips: Int, val modifiedAt: Long)
data class ProjectListing(val projects: List<SavedProject>, val unreadableCount: Int)

sealed interface ProjectSaveResult {
    data class Saved(val project: Project) : ProjectSaveResult
    /** A null existing project means this name cannot be safely overwritten. */
    data class Conflict(val name: String, val existing: Project?, val suggestedName: String) : ProjectSaveResult
}

class ProjectRepository(context: Context) {
    private val directory = File(context.filesDir, "projects")

    private companion object {
        // AtomicFile itself does not serialize readers or writers, including other repository instances.
        val mutex = Mutex()
        val validId = Regex("[a-zA-Z0-9-]{1,80}")
        const val MAX_PROJECT_BYTES = 2_000_000
    }

    private fun file(id: String): File {
        require(id.matches(validId)) { "Invalid project ID" }
        return File(directory, "$id.json")
    }

    suspend fun save(
        project: Project,
        requestedName: String = project.name,
        overwrite: Project? = null,
    ): ProjectSaveResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val sourceFile = file(project.id)
            val requested = checkedName(requestedName)
            val saved = listLocked().projects
            val names = saved.mapTo(sortedSetOf(String.CASE_INSENSITIVE_ORDER)) { it.name.trim() }
            val name = requested.ifEmpty { availableName(DEFAULT_PROJECT_NAME, names) }
            val matches = saved.filter { it.name.trim().equals(name, ignoreCase = true) }
            val id = if (matches.isNotEmpty()) {
                val candidate = matches.firstOrNull { it.id == project.id } ?: matches.singleOrNull()
                val existing = candidate?.let {
                    val base = file(it.id)
                    // A partial transaction can contain two different versions. Do not discard either one.
                    if (hasSidecar(base)) null else read(base)
                }
                if (existing == null || existing != overwrite?.copy(matchFirstVideo = false)) {
                    return@withLock ProjectSaveResult.Conflict(name, existing, availableName(name, names))
                }
                existing.id
            } else {
                check(overwrite == null) { "The saved project changed or no longer exists. Choose a name again." }
                var target = sourceFile
                while (target.exists() || hasSidecar(target)) target = file(newId())
                target.nameWithoutExtension
            }
            val snapshot = project.copy(id = id, name = name)
            write(snapshot)
            ProjectSaveResult.Saved(snapshot)
        }
    }

    suspend fun rename(target: SavedProject, requestedName: String): SavedProject = withContext(Dispatchers.IO) {
        mutex.withLock {
            val requested = checkedName(requestedName)
            val base = file(target.id)
            check(!hasSidecar(base)) { "This project has an incomplete save. Check its files before renaming." }
            check(base.isFile) { "This saved project is missing. Refresh the project list." }
            val (text, current) = try {
                val source = readText(base)
                source to decode(base, source)
            } catch (e: Exception) {
                throw IllegalStateException("Cannot read this saved project. Check its file before renaming.", e)
            }
            check(current.name == target.name) { "This project's name has changed. Reopen Rename and try again." }
            val occupied = listLocked(excludingId = target.id).projects
                .mapTo(sortedSetOf(String.CASE_INSENSITIVE_ORDER)) { it.name.trim() }
            val name = requested.ifEmpty { availableName(DEFAULT_PROJECT_NAME, occupied) }
            require(name !in occupied) { "A saved project already uses “$name”. Choose a different name." }
            if (name != current.name) {
                // Re-encoding current would migrate a legacy file and materialize absent defaults.
                val document = Json.parseToJsonElement(text).jsonObject
                val renamed = JsonObject(document + ("name" to JsonPrimitive(name)))
                val bytes = try {
                    renamed.toString().encodeToByteArray(throwOnInvalidSequence = true)
                } catch (e: CharacterCodingException) {
                    throw IllegalArgumentException("Cannot rename a project with invalid Unicode. Check the name and saved text.", e)
                }
                require(bytes.size <= MAX_PROJECT_BYTES) { "Renamed project exceeds the 2 MB limit. Choose a shorter name." }
                writeAtomic(base, bytes)
                check(base.isFile && !hasSidecar(base)) { "The rename did not finish. Check the saved file." }
            }
            SavedProject(current.id, name, current.clips.size, base.lastModified())
        }
    }

    private fun checkedName(requested: String): String = requested.trim().also {
        require(it.length <= 100) { "Project name must be at most 100 characters" }
    }

    private fun availableName(base: String, names: Set<String>): String {
        if (base !in names) return base
        var number = 2
        while (true) {
            val suffix = " $number"
            val prefix = base.take(100 - suffix.length).trimEnd().dropLastWhile { it.isHighSurrogate() }
            val candidate = prefix + suffix
            if (candidate !in names) return candidate
            number++
        }
    }

    private fun write(project: Project) {
        val bytes = ProjectCodec.encode(project).toByteArray(Charsets.UTF_8)
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create project storage" }
        writeAtomic(file(project.id), bytes)
    }

    private fun writeAtomic(base: File, bytes: ByteArray) {
        val atomic = AtomicFile(base)
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }

    suspend fun load(id: String): Project = withContext(Dispatchers.IO) {
        mutex.withLock { read(file(id)) }
    }

    suspend fun list(): ProjectListing = withContext(Dispatchers.IO) {
        mutex.withLock { listLocked() }
    }

    private fun listLocked(excludingId: String? = null): ProjectListing {
        if (!directory.exists()) return ProjectListing(emptyList(), 0)
        val entries = checkNotNull(directory.list()) { "Cannot list project storage" }
        // A legacy AtomicFile may have only its committed .bak after a crash. A lone .new
        // is not a committed save. Reserve its ID in save(), but do not offer it for opening.
        val baseNames = entries.map { it.removeSuffix(".bak") }.filter { it.endsWith(".json") }.distinct()
        var failures = 0
        val projects = baseNames.mapNotNull { name ->
            val base = File(directory, name)
            if (base.nameWithoutExtension == excludingId) return@mapNotNull null
            try {
                val project = read(base)
                SavedProject(project.id, project.name, project.clips.size, committedFile(base).lastModified())
            } catch (_: Exception) { failures++; null }
        }.sortedByDescending { it.modifiedAt }
        return ProjectListing(projects, failures)
    }

    private fun backup(base: File) = File(directory, "${base.name}.bak")
    private fun hasSidecar(base: File) = backup(base).exists() || File(directory, "${base.name}.new").exists()
    private fun committedFile(base: File) = backup(base).takeIf { it.exists() } ?: base

    // Match AtomicFile's legacy-backup precedence without openRead() renaming or deleting
    // either version just because a user listed projects or checked a proposed name.
    private fun read(base: File): Project = decode(base, readText(committedFile(base)))

    private fun decode(base: File, text: String): Project = ProjectCodec.decode(text).also {
        require(it.id == base.nameWithoutExtension) { "Project ID does not match its file" }
    }

    private fun readText(source: File): String = source.inputStream().use { stream ->
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= MAX_PROJECT_BYTES) { "Project file exceeds the 2 MB limit" }
            bytes.write(buffer, 0, count)
        }
        bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
    }
}
