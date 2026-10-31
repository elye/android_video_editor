package dev.pocketcut

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.Project
import dev.pocketcut.core.VideoClip
import dev.pocketcut.data.ProjectRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Requires an explicitly selected test device. Does not read or alter user media. */
@RunWith(AndroidJUnit4::class)
class ProjectStorageTest {
    @Test fun savesAndReopensVersionedProject() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = ProjectRepository(context)
        val project = Project(name = "Storage instrumentation fixture", clips = listOf(
            VideoClip(uri = "content://fixture/video/1", name = "Fixture", sourceDurationMs = 5_000),
        ))
        try {
            repository.save(project)
            assertEquals(project, repository.load(project.id))
            assertTrue(repository.list().projects.any { it.id == project.id })
        } finally {
            // Remove only the test's freshly generated project UUID.
            context.filesDir.resolve("projects/${project.id}.json").delete()
        }
    }
}
