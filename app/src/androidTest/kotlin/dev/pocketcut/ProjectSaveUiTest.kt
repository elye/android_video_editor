package dev.pocketcut

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.Canvas
import dev.pocketcut.core.OutputSettings
import dev.pocketcut.core.Project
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
class ProjectSaveUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val repository = ProjectRepository(context)
    private val directory = context.filesDir.resolve("projects")
    private val owned = mutableSetOf<File>()
    private val fixtureNames = mutableSetOf<String>()
    private lateinit var preexisting: Set<String>
    private lateinit var vm: EditorViewModel

    @Before fun start() {
        preexisting = directory.list().orEmpty().toSet()
        vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java] }
        // Each launched activity starts with a fresh, unsaved project ID.
        trackNewFile(vm.state.value.project.id)
    }

    @After fun cleanUp() {
        // A copy allocates its own ID. Find fixtures by their test-generated UUID names even
        // if a write occurred before the test expected it. Never delete a pre-test file.
        try {
            runBlocking { repository.list() }.projects.filter { it.name in fixtureNames }
                .forEach { owned += file(it.id) }
        } finally {
            owned.filter { it.name !in preexisting && it.exists() }.forEach {
                assertTrue("Could not remove test fixture ${it.name}", it.delete())
            }
        }
    }

    @Test fun clearLastCharacterThenSaveAssignsAndDisplaysAPresetName() {
        val id = vm.state.value.project.id
        nameField().performTextReplacement("Z")
        assertFieldValue("project-name", "Z")
        nameField().performTextClearance()
        assertFieldValue("project-name", "") // Not the field's label, hint, or a stale last letter.
        assertFalse(file(id).exists())

        save()
        ui.waitUntil(5_000) { !vm.state.value.busy && file(id).isFile }
        val saved = load(id)
        assertTrue("Expected a preset, got '${saved.name}'", saved.name.startsWith("Untitled film"))
        assertEquals(id, saved.id)
        assertEquals(id, vm.state.value.project.id)
        assertEquals(saved.name, vm.state.value.project.name)
        assertFieldValue("project-name", saved.name)
        assertFalse(vm.state.value.dirty)
    }

    @Test fun caseInsensitiveConflictDoesNotWriteUntilExplicitOverwriteOfTheMatchingId() {
        val target = Project(name = uniqueName("Target"), output = OutputSettings(Canvas.PORTRAIT, 1080))
        val targetFile = trackNewFile(target.id)
        runBlocking { repository.save(target) }
        val before = targetFile.readBytes()
        val draftId = vm.state.value.project.id
        val typedName = target.name.uppercase()
        chooseSquareCanvas()
        val draftOutput = vm.state.value.project.output
        assertNotEquals(target.output, draftOutput)
        nameField().performTextReplacement(typedName)

        save()
        awaitTag("save-conflict-cancel")
        ui.activityRule.scenario.recreate()
        awaitTag("save-conflict-cancel") // Rotation must neither confirm nor dismiss the pending overwrite.
        assertArrayEquals(before, targetFile.readBytes())
        assertFalse(file(draftId).exists())
        ui.onNodeWithTag("save-conflict-cancel").performClick()
        ui.waitUntil(5_000) { !vm.state.value.busy && !hasTag("save-conflict-cancel") }
        assertArrayEquals(before, targetFile.readBytes())
        assertFalse(file(draftId).exists())
        assertEquals(draftId, vm.state.value.project.id)
        assertEquals(draftOutput, vm.state.value.project.output)
        assertFieldValue("project-name", typedName)
        assertTrue(vm.state.value.dirty)

        save()
        awaitTag("save-conflict-overwrite")
        ui.onNodeWithTag("save-conflict-overwrite").performClick()
        ui.waitUntil(5_000) { !vm.state.value.busy && !hasTag("save-conflict-overwrite") }
        val saved = load(target.id)
        assertEquals(target.id, saved.id)
        assertEquals(draftOutput, saved.output)
        assertTrue(saved.name.equals(typedName, ignoreCase = true))
        assertFalse("Overwrite must not also save a second project", file(draftId).exists())
        assertEquals(target.id, vm.state.value.project.id)
        assertFalse(vm.state.value.dirty)
    }

    @Test fun changedEditorNameStillOffersAllSaveActionsAndCancelKeepsTheDraftWithoutWriting() {
        val original = saveOriginal()
        val before = file(original.id).readBytes()
        val files = projectFiles()
        val typedName = uniqueName("New title")
        chooseSquareCanvas()
        nameField().performTextReplacement(typedName)
        val draft = vm.state.value.project

        save()
        assertSaveChoices()
        ui.activityRule.scenario.recreate()
        assertSaveChoices()
        assertEquals(files, projectFiles())
        assertArrayEquals(before, file(original.id).readBytes())
        ui.onNodeWithTag("saved-action-cancel").performClick()
        awaitGone("saved-action-cancel")
        assertEquals(files, projectFiles())
        assertArrayEquals(before, file(original.id).readBytes())
        assertEquals(draft, vm.state.value.project)
        assertTrue(vm.state.value.dirty)
        assertFieldValue("project-name", typedName)
    }

    @Test fun renameFromSavePersistsTheLatestContentAndTypedTitle() {
        val original = saveOriginal()
        val before = file(original.id).readBytes()
        val files = projectFiles()
        val typedName = uniqueName("Renamed")
        chooseSquareCanvas()
        nameField().performTextReplacement(typedName)
        val draft = vm.state.value.project
        assertNotEquals(original.output, draft.output)

        save()
        chooseSavedAction("saved-action-rename")
        awaitTag("rename-project-name")
        assertFieldValue("rename-project-name", typedName)
        assertArrayEquals(before, file(original.id).readBytes())
        ui.onNodeWithTag("rename-project-confirm").assertIsEnabled().performClick()
        awaitGone("rename-project-name")
        val saved = draft.copy(name = typedName)
        assertEquals(original.id, saved.id)
        assertEquals(saved, load(original.id))
        assertEquals(files, projectFiles())
        assertEquals(saved, vm.state.value.project)
        assertFalse(vm.state.value.dirty)
        assertFieldValue("project-name", typedName)
    }

    @Test fun saveChangesReplacesOnlyTheActiveSaveEvenWhenEditorNameMatchesAnotherSave() {
        val original = saveOriginal()
        val other = Project(name = uniqueName("Other"))
        val otherFile = trackNewFile(other.id)
        runBlocking { repository.save(other) }
        val otherBytes = otherFile.readBytes()
        val files = projectFiles()
        chooseSquareCanvas()
        nameField().performTextReplacement(other.name)
        val expected = vm.state.value.project.copy(name = original.name)
        assertNotEquals(original.output, expected.output)

        save()
        awaitTag("saved-action-update")
        ui.onNodeWithTag("saved-action-update").assertTextContains(original.name, substring = true)
        chooseSavedAction("saved-action-update")
        awaitGone("saved-action-update")
        assertEquals(expected, load(original.id))
        assertEquals(expected, vm.state.value.project)
        assertFieldValue("project-name", original.name)
        assertFalse(vm.state.value.dirty)
        assertArrayEquals(otherBytes, otherFile.readBytes())
        assertEquals(files, projectFiles())
    }

    @Test fun saveACopyOfAnEditedProjectKeepsOriginalBytesAndSwitchesToTheCopy() {
        val original = saveOriginal()
        val id = original.id
        val newName = uniqueName("Copy")
        val before = file(id).readBytes()

        chooseSquareCanvas()
        val edited = vm.state.value.project
        assertNotEquals(original.output, edited.output)
        save()
        chooseSavedAction("saved-action-copy")
        awaitTag("save-as-name")
        val suggestedName = fieldValue("save-as-name")
        assertTrue(suggestedName.isNotBlank() && !suggestedName.equals(original.name, ignoreCase = true))
        ui.onNodeWithTag("save-as-name").performTextReplacement("  ${original.name.uppercase()}  ")
        ui.onNodeWithTag("save-as-copy").assertIsNotEnabled()
        // A copy must remain non-destructive when the second name is also taken.
        val taken = Project(name = uniqueName("Taken"))
        val takenFile = trackNewFile(taken.id)
        runBlocking { repository.save(taken) }
        val takenBytes = takenFile.readBytes()
        val files = projectFiles()
        ui.onNodeWithTag("save-as-name").performTextReplacement(taken.name)
        ui.activityRule.scenario.recreate()
        awaitTag("save-as-name")
        assertFieldValue("save-as-name", taken.name)
        assertArrayEquals(before, file(id).readBytes())
        assertEquals(files, projectFiles())
        ui.onNodeWithTag("save-as-copy").assertIsEnabled().performClick()
        ui.waitUntil(5_000) { !vm.state.value.busy && vm.state.value.saveConflict?.name == taken.name }
        ui.onNodeWithTag("save-conflict-overwrite").assertDoesNotExist()
        assertNull(vm.state.value.saveConflict?.existing)
        assertArrayEquals(takenBytes, takenFile.readBytes())
        assertEquals(files, projectFiles())
        ui.onNodeWithTag("save-as-name").performTextReplacement(newName)
        assertArrayEquals(before, file(id).readBytes())
        ui.onNodeWithTag("save-as-copy").assertIsEnabled().performClick()
        ui.waitUntil(5_000) {
            val state = vm.state.value
            !state.busy && !state.dirty && state.project.id != id && state.project.name == newName
        }

        val active = vm.state.value.project
        assertFalse("Copy must get a fresh ID", file(active.id).name in files)
        assertEquals(files + file(active.id).name, projectFiles())
        assertArrayEquals(takenBytes, takenFile.readBytes())
        assertEquals(edited.copy(id = active.id, name = newName), active)
        assertEquals(original.copy(id = active.id, name = newName, output = edited.output), load(active.id))
        assertFieldValue("project-name", newName)
        assertEquals(original, load(id))
        assertArrayEquals(before, file(id).readBytes())
    }

    private fun uniqueName(prefix: String) = "$prefix-${UUID.randomUUID()}".also { fixtureNames += it }
    private fun projectFiles() = directory.list().orEmpty().toSet()
    private fun saveOriginal(): Project {
        val id = vm.state.value.project.id
        val name = uniqueName("Original")
        nameField().performTextReplacement(name)
        save()
        ui.waitUntil(5_000) { !vm.state.value.busy && file(id).isFile }
        return load(id).also { assertEquals(name, it.name) }
    }
    private fun assertSaveChoices() {
        awaitTag("saved-action-cancel")
        listOf("saved-action-rename", "saved-action-copy", "saved-action-update", "saved-action-cancel").forEach {
            ui.onNodeWithTag(it).assertIsEnabled().assertHasClickAction()
        }
        ui.onNodeWithTag("save-as-name").assertDoesNotExist()
        ui.onNodeWithTag("save-conflict-overwrite").assertDoesNotExist()
    }
    private fun chooseSavedAction(tag: String) {
        awaitTag(tag)
        ui.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
    }
    private fun file(id: String) = directory.resolve("$id.json")
    private fun trackNewFile(id: String) = file(id).also {
        assertFalse("Refusing to reuse an existing project file", it.exists() ||
            directory.resolve("${it.name}.bak").exists() || directory.resolve("${it.name}.new").exists())
        owned += it
    }
    private fun load(id: String) = runBlocking { repository.load(id) }
    private fun hasTag(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun awaitTag(tag: String) = ui.waitUntil(5_000) { !vm.state.value.busy && hasTag(tag) }
    private fun awaitGone(tag: String) = ui.waitUntil(5_000) { !vm.state.value.busy && !hasTag(tag) }

    private fun editorNode(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.onNodeWithTag("editor-list").performScrollToNode(matcher)
        return ui.onNode(matcher)
    }
    private fun nameField() = editorNode(hasTestTag("project-name"))
    private fun fieldValue(tag: String) = ui.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun assertFieldValue(tag: String, expected: String) = assertEquals(expected, fieldValue(tag))
    private fun save() { editorNode(hasTestTag("save-project")).assertIsEnabled().performClick() }
    private fun chooseSquareCanvas() {
        editorNode(hasText("1:1")).performClick()
        assertEquals(Canvas.SQUARE, vm.state.value.project.output.canvas)
    }
}
