package dev.pocketcut

import android.content.ContextWrapper
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.Canvas
import dev.pocketcut.core.DEFAULT_PROJECT_NAME
import dev.pocketcut.core.MusicTrack
import dev.pocketcut.core.PROJECT_VERSION
import dev.pocketcut.core.Project
import dev.pocketcut.core.ProjectCodec
import dev.pocketcut.core.VideoClip
import dev.pocketcut.data.ProjectRepository
import dev.pocketcut.data.ProjectSaveResult.Conflict
import dev.pocketcut.data.ProjectSaveResult.Existing
import dev.pocketcut.data.ProjectSaveResult.Saved
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProjectStorageActionsTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(app.cacheDir)
    private fun repository(root: File) = ProjectRepository(object : ContextWrapper(app) {
        override fun getFilesDir(): File = root
    })
    private val repo by lazy { repository(folder.root) }
    private val directory get() = folder.root.resolve("projects")
    private fun file(p: Project, suffix: String = "") = directory.resolve("${p.id}.json$suffix")
    private suspend fun row(p: Project) = repo.list().projects.single { it.id == p.id }

    private suspend fun rejected(reason: String, action: suspend () -> Unit) {
        assertNotNull("Must reject $reason", runCatching { action() }.exceptionOrNull())
    }

    @Test fun editorSaveOffersOwnSavedRowBeforeResolvingAnyTypedName() = runBlocking {
        val first = Project(name = "Film")
        val other = Project(name = "Elsewhere")
        assertEquals(Saved(first), repo.save(first, offerActions = true))
        assertEquals(Saved(other), repo.save(other, offerActions = true))
        assertEquals(other, (repo.save(Project(), " ELSEWHERE ", offerActions = true) as Conflict).existing)
        val edited = first.selectCanvas(Canvas.SQUARE)
        val source = row(first)
        val entries = listOf(file(first), file(other)).associateWith { it.readBytes() to it.lastModified() }
        for ((typed, suggestion) in listOf(
            " My copy " to "My copy", "Film" to "Film 2", "" to DEFAULT_PROJECT_NAME,
            "elseWHERE" to "elseWHERE 2", "x".repeat(101) to "Film 2",
        )) {
            assertEquals(Existing(first, source, suggestion), repo.save(edited, typed, offerActions = true))
        }
        // Even a supplied name-based overwrite confirmation cannot override an inspection request.
        assertTrue(repo.save(edited, other.name, overwrite = other, offerActions = true) is Existing)
        assertEquals(entries.keys, directory.listFiles()!!.toSet())
        entries.forEach { (f, prior) ->
            assertArrayEquals(prior.first, f.readBytes())
            assertEquals(prior.second, f.lastModified())
        }
        val untitled = (repo.save(Project(), " ", offerActions = true) as Saved).project
        assertEquals(DEFAULT_PROJECT_NAME, untitled.name)
        assertEquals("$DEFAULT_PROJECT_NAME 2", (repo.save(edited, " ", offerActions = true) as Existing).suggestedName)
    }

    @Test fun saveChangesUsesReviewedIdAndNameAndRefusesAnObsoleteVersion() = runBlocking {
        val p = Project(name = " Old title ")
        val other = Project(name = "Other")
        repo.save(other); file(p).writeText(ProjectCodec.encode(p)) // A legacy title with padding.
        val edits = p.selectCanvas(Canvas.PORTRAIT).copy(name = other.name)
        val options = repo.save(edits, offerActions = true) as Existing
        rejected("draft from a different project") { repo.updateExisting(other, options) }
        val updated = repo.updateExisting(edits, options)
        assertEquals(edits.copy(name = p.name), updated)
        rejected("obsolete Save changes choice") { repo.updateExisting(p, options) }
        assertEquals(updated, repo.load(p.id)); assertEquals(other, repo.load(other.id))
    }

    @Test fun renameAndSavePersistsLatestContentAndRejectsStaleOrConflictingTargets() = runBlocking {
        val original = Project(name = "Before")
        val collision = Project(name = "Taken")
        repo.save(original); repo.save(collision)
        val target = row(original)
        val expected = repo.load(original.id)
        val edits = expected.selectCanvas(Canvas.SQUARE).copy(name = "Untrusted draft title")
        val renamed = repo.renameAndSave(edits, expected, target, "After")
        assertEquals(edits.copy(id = original.id, name = "After"), renamed.project)
        assertEquals(renamed.project, repo.load(original.id))
        assertEquals("After", renamed.row.name)
        assertEquals(original.id, renamed.row.id)
        assertTrue(renamed.row.modifiedAt >= target.modifiedAt)
        rejected("obsolete rename-and-save source") { repo.renameAndSave(edits, original, target, "Stale") }
        rejected("name collision") { repo.renameAndSave(edits, expected, target, collision.name) }
        assertEquals(renamed.project, repo.load(original.id))
        assertEquals(collision, repo.load(collision.id))
        assertEquals(setOf(original.id, collision.id), repo.list().projects.map { it.id }.toSet())
    }

    @Test fun concurrentFirstEditorSavesOfOneIdCannotCreateTwoFiles() = runBlocking {
        val p = Project(name = "First")
        val gate = CompletableDeferred<Unit>()
        val requests = listOf("First", "Other").map { name ->
            async(Dispatchers.Default) {
                val instance = repository(folder.root)
                gate.await()
                instance.save(p, name, offerActions = true)
            }
        }
        gate.complete(Unit)
        val results = requests.awaitAll()
        val saved = results.filterIsInstance<Saved>().single().project
        val offered = results.filterIsInstance<Existing>().single()
        assertEquals(saved, offered.project)
        assertEquals(p.id, offered.row.id)
        assertEquals(repo.list().projects.single(), offered.row)
        assertEquals(listOf(file(p).name), directory.list()!!.toList())
    }

    @Test fun deleteRemovesOnlySelectedIdEvenWithDuplicateNamesAndReferencedMedia() = runBlocking {
        val video = folder.newFile("source.mp4")
        val music = folder.newFile("source.m4a")
        val export = folder.newFile("export.mp4")
        val selected = Project(name = "Duplicate", clips = listOf(
            VideoClip(uri = "content://fixture${video.absolutePath}", name = video.name, sourceDurationMs = 1000),
        ), musicTracks = listOf(MusicTrack(uri = "content://fixture${music.absolutePath}", name = music.name)))
        val twin = selected.copy(id = "other-project")
        repo.save(selected)
        file(twin).writeText(ProjectCodec.encode(twin))
        val unrelated = directory.resolve("keep-me.txt")
        for (f in listOf(video, music, export, unrelated)) f.writeText("fixture: ${f.name}")
        val sentinels = listOf(video, music, export, unrelated, file(twin)).associateWith { it.readBytes() }
        val token = repo.prepareDelete(row(selected))
        assertEquals(row(selected), token.target)
        repository(folder.root).delete(token)
        assertFalse(file(selected).exists())
        assertEquals(twin, repo.load(twin.id))
        assertEquals(listOf(twin.id), repo.list().projects.map { it.id })
        rejected("replayed confirmation for a missing ID") { repo.delete(token) }
        sentinels.forEach { (f, bytes) -> assertArrayEquals(bytes, f.readBytes()) }
    }

    @Test fun exactBytesMatterEvenWhenRowSizeTimestampAndDecodedProjectAreUnchanged() = runBlocking {
        val p = Project(name = "Stable")
        repo.save(p)
        val base = file(p)
        // Valid but different JSON bytes, not a change the model, row or file length can detect.
        val text = base.readText() + " "
        base.writeText(text)
        val original = row(p)
        val token = repo.prepareDelete(original)
        val changed = text.dropLast(1) + "\n"
        base.writeText(changed)
        assertTrue(base.setLastModified(original.modifiedAt))
        assertEquals(text.toByteArray().size.toLong(), base.length())
        assertEquals(original, row(p))
        assertEquals(p, repo.load(p.id))
        rejected("changed exact bytes") { repo.delete(token) }
        assertEquals(changed, base.readText())

        val refreshed = repo.prepareDelete(original)
        val moved = folder.root.resolve("prior-revision")
        assertTrue(base.renameTo(moved))
        base.writeBytes(moved.readBytes())
        assertTrue(base.setLastModified(original.modifiedAt))
        rejected("substituted file with identical bytes and metadata") { repo.delete(refreshed) }
        assertEquals(changed, base.readText())
    }

    @Test fun staleRowsAndTokensFromAnotherStorageRootCannotAuthorizeDeletion() = runBlocking {
        val p = Project(name = "Before")
        repo.save(p)
        val old = row(p)
        val token = repo.prepareDelete(old)
        val otherRoot = folder.newFolder("other-root")
        val elsewhere = repository(otherRoot)
        elsewhere.save(p)
        val copy = otherRoot.resolve("projects/${p.id}.json")
        assertTrue(copy.setLastModified(old.modifiedAt))
        assertEquals(old, elsewhere.list().projects.single())
        rejected("token prepared for a different file") { elsewhere.delete(token) }
        val renamed = repo.rename(old, "After")
        rejected("old saved title") { repo.prepareDelete(old) }
        rejected("old clip count") { repo.prepareDelete(renamed.copy(clips = 1)) }
        rejected("old timestamp") { repo.prepareDelete(renamed.copy(modifiedAt = renamed.modifiedAt - 1)) }
        rejected("token predating rename") { repo.delete(token) }
        assertEquals("After", repo.load(p.id).name)
        assertEquals(p, elsewhere.load(p.id))
    }

    @Test fun inspectionAndBothDeletePhasesRefusePartialTransactionsIncludingLoneSidecars() = runBlocking {
        val p = Project(name = "Partial")
        repo.save(p)
        val base = file(p)
        val bytes = base.readBytes()
        val target = row(p)
        for (suffix in listOf(".bak", ".new")) {
            val token = repo.prepareDelete(target)
            val partial = file(p, suffix)
            partial.writeBytes(bytes)
            for (basePresent in listOf(true, false)) {
                if (!basePresent) assertTrue(base.delete())
                rejected("inspect $suffix, base=$basePresent") { repo.save(p, "Copy", offerActions = true) }
                rejected("prepare with $suffix, base=$basePresent") { repo.prepareDelete(target) }
                rejected("delete with $suffix, base=$basePresent") { repo.delete(token) }
                assertArrayEquals(bytes, partial.readBytes())
                if (basePresent) assertArrayEquals(bytes, base.readBytes()) else assertFalse(base.exists())
                assertEquals(if (basePresent) setOf(base, partial) else setOf(partial), directory.listFiles()!!.toSet())
            }
            assertTrue(partial.delete())
            rejected("missing base") { repo.prepareDelete(target) }
            rejected("missing base on confirm") { repo.delete(token) }
            base.writeBytes(bytes)
            assertTrue(base.setLastModified(target.modifiedAt))
        }
    }

    @Test fun malformedNewerAndWrongIdFilesAreNeverOverwrittenOrDeleted() = runBlocking {
        val p = Project(name = "Test")
        val other = Project(name = "Occupied")
        repo.save(p); repo.save(other)
        val base = file(p)
        val target = row(p)
        val token = repo.prepareDelete(target)
        val neighbor = file(other).readBytes()
        for (bad in listOf(
            "{broken".toByteArray(), byteArrayOf(0xff.toByte()), ProjectCodec.encode(other).toByteArray(),
            """{"schemaVersion":${PROJECT_VERSION + 1}}""".toByteArray(),
        )) {
            base.writeBytes(bad)
            rejected("inspecting invalid own ID before name collision") { repo.save(p, other.name, offerActions = true) }
            rejected("preparing invalid file") { repo.prepareDelete(target) }
            rejected("deleting invalid file") { repo.delete(token) }
            assertArrayEquals(bad, base.readBytes())
            assertArrayEquals(neighbor, file(other).readBytes())
            assertEquals(setOf(base, file(other)), directory.listFiles()!!.toSet())
        }
    }

    @Test fun traversalDirectoriesSymlinksAndDanglingSidecarsDoNotRedirectActions() = runBlocking {
        val p = Project(name = "Protected")
        repo.save(p)
        val base = file(p)
        val target = row(p)
        val token = repo.prepareDelete(target)
        val saved = base.readBytes()
        val outside = folder.root.resolve("outside.json")
        val dangling = file(p, ".bak").toPath()
        Files.createSymbolicLink(dangling, folder.root.resolve("not-created").toPath())
        try {
            rejected("dangling backup marker") { repo.delete(token) }
            rejected("dangling backup marker before save") { repo.save(p, "Copy", offerActions = true) }
            assertTrue(Files.isSymbolicLink(dangling))
        } finally { Files.delete(dangling) }
        // Even a link to the original, byte-identical inode must not stand in for the JSON path.
        assertTrue(base.renameTo(outside))
        rejected("non-ID target") { repo.prepareDelete(target.copy(id = "../outside")) }
        Files.createSymbolicLink(base.toPath(), outside.toPath())
        try {
            rejected("prepare via symlink") { repo.prepareDelete(target) }
            rejected("delete via symlink") { repo.delete(token) }
            rejected("inspect via symlink") { repo.save(p, "Copy", offerActions = true) }
            assertTrue(Files.isSymbolicLink(base.toPath()))
            assertArrayEquals(saved, outside.readBytes())
        } finally { Files.delete(base.toPath()) }
        assertTrue(base.mkdir())
        rejected("prepare directory") { repo.prepareDelete(target) }
        rejected("delete directory") { repo.delete(token) }
        assertTrue(base.isDirectory)

        val relocated = folder.root.resolve("relocated")
        assertTrue(directory.renameTo(relocated))
        Files.createSymbolicLink(directory.toPath(), relocated.toPath())
        try {
            rejected("substituted storage directory") { repo.save(Project(), "New", offerActions = true) }
            rejected("substituted storage directory") { repo.delete(token) }
            assertTrue(Files.isSymbolicLink(directory.toPath()))
            assertEquals(listOf(base.name), relocated.list()!!.toList())
        } finally { Files.delete(directory.toPath()) }
    }

    @Test fun failedUnlinkIsReportedAndLeavesTargetIntact() = runBlocking {
        val p = Project(name = "Cannot delete")
        repo.save(p)
        val token = repo.prepareDelete(row(p))
        val bytes = file(p).readBytes()
        val originalMode = Os.stat(directory.path).st_mode and 0b111_111_111
        try {
            Os.chmod(directory.path, 0b101_000_000)
            assumeFalse("Root can unlink in an unwritable directory", directory.canWrite())
            rejected("unlink failure") { repo.delete(token) }
            assertArrayEquals(bytes, file(p).readBytes())
        } finally { Os.chmod(directory.path, originalMode) }
    }
}
