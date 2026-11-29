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

    private fun selectSample(song: SampleMusic) {
        ui.onNodeWithTag("sample-selector").performClick()
        ui.onNodeWithTag("select-${song.slug}").performScrollTo().performClick()
    }

    @Test fun duplicateSourcesHaveIndependentPickerTargetsAndCancelledOrStaleResultsCannotEdit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val a = SampleMusic.LANTERNS.track(context)
        val b = SampleMusic.LANTERNS.track(context)
        ui.runOnIdle {
            val vm = ViewModelProvider(ui.activity)[EditorViewModel::class.java]
            vm.change { it.copy(musicTracks = listOf(a, b)) }
            val initial = vm.state.value.project
            vm.openMusicPicker(a.id); vm.chooseMusicFile(); vm.importMusic(null)
            assertSame(initial, vm.state.value.project)
            // Picker selection is not the inspector selection or a URI lookup.
            vm.openMusicPicker(b.id); vm.selectMusic(a.id); vm.useLibraryMusic(SampleMusic.DRIFT.track(context))
            val tracks = vm.state.value.project.musicTracks
            assertEquals(a, tracks.first()); assertEquals(b.id, tracks.last().id)
            assertEquals(SampleMusic.DRIFT.uri(context).toString(), tracks.last().uri)
            vm.openMusicPicker(b.id); vm.removeMusic(b.id)
            val afterRemoval = vm.state.value.project
            vm.useLibraryMusic(SampleMusic.STEPS.track(context))
            assertSame(afterRemoval, vm.state.value.project); assertEquals(listOf(a), afterRemoval.musicTracks)
        }
    }

    @Test fun previewCancelAppendAndReplaceSpecificSourceWithoutChangingItsNeighbor() {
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
            assertTrue(vm.state.value.project.musicTracks.isEmpty())
            // Selecting a different sample stops the preview; neither selection nor Cancel edits the project.
            selectSample(SampleMusic.STEPS)
            ui.onNodeWithTag("preview-paper-lanterns").assertDoesNotExist()
            ui.onNodeWithText("Cancel").performClick(); assertTrue(vm.state.value.project.musicTracks.isEmpty())
            lane.performClick(); ui.onNodeWithTag("use-paper-lanterns").performClick()
            val first = vm.state.value.project.musicTracks.single()
            assertEquals(SampleMusic.LANTERNS.uri(context).toString(), first.uri)
            lane.performClick(); ui.onNodeWithText("Add another music clip").performClick()
            selectSample(SampleMusic.HOP); ui.onNodeWithText("1:04 · Upbeat swing jazz quartet").assertExists()
            ui.onNodeWithTag("use-corner-table-hop").performClick()
            val original = vm.state.value.project.musicTracks
            val second = original.last()
            assertEquals(2, original.size); assertEquals(first, original.first()); assertNotEquals(first.id, second.id)
            assertEquals(second.id, vm.state.value.selectedMusicId); assertEquals(SampleMusic.HOP.uri(context).toString(), second.uri)
            ui.onNodeWithTag("music-beyond-end").assertExists()
            // Selecting the visible first interval targets Replace there, not the last appended clip.
            ui.onNodeWithTag("music-interval-${first.id}").performClick(); ui.onNodeWithText("Replace music").performClick()
            selectSample(SampleMusic.DRIFT); ui.onNodeWithTag("use-blue-hour-drift").performClick()
            val replaced = vm.state.value.project.musicTracks
            assertEquals(2, replaced.size); assertEquals(first.id, replaced.first().id); assertEquals(second, replaced.last())
            assertEquals(SampleMusic.DRIFT.uri(context).toString(), replaced.first().uri)
            ui.onNodeWithText("Undo").performClick(); assertEquals(original, vm.state.value.project.musicTracks)
            ui.onNodeWithText("Redo").performClick(); assertEquals(replaced, vm.state.value.project.musicTracks)
        } finally { resolver.delete(source, null, null) }
    }
}
