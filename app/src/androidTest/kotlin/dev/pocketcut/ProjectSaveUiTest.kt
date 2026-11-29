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
    private var copyName: String? = null
    private lateinit var preexisting: Set<String>
    private lateinit var vm: EditorViewModel

    @Before fun start() {
        preexisting = directory.list().orEmpty().toSet()
        vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java] }
        // Each launched activity starts with a fresh, unsaved project ID.
        trackNewFile(vm.state.value.project.id)
    }

    @After fun cleanUp() {
        // Save a copy allocates its own ID. Find it by this test's unique name, even if the
        // assertion that the editor switched to that ID failed. Never delete a pre-test file.
        try {
            copyName?.let { name ->
                runBlocking { repository.list() }.projects.filter { it.name == name }
                    .forEach { owned += file(it.id) }
            }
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

    @Test fun saveACopyOfAnEditedProjectKeepsOriginalBytesAndSwitchesToTheCopy() {
        val id = vm.state.value.project.id
        val originalName = uniqueName("Original")
        val newName = uniqueName("Copy")
        copyName = newName
        nameField().performTextReplacement(originalName)
        save()
        ui.waitUntil(5_000) { !vm.state.value.busy && file(id).isFile }
        val original = load(id)
        assertEquals(originalName, original.name)
        val before = file(id).readBytes()

        chooseSquareCanvas()
        val edited = vm.state.value.project
        assertNotEquals(original.output, edited.output)
        save()
        awaitTag("save-conflict-rename")
        ui.onNodeWithTag("save-conflict-rename").performClick()
        awaitTag("save-as-name")
        // A copy must remain non-destructive when the second name is also taken.
        val taken = Project(name = uniqueName("Taken"))
        val takenFile = trackNewFile(taken.id)
        runBlocking { repository.save(taken) }
        val takenBytes = takenFile.readBytes()
        ui.onNodeWithTag("save-as-name").performTextReplacement(taken.name)
        ui.onNodeWithTag("save-as-copy").performClick()
        ui.waitUntil(5_000) { !vm.state.value.busy && vm.state.value.saveConflict?.name == taken.name }
        ui.onNodeWithTag("save-conflict-overwrite").assertDoesNotExist()
        assertArrayEquals(takenBytes, takenFile.readBytes())
        ui.onNodeWithTag("save-as-name").performTextReplacement(newName)
        assertArrayEquals(before, file(id).readBytes())
        ui.onNodeWithTag("save-as-copy").assertIsEnabled().performClick()
        ui.waitUntil(5_000) {
            val state = vm.state.value
            !state.busy && !state.dirty && state.project.id != id && state.project.name == newName
        }

        val active = vm.state.value.project
        assertFalse("Copy must get a fresh ID", file(active.id).name in preexisting)
        assertEquals(edited.copy(id = active.id, name = newName), active)
        assertEquals(original.copy(id = active.id, name = newName, output = edited.output), load(active.id))
        assertFieldValue("project-name", newName)
        assertEquals(original, load(id))
        assertArrayEquals(before, file(id).readBytes())
    }

    private fun uniqueName(prefix: String) = "$prefix-${UUID.randomUUID()}"
    private fun file(id: String) = directory.resolve("$id.json")
    private fun trackNewFile(id: String) = file(id).also {
        assertFalse("Refusing to reuse an existing project file", it.exists())
        owned += it
    }
    private fun load(id: String) = runBlocking { repository.load(id) }
    private fun hasTag(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun awaitTag(tag: String) = ui.waitUntil(5_000) { !vm.state.value.busy && hasTag(tag) }

    private fun editorNode(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.onNodeWithTag("editor-list").performScrollToNode(matcher)
        return ui.onNode(matcher)
    }
    private fun nameField() = editorNode(hasTestTag("project-name"))
    private fun assertFieldValue(tag: String, expected: String) {
        assertEquals(expected, ui.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }
    private fun save() { editorNode(hasTestTag("save-project")).assertIsEnabled().performClick() }
    private fun chooseSquareCanvas() {
        editorNode(hasText("1:1")).performClick()
        assertEquals(Canvas.SQUARE, vm.state.value.project.output.canvas)
    }
}
