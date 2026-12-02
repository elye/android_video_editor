package dev.pocketcut

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.Canvas
import dev.pocketcut.core.DEFAULT_PROJECT_NAME
import dev.pocketcut.core.OutputSettings
import dev.pocketcut.core.Project
import dev.pocketcut.core.ProjectCodec
import dev.pocketcut.data.ProjectRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProjectRenameUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val repo = ProjectRepository(context)
    private val directory = context.filesDir.resolve("projects")
    private val created = mutableListOf<File>()
    private lateinit var vm: EditorViewModel

    @Before fun start() {
        vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java] }
    }

    @After fun cleanUp() {
        created.filter { it.exists() }.forEach { assertTrue("Could not remove fixture ${it.name}", it.delete()) }
    }

    @Test fun cancelAndNameCollisionLeaveFilesUntouchedThenRetryRenamesOnlyTheChosenId() {
        val target = fixture(unique("Target"), OutputSettings(Canvas.PORTRAIT, 1080))
        val taken = fixture(unique("Already taken"))
        val targetBytes = file(target).readBytes()
        val takenBytes = file(taken).readBytes()
        val ids = savedIds()
        val active = vm.state.value.project
        val activity = ui.activity
        val newName = unique("Changed")

        openPicker()
        assertFalse("Opening the library must not mark the editor busy", vm.state.value.busy)
        assertSame(active, vm.state.value.project)
        beginRename(target)
        assertEquals(active, vm.state.value.project) // Tapping Rename must not also tap Open.
        renameField().performTextReplacement(newName)
        ui.onNodeWithTag("rename-project-cancel").performClick()
        awaitPicker()
        row(target).assertTextContains(target.name)
        assertArrayEquals(targetBytes, file(target).readBytes())
        assertArrayEquals(takenBytes, file(taken).readBytes())
        assertSame(active, vm.state.value.project)
        assertFalse(vm.state.value.busy)
        assertFalse(vm.state.value.dirty)
        assertSame(activity, ui.activity)
        assertEquals(ids, savedIds())

        beginRename(target)
        renameField().performTextReplacement("  ${taken.name.uppercase()}  ")
        // Both immediate validation and a collision detected on submit must leave the dialog editable.
        submitIfEnabled()
        ui.waitUntil(5_000) { !vm.state.value.libraryBusy && hasTag("rename-project-error") }
        ui.onNodeWithTag("rename-project-error").assertIsDisplayed()
        renameField().assertIsEnabled()
        assertArrayEquals(targetBytes, file(target).readBytes())
        assertArrayEquals(takenBytes, file(taken).readBytes())
        assertEquals(active, vm.state.value.project)
        assertEquals(ids, savedIds())

        renameField().performTextReplacement("  $newName  ")
        confirm().assertIsEnabled().performClick()
        awaitPicker()
        row(target).assertTextContains(newName)
        assertEquals(target.copy(name = newName), load(target))
        assertArrayEquals(takenBytes, file(taken).readBytes())
        assertEquals(ids, savedIds()) // No new file or missing original, regardless of earlier user saves.
        assertSame("Renaming a different project must not refresh the editor model", active, vm.state.value.project)
        assertFalse(vm.state.value.busy)
        assertFalse(vm.state.value.dirty)
        assertSame(activity, ui.activity)
    }

    @Test fun renamingActiveProjectSavesLatestEditsWithoutSwitchingProjects() {
        val saved = fixture(unique("Active"), OutputSettings(Canvas.PORTRAIT, 1080))
        val other = fixture(unique("Other"))
        val otherBytes = file(other).readBytes()
        val ids = savedIds()
        ui.runOnIdle { vm.load(saved.id) }
        ui.waitUntil(5_000) { !vm.state.value.busy && vm.state.value.project == saved }
        val draft = saved.selectCanvas(Canvas.SQUARE)
        ui.runOnIdle { vm.change { it.selectCanvas(Canvas.SQUARE) } }
        assertEquals(draft, vm.state.value.project)
        assertTrue(vm.state.value.dirty)

        openPicker() // Browsing does not ask to discard the draft.
        ui.onNodeWithText("Keep editing").assertDoesNotExist()
        beginRename(saved)
        val newName = unique("Renamed active")
        renameField().performTextReplacement(newName)
        confirm().assertIsEnabled().performClick()
        awaitPicker()
        row(saved).assertTextContains(newName)
        val renamedSaved = draft.copy(name = newName)
        assertEquals(renamedSaved, vm.state.value.project)
        assertFalse(vm.state.value.dirty)
        assertEquals(renamedSaved, load(saved))
        assertEquals(ids, savedIds())
        ui.onNodeWithText("Close").performClick()
        ui.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("project-name"))
        assertEquals(newName, fieldValue("project-name"))

        ui.runOnIdle { vm.change { it.copy(output = it.output.copy(shortEdge = 720)) } }
        val newerDraft = renamedSaved.copy(output = renamedSaved.output.copy(shortEdge = 720))
        assertEquals(newerDraft, vm.state.value.project)
        assertTrue(vm.state.value.dirty)
        openPicker()
        ui.onNodeWithText("Keep editing").assertDoesNotExist()
        row(other).assertHasClickAction().performClick()
        ui.onNodeWithText("Unsaved edits").assertIsDisplayed()
        assertEquals(newerDraft, vm.state.value.project)
        ui.onNodeWithText("Keep editing").assertIsDisplayed().performClick()
        ui.onNodeWithText("Keep editing").assertDoesNotExist()
        ui.waitUntil(5_000) { !vm.state.value.busy }
        assertEquals(newerDraft, vm.state.value.project)
        assertTrue(vm.state.value.dirty)
        assertEquals(renamedSaved, load(saved))
        assertArrayEquals(otherBytes, file(other).readBytes())
    }

    @Test fun blankPicksUnusedPresetAndNameLimitAcceptsExactlyOneHundredCharacters() {
        // Reserve the first preset with an owned fixture; other projects may already use numbered presets.
        val reserved = fixture(DEFAULT_PROJECT_NAME)
        val target = fixture(unique("Blank"))
        val before = runBlocking { repo.list().projects }
        openPicker()
        beginRename(target)
        renameField().performTextClearance()
        confirm().assertIsEnabled().performClick()
        awaitPicker()
        val preset = load(target).name
        assertTrue("Expected a preset, got '$preset'", preset.startsWith("$DEFAULT_PROJECT_NAME "))
        assertFalse(before.any { it.name.trim().equals(preset, ignoreCase = true) })
        row(target).assertTextContains(preset)
        assertEquals(target.copy(name = preset), load(target))

        beginRename(target.copy(name = preset))
        val limit = unique("Limit").padEnd(100, 'x')
        renameField().performTextReplacement(limit + "x")
        if (fieldValue("rename-project-name").length > 100) {
            // Some fields reject excess input; others keep it visible but refuse submission.
            submitIfEnabled()
            ui.waitUntil(5_000) { !vm.state.value.busy }
            renameField().assertIsDisplayed()
        }
        assertEquals(target.copy(name = preset), load(target))
        renameField().performTextReplacement(limit)
        confirm().assertIsEnabled().performClick()
        awaitPicker()
        row(target).assertTextContains(limit)
        assertEquals(target.copy(name = limit), load(target))
        assertEquals(reserved, load(reserved))
        assertEquals(before.map { it.id }.toSet(), savedIds())
    }

    private fun unique(prefix: String) = "$prefix-${UUID.randomUUID()}"
    private fun file(p: Project) = directory.resolve("${p.id}.json")
    private fun fixture(name: String, output: OutputSettings = OutputSettings()): Project {
        val p = Project(name = name, output = output)
        assertTrue(directory.isDirectory || directory.mkdirs())
        val file = file(p)
        assertFalse(directory.resolve("${file.name}.bak").exists() || directory.resolve("${file.name}.new").exists())
        assertTrue(file.createNewFile())
        created += file
        file.writeText(ProjectCodec.encode(p))
        return p
    }
    private fun savedIds() = runBlocking { repo.list().projects.map { it.id }.toSet() }
    private fun load(p: Project) = runBlocking { repo.load(p.id) }
    private fun hasTag(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun fieldValue(tag: String) = ui.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun renameField() = ui.onNodeWithTag("rename-project-name")
    private fun confirm() = ui.onNodeWithTag("rename-project-confirm")
    private fun submitIfEnabled() {
        if (isEnabled().matches(confirm().fetchSemanticsNode())) confirm().performClick()
    }
    private fun openPicker() { ui.onNodeWithText("Open").performClick(); awaitPicker() }
    private fun awaitPicker() = ui.waitUntil(5_000) {
        !vm.state.value.busy && !hasTag("rename-project-name") && hasTag("saved-project-list")
    }
    private fun row(p: Project): SemanticsNodeInteraction {
        ui.onNodeWithTag("saved-project-list").performScrollToKey(p.id)
        return ui.onNodeWithTag("saved-project-${p.id}").assertIsDisplayed()
    }
    private fun beginRename(p: Project) {
        row(p).assertHasClickAction().assertTextContains(p.name)
        ui.onNodeWithTag("rename-project-${p.id}").assertIsDisplayed().assertHasClickAction().performTouchInput { click() }
        renameField().assertIsDisplayed()
        assertEquals(p.name, fieldValue("rename-project-name"))
    }
}
