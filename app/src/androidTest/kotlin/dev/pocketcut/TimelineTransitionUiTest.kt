package dev.pocketcut

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.TransitionKind
import dev.pocketcut.core.VideoClip
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimelineTransitionUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun tappingFirstJoinWhileSecondClipIsSelectedOpensEditorAndChangesOnlyThatJoin() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val resolver = instrumentation.targetContext.contentResolver
        val fixtures = mutableListOf<Uri>()
        fun fixture(name: String): VideoClip {
            // Private pending entries, addressed only by the URIs returned by our own inserts.
            val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "transition-test-$name.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }))
            fixtures.add(uri)
            instrumentation.context.assets.open("film-preview/$name.mp4").use { input ->
                requireNotNull(resolver.openOutputStream(uri)).use { output -> input.copyTo(output) }
            }
            return VideoClip(uri = uri.toString(), name = "$name.mp4", sourceDurationMs = 1_000)
        }
        try {
            val first = fixture("red"); val second = fixture("blue")
            val vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java].also { vm ->
                vm.change { it.copy(clips = listOf(first, second)) }; vm.select(second.id)
            } }
            ui.onNodeWithTag("editor-list").performScrollToKey("timeline")
            ui.onNodeWithContentDescription("Transition: Cut, clips 1 and 2").performTouchInput { click() }
            ui.onNodeWithText("Edit transition").assertIsDisplayed()
            ui.onNodeWithText("Clip 1: red.mp4").assertIsDisplayed()
            ui.onNodeWithText("Clip 2: blue.mp4").assertIsDisplayed()
            ui.onNodeWithText("Fade through white").performClick()
            ui.onNodeWithText("Cancel").performClick()
            ui.onNodeWithContentDescription("Transition: Cut, clips 1 and 2").assertIsDisplayed().performTouchInput { click() }
            ui.onNodeWithText("Fade through black").performClick()
            ui.onNodeWithText("Apply").performClick()
            ui.onNodeWithText("Edit transition").assertDoesNotExist()
            ui.onNodeWithContentDescription("Transition: Fade through black, clips 1 and 2").assertIsDisplayed()
            ui.runOnIdle {
                assertEquals(second.id, vm.state.value.selectedId)
                assertEquals(TransitionKind.FADE_BLACK, vm.state.value.project.clips.first().transitionToNext.kind)
                assertEquals(TransitionKind.NONE, vm.state.value.project.clips.last().transitionToNext.kind)
                vm.undo()
            }
            ui.onNodeWithContentDescription("Transition: Cut, clips 1 and 2").assertIsDisplayed()
        } finally { fixtures.forEach { resolver.delete(it, null, null) } }
    }
}
