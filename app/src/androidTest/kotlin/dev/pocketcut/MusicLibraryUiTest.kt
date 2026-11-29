package dev.pocketcut

import android.content.ContentValues
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.VideoClip
import dev.pocketcut.data.SampleMusic
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MusicLibraryUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun timelineLibraryPreviewsWithoutEditingAndCanUseReplaceOrCancel() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val resolver = context.contentResolver
        val source = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "music-library-fixture-blue.mp4"); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        try {
            instrumentation.context.assets.open("film-preview/blue.mp4").use { input -> requireNotNull(resolver.openOutputStream(source)).use { input.copyTo(it) } }
            val vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java].also { vm -> vm.change {
                it.copy(clips = listOf(VideoClip(uri = source.toString(), name = "Blue", sourceDurationMs = 1000)))
            } } }
            val lane = ui.onNodeWithTag("timeline-music")
            lane.performClick()
            ui.onNodeWithText("Music library").assertIsDisplayed()
            ui.onNodeWithText("Choose audio file…").assertIsDisplayed()
            ui.onNodeWithTag("preview-paper-lanterns").performClick()
            ui.waitUntil(10_000) { ui.onAllNodesWithText("Playing preview · 1:12").fetchSemanticsNodes().isNotEmpty() }
            assertNull(vm.state.value.project.music)
            ui.onNodeWithText("Cancel").performClick(); assertNull(vm.state.value.project.music)
            lane.performClick(); ui.onNodeWithTag("use-paper-lanterns").performClick()
            assertEquals(SampleMusic.LANTERNS.track(context), vm.state.value.project.music)
            lane.performClick(); ui.onNodeWithText("Replace music").performClick()
            val list = ui.onNodeWithTag("sample-list"); list.performScrollToIndex(2)
            ui.onNodeWithTag("use-blue-hour-drift").performClick()
            assertEquals(SampleMusic.DRIFT.track(context), vm.state.value.project.music)
            ui.onNodeWithText("Undo").performClick(); assertEquals(SampleMusic.LANTERNS.track(context), vm.state.value.project.music)
        } finally { resolver.delete(source, null, null) }
    }
}
