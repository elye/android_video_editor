package dev.pocketcut

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoEditorUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun addMediaSheetIsDismissibleWithoutChangingProject() {
        val vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java] }
        val before = vm.state.value.project
        ui.onNodeWithTag("add-media").performClick()
        ui.onNodeWithText("Add to your story").assertIsDisplayed()
        ui.onNodeWithTag("pick-mixed-media").assertIsDisplayed()
        ui.onNodeWithTag("pick-photos").assertIsDisplayed()
        ui.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithText("Add to your story").assertDoesNotExist()
        ui.runOnIdle { assertEquals(before, vm.state.value.project) }
    }

    @Test fun photoDurationMotionAndJoinAreReachableAndUndoable() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val resolver = instrumentation.targetContext.contentResolver
        val fixtures = mutableListOf<Uri>()
        fun photo(color: Int): VideoClip {
            val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "pocketcut-ui-photo-${newId()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }))
            fixtures.add(uri)
            val bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(color)
                requireNotNull(resolver.openOutputStream(uri)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { bitmap.recycle() }
            return VideoClip(uri = uri.toString(), name = "Photo", sourceDurationMs = 5_000, mediaKind = MediaKind.IMAGE)
        }
        try {
            val first = photo(Color.RED); val second = photo(Color.BLUE)
            val vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java].also {
                it.change { p -> p.copy(clips = listOf(first, second)) }; it.select(first.id)
            } }
            ui.onNodeWithTag("editor-list").performScrollToKey("inspector")
            ui.onNodeWithTag("photo-duration-3000").performScrollTo().performClick()
            ui.runOnIdle { assertEquals(3_000L, vm.state.value.selected!!.outputDurationMs) }
            ui.onNodeWithTag("quick-motion").performClick()
            ui.onNodeWithText("Zoom in").performScrollTo().assertIsDisplayed().performClick()
            ui.runOnIdle {
                assertNotNull("Motion edit failed: ${vm.state.value.message}; locked=${vm.state.value.locked}", vm.state.value.selected!!.motion)
                assertEquals(3_000L, vm.state.value.selected!!.motion!!.end.sourceMs)
            }
            ui.onNodeWithText("Duration", useUnmergedTree = true).performScrollTo().performClick()
            ui.onNodeWithTag("photo-duration").performScrollTo().performTextReplacement("0")
            ui.onNodeWithTag("apply-photo-duration").assertIsNotEnabled()
            ui.onNodeWithTag("photo-duration").performTextReplacement("7.5")
            ui.onNodeWithTag("apply-photo-duration").performScrollTo().performClick()
            ui.runOnIdle {
                assertEquals(7_500L, vm.state.value.selected!!.outputDurationMs)
                assertEquals(7_500L, vm.state.value.selected!!.motion!!.end.sourceMs)
                vm.undo()
                assertEquals(3_000L, vm.state.value.selected!!.outputDurationMs)
            }
            ui.onNodeWithTag("quick-transition").performClick()
            ui.onNodeWithText("Edit transition").assertIsDisplayed()
            ui.onNodeWithText("Cross dissolve").performScrollTo().performClick()
            ui.onNodeWithText("Apply").performClick()
            ui.runOnIdle {
                assertEquals(TransitionKind.CROSS_DISSOLVE, vm.state.value.project.clips.first().transitionToNext.kind)
                assertEquals(7_400L, vm.state.value.project.durationMs)
                vm.undo()
                assertEquals(8_000L, vm.state.value.project.durationMs)
            }
            ui.onNodeWithTag("quick-music").performClick()
            ui.onNodeWithText("Music library").assertIsDisplayed()
        } finally { fixtures.forEach { resolver.delete(it, null, null) } }
    }
}
