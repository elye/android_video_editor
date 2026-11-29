package dev.pocketcut

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.Project
import dev.pocketcut.core.ProjectCodec
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpenProjectUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun scrollOlderSavesDismissOrOpenTheTappedRowById() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Duplicate names on purpose: reopening must use the clicked ID, not text or list position.
        val fixtures = List(24) { Project(name = "Project picker test") }
        val created = mutableListOf<File>()
        val vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java] }
        val initial = vm.state.value.project
        val list = ui.onNodeWithTag("saved-project-list")
        val close = ui.onNodeWithText("Close")
        fun openPicker() {
            ui.onNodeWithText("Open").performClick()
            ui.waitUntil(5_000) { ui.onAllNodesWithTag("saved-project-list").fetchSemanticsNodes().isNotEmpty() }
        }
        try {
            val now = System.currentTimeMillis()
            val directory = context.filesDir.resolve("projects")
            assertTrue(directory.isDirectory || directory.mkdirs())
            fixtures.forEachIndexed { index, p ->
                // Simulate older on-disk saves; the current Save UI prevents creating duplicate names.
                val file = directory.resolve("${p.id}.json")
                assertTrue(file.createNewFile()); created += file
                file.writeText(ProjectCodec.encode(p))
                assertTrue(file.setLastModified(now - (fixtures.size - index) * 1_000L))
            }
            openPicker()
            val ids = fixtures.map { it.id }
            assertEquals(ids.reversed(), vm.state.value.savedProjects.map { it.id }.filter { it in ids })
            val target = fixtures.first()
            fun row() = ui.onNodeWithTag("saved-project-${target.id}")
            row().assertDoesNotExist()
            list.performTouchInput { swipeUp() }
            val scroll = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertTrue("Swiping should move the list", ui.runOnIdle { scroll.value() } > 0f)
            close.assertIsDisplayed().performClick()
            list.assertDoesNotExist(); assertEquals(initial, vm.state.value.project)

            openPicker()
            list.performScrollToKey(target.id)
            close.assertIsDisplayed()
            row().assertIsDisplayed().assertHasClickAction().assertTextContains("0 clips · Saved", substring = true).performClick()
            ui.waitUntil(5_000) { vm.state.value.project.id == target.id }
            assertEquals(target, vm.state.value.project); list.assertDoesNotExist()
        } finally {
            created.forEach { it.delete() } // Only the files created by this test.
        }
    }
}
