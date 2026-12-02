package dev.pocketcut

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.Canvas
import dev.pocketcut.core.OutputSettings
import dev.pocketcut.core.Project
import dev.pocketcut.core.ProjectCodec
import dev.pocketcut.data.ProjectRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProjectDeleteUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = context.filesDir.resolve("projects")
    private val repo = ProjectRepository(context)
    private val owned = mutableSetOf<File>()
    private var resaveName: String? = null
    private var beforeResave = emptySet<String>()

    @After fun cleanUp() {
        try {
            // Save allocates the ID. Only claim a new file bearing this test's unique resave name.
            resaveName?.let { name ->
                runBlocking { repo.list() }.projects.filter { it.name == name }.forEach { row ->
                    val base = file(row.id)
                    if (listOf(base.name, "${base.name}.bak", "${base.name}.new").none { it in beforeResave }) owned += base
                }
            }
        } finally {
            owned.filter { it.exists() }.forEach { assertTrue("Could not remove fixture ${it.name}", it.delete()) }
        }
    }

    @Test fun cancelPreservesSavesThenRecreationKeepsConfirmationBoundToTheTappedId() {
        val name = unique("Same title")
        val target = fixture(name)
        val neighbor = fixture(name, OutputSettings(Canvas.PORTRAIT, 1080))
        val targetBytes = file(target.id).readBytes()
        val neighborBytes = file(neighbor.id).readBytes()
        val before = files()
        val vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java] }
        val editorBefore = vm.state.value.project
        val draftName = unique("Unrelated draft")
        editorNode(hasTestTag("project-name")).performTextReplacement(draftName)
        val editedProject = vm.state.value.project

        openPicker()
        assertFalse("Opening the library must not mark the editor busy", vm.state.value.busy)
        assertSame(editedProject, vm.state.value.project)
        assertNotSame(editorBefore, editedProject)
        beginDelete(target)
        ui.onNodeWithTag("delete-project-cancel").performClick()
        awaitTag("saved-project-list")
        assertEquals(before, files())
        assertArrayEquals(targetBytes, file(target.id).readBytes())
        assertArrayEquals(neighborBytes, file(neighbor.id).readBytes())

        beginDelete(target)
        ui.activityRule.scenario.recreate()
        awaitEnabled("delete-project-confirm")
        ui.onNodeWithText("“$name”", substring = true).assertIsDisplayed()
        ui.onNodeWithText("unsaved draft", substring = true).assertDoesNotExist()
        assertEquals(before, files())
        assertArrayEquals(targetBytes, file(target.id).readBytes())
        ui.onNodeWithTag("delete-project-confirm").performClick()
        awaitTag("saved-project-list")
        assertEquals(before - file(target.id).name, files())
        assertArrayEquals(neighborBytes, file(neighbor.id).readBytes())
        assertSame("Deleting a different project must not refresh the editor model", editedProject, vm.state.value.project)
        assertTrue(vm.state.value.dirty)
        assertFalse(vm.state.value.busy)
        scrollTo(neighbor)
        ui.onNodeWithTag("saved-project-${neighbor.id}").assertTextContains(name)
        ui.onNodeWithTag("saved-project-${target.id}").assertDoesNotExist()
        ui.onNodeWithText("Close").performClick()
        editorNode(hasTestTag("project-name")).assertTextContains(draftName)
    }

    @Test fun changedSaveCannotBeDeletedByRetryingAnOldConfirmation() {
        val target = fixture(unique("Stale"))
        openPicker()
        beginDelete(target)
        val replacement = ProjectCodec.encode(target.copy(name = unique("Changed")))
        file(target.id).writeText(replacement) // Change only our own fixture after the user saw the prompt.

        ui.onNodeWithTag("delete-project-confirm").performClick()
        awaitTag("delete-project-error")
        ui.onNodeWithTag("delete-project-error").assertIsDisplayed()
        ui.onNodeWithTag("delete-project-confirm").assertDoesNotExist()
        awaitEnabled("delete-project-cancel")
        ui.onNodeWithTag("delete-project-cancel").performClick()
        awaitTag("saved-project-list")
        assertEquals(replacement, file(target.id).readText())
    }

    @Test fun deletingActiveSaveKeepsEditsInADirtyDraftAndOnlyExplicitSaveCreatesANewId() {
        val active = fixture(unique("Active"))
        val other = fixture(unique("Other"))
        val otherBytes = file(other.id).readBytes()
        val originalBytes = file(active.id).readBytes()
        val before = files()

        openPicker()
        scrollTo(active)
        ui.onNodeWithTag("saved-project-${active.id}").performClick()
        ui.waitUntil(5_000) { exists(hasTestTag("project-name") and hasText(active.name)) }
        editorNode(hasText("1:1")).performClick()
        openPicker()
        beginDelete(active)
        ui.onNodeWithText("Your current edits will stay open as an unsaved draft.").assertIsDisplayed()
        assertArrayEquals(originalBytes, file(active.id).readBytes())
        ui.onNodeWithTag("delete-project-confirm").performClick()
        awaitTag("saved-project-list")
        val notice = ui.onNodeWithText("Deleted the local save of “${active.name}”")
        notice.assertIsDisplayed()
        ui.onNodeWithText("Close").performClick()
        notice.assertDoesNotExist()
        editorNode(hasTestTag("project-name")).assertTextContains(active.name)
        assertEquals(before - file(active.id).name, files())

        // The normal unsaved-edits guard must still protect the detached draft.
        ui.onNodeWithText("New").performClick()
        ui.onNodeWithText("Unsaved edits").assertIsDisplayed()
        ui.onNodeWithText("Keep editing").performClick()
        val resolution = editorNode(hasText("1080p"))
        // The chip belongs to a horizontal choice row inside the vertically scrolling editor.
        // Scroll the row fully into view before injecting a tap, especially at 360dp width.
        resolution.onParent().performScrollTo()
        resolution.assertIsDisplayed().assertIsEnabled().performClick().assertIsSelected()
        assertEquals("Editing must not silently recreate any save", before - file(active.id).name, files())

        beforeResave = files()
        resaveName = active.name
        editorNode(hasTestTag("save-project")).assertIsEnabled().performClick()
        ui.waitUntil(5_000) { (files() - beforeResave).any { it.endsWith(".json") } }
        val newFile = (files() - beforeResave).single()
        assertNotEquals(file(active.id).name, newFile)
        val newId = newFile.removeSuffix(".json")
        val saved = runBlocking { repo.load(newId) }
        assertEquals(active.copy(id = newId, output = OutputSettings(Canvas.SQUARE, 1080)), saved)
        assertEquals(beforeResave + newFile, files())
        assertArrayEquals(otherBytes, file(other.id).readBytes())
    }

    private fun unique(prefix: String) = "$prefix-${UUID.randomUUID()}"
    private fun files() = if (directory.exists()) checkNotNull(directory.list()).toSet() else emptySet()
    private fun file(id: String) = directory.resolve("$id.json")
    private fun fixture(name: String, output: OutputSettings = OutputSettings()): Project {
        val p = Project(name = name, output = output)
        val base = file(p.id)
        assertTrue(directory.isDirectory || directory.mkdirs())
        assertFalse(directory.resolve("${base.name}.bak").exists() || directory.resolve("${base.name}.new").exists())
        assertTrue(base.createNewFile())
        owned += base
        base.writeText(ProjectCodec.encode(p))
        return p
    }
    private fun exists(matcher: SemanticsMatcher) = ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun awaitTag(tag: String) = ui.waitUntil(5_000) { exists(hasTestTag(tag)) }
    private fun awaitEnabled(tag: String) = ui.waitUntil(5_000) { exists(hasTestTag(tag) and isEnabled()) }
    private fun openPicker() { ui.onNodeWithText("Open").performClick(); awaitTag("saved-project-list") }
    private fun scrollTo(p: Project) { ui.onNodeWithTag("saved-project-list").performScrollToKey(p.id) }
    private fun beginDelete(p: Project) {
        scrollTo(p)
        ui.onNodeWithTag("delete-project-${p.id}").assertIsDisplayed().assertHasClickAction().performTouchInput { click() }
        awaitEnabled("delete-project-confirm")
        ui.onNodeWithText("“${p.name}”", substring = true).assertIsDisplayed()
        ui.onNodeWithText("source files and exported videos", substring = true).assertExists()
    }
    private fun editorNode(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.onNodeWithTag("editor-list").performScrollToNode(matcher)
        return ui.onNode(matcher)
    }
}
