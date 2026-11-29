package dev.pocketcut

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.Canvas
import dev.pocketcut.core.DEFAULT_PROJECT_NAME
import dev.pocketcut.core.PROJECT_VERSION
import dev.pocketcut.core.Project
import dev.pocketcut.core.ProjectCodec
import dev.pocketcut.core.VideoClip
import dev.pocketcut.data.ProjectRepository
import dev.pocketcut.data.ProjectSaveResult.Conflict
import dev.pocketcut.data.ProjectSaveResult.Saved
import dev.pocketcut.data.SavedProject
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProjectRepositorySaveTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    // Each test owns its entire filesDir. The rule only cleans this test's temporary directory.
    @get:Rule val folder = TemporaryFolder(app.cacheDir)
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir(): File = folder.root
    }
    private val repo by lazy { ProjectRepository(context) }
    private fun file(p: Project, suffix: String = "") = folder.root.resolve("projects/${p.id}.json$suffix")
    private fun seed(p: Project) = file(p).writeText(ProjectCodec.encode(p))

    @Test fun caseInsensitiveConflictRequiresConfirmationAndOverwritesOnlyTheChosenId() = runBlocking {
        val first = Project(name = "First")
        assertEquals(Saved(first), repo.save(first, "  First  "))
        val other = Project(name = "Other").selectCanvas(Canvas.PORTRAIT)
        assertEquals(Saved(other), repo.save(other))

        val conflict = repo.save(other, "  fIRSt  ") as Conflict
        assertEquals("fIRSt", conflict.name)
        assertEquals(first, conflict.existing)
        assertEquals("fIRSt 2", conflict.suggestedName)
        assertEquals(first, repo.load(first.id))
        assertEquals(other, repo.load(other.id))

        val replacement = other.copy(id = first.id, name = "fIRSt")
        assertEquals(Saved(replacement), repo.save(other, conflict.name, conflict.existing))
        assertEquals(replacement, repo.load(first.id))
        assertEquals(other, repo.load(other.id))
    }

    @Test fun differentFreeNameSavesACopyAndOriginalRemainsUntouched() = runBlocking {
        val original = Project(name = "First")
        repo.save(original)
        val edited = original.selectCanvas(Canvas.SQUARE)
        val sameName = repo.save(edited) as Conflict
        assertEquals(original, sameName.existing)
        val copy = (repo.save(edited, sameName.suggestedName) as Saved).project
        assertNotEquals(original.id, copy.id)
        assertEquals(edited.copy(id = copy.id, name = "First 2"), repo.load(copy.id))
        assertEquals(original, repo.load(original.id))
    }

    @Test fun changedAndVanishedTokensDoNotAuthorizeWrites() = runBlocking {
        val first = Project(name = "Shared")
        repo.save(first)
        val draft = first.selectCanvas(Canvas.PORTRAIT)
        val prompt = repo.save(draft) as Conflict
        val updated = first.selectCanvas(Canvas.SQUARE)
        val otherRepo = ProjectRepository(context)
        assertEquals(Saved(updated), otherRepo.save(updated, overwrite = prompt.existing))
        val stale = repo.save(draft, overwrite = prompt.existing) as Conflict
        assertEquals(updated, stale.existing)
        assertEquals(updated, repo.load(first.id))

        assertTrue(file(first).delete()) // Simulate a vanished confirmation target in our fixture directory.
        assertTrue(runCatching { repo.save(draft, overwrite = stale.existing) }.exceptionOrNull() is IllegalStateException)
        assertTrue(repo.list().projects.isEmpty())
    }

    @Test fun legacyDuplicatesPreferOwnIdOtherwiseRequireAnotherName() = runBlocking {
        folder.newFolder("projects")
        val first = Project(name = " Legacy  ")
        val second = Project(name = "LEGACY")
        seed(first); seed(second)
        val unrelated = Project(name = "legacy")
        val ambiguous = repo.save(unrelated) as Conflict
        assertNull(ambiguous.existing)
        assertEquals("legacy 2", ambiguous.suggestedName)
        assertNull((repo.save(unrelated, overwrite = first) as Conflict).existing)
        val own = repo.save(first, "Legacy") as Conflict
        assertEquals(first, own.existing)
        val renamed = first.copy(name = "Legacy")
        assertEquals(Saved(renamed), repo.save(first, "Legacy", own.existing))
        assertEquals(renamed, repo.load(first.id))
        assertEquals(second, repo.load(second.id))
        assertEquals(2, repo.list().projects.size)
    }

    @Test fun blanksChooseAvailableDefaultAndSuggestionsFitTheNameLimit() = runBlocking {
        val p = Project()
        assertEquals(Saved(p.copy(name = DEFAULT_PROJECT_NAME)), repo.save(p, " \t "))
        val numbered = (repo.save(p, "\n") as Saved).project
        assertEquals("$DEFAULT_PROJECT_NAME 2", numbered.name)
        assertNotEquals(p.id, numbered.id)
        assertEquals("$DEFAULT_PROJECT_NAME 3", (repo.save(Project(), "") as Saved).project.name)

        val fullName = "a".repeat(100)
        repo.save(Project(), fullName)
        val suggestion = (repo.save(Project(), fullName.uppercase()) as Conflict).suggestedName
        assertEquals("A".repeat(98) + " 2", suggestion)
        assertTrue(repo.save(Project(), suggestion) is Saved)
        assertTrue(runCatching { repo.save(Project(), fullName + "a") }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(5, repo.list().projects.size)
    }

    @Test fun unreadableFilesAndIncompleteTransactionsKeepTheirIdsAndBytes() = runBlocking {
        folder.newFolder("projects")
        val invalid = Project(name = "Invalid JSON")
        val newer = Project(name = "New version")
        val mismatch = Project(name = "Mismatched ID")
        val partial = Project(name = "Partial write")
        val backupOnly = Project(name = "Backup only")
        val fixtures = mapOf(
            file(invalid) to "corrupt",
            file(newer) to "{\"schemaVersion\":${PROJECT_VERSION + 1}}",
            file(mismatch) to ProjectCodec.encode(Project(name = "Not this file's project")),
            file(partial, ".new") to "unfinished",
            file(backupOnly, ".bak") to ProjectCodec.encode(backupOnly),
        )
        fixtures.forEach { (file, bytes) -> file.writeText(bytes) }
        val listing = repo.list()
        assertEquals(3, listing.unreadableCount)
        assertEquals(listOf(backupOnly.id), listing.projects.map { it.id })
        assertEquals(backupOnly, repo.load(backupOnly.id))
        assertTrue(runCatching { repo.load(mismatch.id) }.isFailure)

        for (project in listOf(invalid, newer, mismatch, partial, backupOnly)) {
            val copy = (repo.save(project, "Copy of ${project.name}") as Saved).project
            assertNotEquals(project.id, copy.id)
        }
        // Both versions exist after an interrupted legacy write: never destroy either to resolve a name.
        file(backupOnly).writeText("unreadable second version")
        val conflict = repo.save(backupOnly, overwrite = backupOnly) as Conflict
        assertNull(conflict.existing)
        assertEquals("unreadable second version", file(backupOnly).readText())
        fixtures.forEach { (file, bytes) -> assertEquals(bytes, file.readText()) }
    }

    private suspend fun assertRenameRejected(row: SavedProject, name: String, reason: String) {
        val error = runCatching { repo.rename(row, name) }.exceptionOrNull()
        assertTrue("Expected rename rejection mentioning '$reason', got $error", error?.message?.contains(reason, ignoreCase = true) == true)
    }

    @Test fun renameUpdatesOnlyTheNameOnDiskAndReturnsFreshRowMetadata() = runBlocking {
        val original = Project(name = "First")
        repo.save(original)
        val row = repo.list().projects.single()
        val edited = original.selectCanvas(Canvas.PORTRAIT).copy(clips = listOf(
            VideoClip(uri = "content://fixture/1", name = "First", sourceDurationMs = 5_000, trimStartMs = 300),
        ))
        assertEquals(Saved(edited), ProjectRepository(context).save(edited, overwrite = original))

        val result = repo.rename(row, "  New film  ")
        assertEquals(SavedProject(original.id, "New film", 1, file(original).lastModified()), result)
        assertEquals(listOf(result), repo.list().projects)
        assertEquals(edited.copy(name = "New film"), repo.load(original.id))
        assertEquals(listOf(file(original).name), file(original).parentFile!!.list()!!.toList())
    }

    @Test fun blankAndCaseOnlyRenamesExcludeSelfAndNoOpDoesNotWrite() = runBlocking {
        val first = Project(name = DEFAULT_PROJECT_NAME)
        val target = Project(name = "Second")
        repo.save(first); repo.save(target)
        val row = repo.list().projects.single { it.id == target.id }
        val blank = repo.rename(row, "  \t")
        assertEquals("$DEFAULT_PROJECT_NAME 2", blank.name)
        val changedCase = repo.rename(blank, blank.name.uppercase())
        assertEquals(blank.name.uppercase(), repo.load(target.id).name)
        assertEquals(blank.name, repo.rename(changedCase, "").name)

        assertTrue(file(target).setLastModified(1_600_000_000_000L))
        val timestamp = file(target).lastModified()
        val bytes = file(target).readBytes()
        val unchanged = repo.rename(blank, "  ${blank.name}  ")
        assertEquals(blank.copy(modifiedAt = timestamp), unchanged)
        assertEquals(timestamp, file(target).lastModified())
        assertArrayEquals(bytes, file(target).readBytes())
        assertEquals(first, repo.load(first.id))
    }

    @Test fun duplicateAndOverlongRenamesLeaveBothFilesUntouchedWithoutRetry() = runBlocking {
        folder.newFolder("projects")
        val first = Project(name = " Taken  ")
        val second = Project(name = "Second")
        seed(first); seed(second)
        val row = repo.list().projects.single { it.id == second.id }
        val before = listOf(file(first), file(second)).associateWith { it.readBytes() }
        assertRenameRejected(row, "  taKEN  ", "different name")
        assertRenameRejected(row, "n".repeat(101), "100")
        assertEquals(before.keys, file(second).parentFile!!.listFiles()!!.toSet())
        before.forEach { (file, bytes) -> assertArrayEquals(bytes, file.readBytes()) }
        val longest = "n".repeat(100)
        assertEquals(longest, repo.rename(row, longest).name)
    }

    @Test fun staleNameMissingTargetAndAtomicSidecarsNeverAuthorizeRename() = runBlocking {
        val p = Project(name = "Before")
        repo.save(p)
        val old = repo.list().projects.single()
        val current = ProjectRepository(context).rename(old, "BEFORE")
        val bytes = file(p).readBytes()
        assertRenameRejected(old, "Stale", "changed")
        for (suffix in listOf(".new", ".bak")) {
            val partial = file(p, suffix)
            partial.writeText("interrupted")
            assertRenameRejected(current, "Other", "incomplete")
            assertEquals("interrupted", partial.readText())
            assertTrue(partial.delete())
        }
        assertArrayEquals(bytes, file(p).readBytes())
        assertTrue(file(p).delete())
        file(p, ".bak").writeBytes(bytes)
        assertRenameRejected(current, "Other", "incomplete")
        assertArrayEquals(bytes, file(p, ".bak").readBytes())
        assertTrue(file(p, ".bak").delete())
        assertRenameRejected(current, "Gone", "missing")
        assertTrue(file(p).parentFile!!.list()!!.isEmpty())
    }

    @Test fun corruptWrongIdFutureAndOversizedTargetsRejectEvenNoOp() = runBlocking {
        val p = Project()
        repo.save(p)
        val row = repo.list().projects.single()
        val valid = file(p).readText()
        val invalidSources = listOf(
            "not JSON", ProjectCodec.encode(p.copy(id = "wrong-id")),
            """{"schemaVersion":${PROJECT_VERSION + 1}}""", valid.padEnd(2_000_001),
        )
        for (invalid in invalidSources) {
            file(p).writeText(invalid)
            assertRenameRejected(row, row.name, "cannot read")
            assertEquals(invalid, file(p).readText())
        }
        // A replacement decoder would silently turn this byte inside the name into U+FFFD.
        val malformed = valid.toByteArray().also { it[valid.indexOf(p.name)] = 0xff.toByte() }
        file(p).writeBytes(malformed)
        assertRenameRejected(row, row.name, "cannot read")
        assertArrayEquals(malformed, file(p).readBytes())
    }

    @Test fun renameKeepsLegacyMusicAbsentDefaultsAndOriginalSchemaOnDisk() = runBlocking {
        folder.newFolder("projects")
        val p = Project(name = "Legacy")
        for (versionField in listOf("", "\"schemaVersion\":4,")) {
            val legacy = """{${versionField}"id":"${p.id}","name":"Legacy","clips":[{"id":"v","uri":"content://fixture/video","name":"Legacy","sourceDurationMs":5000}],"music":{"uri":"content://fixture/music","name":"Legacy","volume":0.6}}"""
            file(p).writeText(legacy)
            val before = Json.parseToJsonElement(legacy).jsonObject
            val row = repo.list().projects.single()
            val name = "Renamed \"film\" 🎬"
            val result = repo.rename(row, name)
            val after = Json.parseToJsonElement(file(p).readText()).jsonObject
            assertEquals(before - "name", after - "name")
            assertEquals(ProjectCodec.decode(legacy).copy(name = name), repo.load(p.id))
            assertEquals(SavedProject(p.id, name, 1, file(p).lastModified()), result)
        }
    }

    @Test fun renameCannotGrowAValidFilePastItsUtf8ByteLimit() = runBlocking {
        folder.newFolder("projects")
        val p = Project(name = "A")
        val prefix = """{"id":"${p.id}","name":"A","clips":[{"id":"v","uri":"content://fixture/"""
        val suffix = """","name":"V","sourceDurationMs":100}]}"""
        val original = prefix + "x".repeat(2_000_000 - prefix.length - suffix.length) + suffix
        file(p).writeText(original)
        val row = repo.list().projects.single()
        assertRenameRejected(row, "é", "2 MB")
        assertEquals(original, file(p).readText())
    }

    @Test fun concurrentInstancesCompeteForOneNameWithoutReplacingTheWinner() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val attempts = List(12) {
            async(Dispatchers.Default) {
                val repository = ProjectRepository(context)
                val project = Project(name = "Shared name")
                gate.await()
                repository.save(project)
            }
        }
        gate.complete(Unit)
        val results = attempts.awaitAll()
        val winner = results.filterIsInstance<Saved>().single().project
        val conflicts = results.filterIsInstance<Conflict>()
        assertEquals(11, conflicts.size)
        assertTrue(conflicts.all { it.existing == winner })
        assertEquals(listOf(winner.id), repo.list().projects.map { it.id })
        assertEquals(winner, repo.load(winner.id))
    }
}
