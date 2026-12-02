package dev.pocketcut.data

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.util.AtomicFile
import dev.pocketcut.core.DEFAULT_PROJECT_NAME
import dev.pocketcut.core.Project
import dev.pocketcut.core.ProjectCodec
import dev.pocketcut.core.newId
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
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
data class SavedProjectWrite(val project: Project, val row: SavedProject)

/** A confirmation for one specific file revision, not a path supplied by a caller. */
class ProjectDeleteToken internal constructor(
    val target: SavedProject,
    private val base: File,
    private val device: Long,
    private val inode: Long,
    private val digest: ByteArray,
) {
    internal fun matches(current: ProjectDeleteToken): Boolean = target == current.target && base == current.base &&
        device == current.device && inode == current.inode && digest.contentEquals(current.digest)
}

sealed interface ProjectSaveResult {
    data class Saved(val project: Project) : ProjectSaveResult
    /** The editor's own persisted snapshot takes precedence over any requested name. */
    data class Existing(val project: Project, val row: SavedProject, val suggestedName: String) : ProjectSaveResult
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
        offerActions: Boolean = false,
    ): ProjectSaveResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val sourceFile = file(project.id)
            val own = if (offerActions && directoryExists()) {
                check(!hasSidecar(sourceFile)) { "This project has an incomplete save. Check its files before saving." }
                if (entry(sourceFile) == null) null else decode(sourceFile, readText(sourceFile))
            } else null
            // An unusable name draft must not prevent actions on the already-saved ID.
            val requested = if (own == null) checkedName(requestedName)
                else requestedName.trim().takeIf { it.length <= 100 } ?: own.name.trim()
            val saved = listLocked(excludingId = own?.id).projects
            val names = saved.mapTo(sortedSetOf(String.CASE_INSENSITIVE_ORDER)) { it.name.trim() }
            if (own != null) {
                names.add(own.name.trim())
                val suggestion = availableName(requested.ifEmpty { DEFAULT_PROJECT_NAME }, names)
                return@withLock ProjectSaveResult.Existing(own, own.row(sourceFile), suggestion)
            }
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
                while (entry(target) != null || hasSidecar(target)) target = file(newId())
                target.nameWithoutExtension
            }
            val snapshot = project.copy(id = id, name = name)
            write(snapshot)
            ProjectSaveResult.Saved(snapshot)
        }
    }

    /** Save changes is bound to the reviewed id and title, never to a typed name matching another file. */
    suspend fun updateExisting(edits: Project, options: ProjectSaveResult.Existing): Project = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(edits.id == options.project.id && directoryExists()) { "The active save has changed. Tap Save again." }
            val base = file(edits.id)
            check(!hasSidecar(base) && entry(base) != null && read(base) == options.project) {
                "The saved project changed. Tap Save again to review it."
            }
            edits.copy(name = options.project.name).also(::write)
        }
    }

    /** Atomically rename the active save and persist its latest editor snapshot. */
    suspend fun renameAndSave(edits: Project, expected: Project, target: SavedProject, requestedName: String): SavedProjectWrite =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                check(edits.id == target.id && expected.id == target.id && directoryExists()) {
                    "This saved project changed. Reopen Rename and try again."
                }
                val base = file(target.id)
                check(!hasSidecar(base) && entry(base) != null && read(base) == expected && expected.row(base) == target) {
                    "This saved project changed. Reopen Rename and try again."
                }
                val requested = checkedName(requestedName)
                val occupied = listLocked(excludingId = target.id).projects
                    .mapTo(sortedSetOf(String.CASE_INSENSITIVE_ORDER)) { it.name.trim() }
                val name = requested.ifEmpty { availableName(DEFAULT_PROJECT_NAME, occupied) }
                require(name !in occupied) { "A saved project already uses “$name”. Choose a different name." }
                val saved = edits.copy(id = target.id, name = name)
                write(saved)
                SavedProjectWrite(saved, saved.row(base))
            }
        }

    suspend fun rename(target: SavedProject, requestedName: String): SavedProject = withContext(Dispatchers.IO) {
        mutex.withLock {
            val requested = checkedName(requestedName)
            val base = file(target.id)
            check(directoryExists()) { "This saved project is missing. Refresh the project list." }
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

    suspend fun prepareDelete(target: SavedProject): ProjectDeleteToken = withContext(Dispatchers.IO) {
        mutex.withLock { inspectDelete(target) }
    }

    suspend fun delete(token: ProjectDeleteToken): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(token.matches(inspectDelete(token.target))) { "This saved project changed. Reopen Delete and try again." }
            // AtomicFile.delete() would also remove recovery files. Unlink only the validated JSON.
            Files.delete(file(token.target.id).toPath())
        }
    }

    private fun inspectDelete(target: SavedProject): ProjectDeleteToken {
        val base = file(target.id)
        check(directoryExists()) { "This saved project is missing. Refresh the project list." }
        check(!hasSidecar(base)) { "This project has an incomplete save. Check its files before deleting." }
        val stat = checkNotNull(entry(base)) { "This saved project is missing. Refresh the project list." }
        val bytes = readBytes(base, stat)
        val current = decode(base, bytes.decodeToString(throwOnInvalidSequence = true)).row(base)
        check(current == target) { "This saved project changed. Reopen Delete and try again." }
        return ProjectDeleteToken(current, base, stat.st_dev, stat.st_ino, MessageDigest.getInstance("SHA-256").digest(bytes))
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
        mutex.withLock {
            check(directoryExists()) { "This saved project is missing. Refresh the project list." }
            read(file(id))
        }
    }

    suspend fun list(): ProjectListing = withContext(Dispatchers.IO) {
        mutex.withLock { listLocked() }
    }

    private fun listLocked(excludingId: String? = null): ProjectListing {
        if (!directoryExists()) return ProjectListing(emptyList(), 0)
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
                project.row(committedFile(base))
            } catch (_: Exception) { failures++; null }
        }.sortedByDescending { it.modifiedAt }
        return ProjectListing(projects, failures)
    }

    private fun Project.row(source: File) = SavedProject(id, name, clips.size, source.lastModified())

    // lstat also sees dangling symlinks. Only ENOENT is evidence a path is free.
    private fun entry(path: File): StructStat? = try {
        Os.lstat(path.path)
    } catch (e: ErrnoException) {
        if (e.errno != OsConstants.ENOENT) throw e
        null
    }

    private fun directoryExists(): Boolean {
        val stat = entry(directory) ?: return false
        check(OsConstants.S_ISDIR(stat.st_mode)) { "Project storage is not a directory." }
        return true
    }

    private fun backup(base: File) = File(directory, "${base.name}.bak")
    private fun hasSidecar(base: File) = entry(backup(base)) != null || entry(File(directory, "${base.name}.new")) != null
    private fun committedFile(base: File) = backup(base).takeIf { entry(it) != null } ?: base

    // Match AtomicFile's legacy-backup precedence without openRead() renaming or deleting
    // either version just because a user listed projects or checked a proposed name.
    private fun read(base: File): Project = decode(base, readText(committedFile(base)))

    private fun decode(base: File, text: String): Project = ProjectCodec.decode(text).also {
        require(it.id == base.nameWithoutExtension) { "Project ID does not match its file" }
    }

    private fun readText(source: File): String = readBytes(source).decodeToString(throwOnInvalidSequence = true)

    private fun readBytes(source: File, stat: StructStat? = entry(source)): ByteArray {
        check(stat != null && OsConstants.S_ISREG(stat.st_mode)) { "Expected a regular saved project file." }
        return Files.newInputStream(source.toPath(), LinkOption.NOFOLLOW_LINKS).use { stream ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                require(bytes.size() + count <= MAX_PROJECT_BYTES) { "Project file exceeds the 2 MB limit" }
                bytes.write(buffer, 0, count)
            }
            bytes.toByteArray()
        }
    }
}
