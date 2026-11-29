package dev.pocketcut

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.*
import dev.pocketcut.data.SampleMusic
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class LiveTimelineUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val resolver get() = instrumentation.targetContext.contentResolver
    private val fixtures = mutableListOf<Uri>()
    private fun fixture(asset: String, ms: Long): VideoClip {
        val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "timeline-fixture-$asset.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4"); put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        fixtures += uri
        instrumentation.context.assets.open("film-preview/$asset.mp4").use { input -> requireNotNull(resolver.openOutputStream(uri)).use { input.copyTo(it) } }
        return VideoClip(uri = uri.toString(), name = asset, sourceDurationMs = ms)
    }
    @After fun cleanup() { fixtures.forEach { resolver.delete(it, null, null) } }
    private val strip get() = ui.onNodeWithTag("video-strip")
    private val ruler get() = ui.onNodeWithTag("edit-ruler")
    private fun attachedPlayer() = ui.activity.requireViewById<ViewGroup>(android.R.id.content)
        .descendants.filterIsInstance<PlayerView>().singleOrNull()?.player
    private fun player() = requireNotNull(attachedPlayer())
    private fun seek(ms: Long) = ruler.performSemanticsAction(SemanticsActions.SetProgress) { it(ms.toFloat()) }
    private fun text(label: String) = ui.onNodeWithText(label)
    private fun startOf(row: SemanticsNodeInteraction): Long {
        val range = row.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.HorizontalScrollAxisRange]
        return ui.runOnUiThread { range.value().toLong() }
    }
    private fun clipSetup(clips: List<VideoClip>, music: List<MusicTrack> = emptyList()) = ui.runOnIdle {
        ViewModelProvider(ui.activity)[EditorViewModel::class.java].also { vm -> vm.change { it.copy(clips = clips, musicTracks = music) } }
    }

    @Test fun splitTwiceRemoveMiddleUndoMoveAndTrimWithoutLeavingStrip() {
        val source = fixture("portrait", 12_000).copy(trimStartMs = 2_000, speed = 2f)
        val vm = clipSetup(listOf(source)); val initial = vm.state.value.project
        // The entire five-second film fits at 1×. Tap 20% to cut ~one second of output, not
        // one second of source. Use real touches throughout; no vertical scroll to an inspector.
        strip.performTouchInput { click(Offset(width * .2f, height * .5f)) }
        text("Split").assertIsDisplayed().assertIsEnabled().performClick()
        val firstEnd = vm.state.value.project.clips.first().trimEndMs
        assertTrue("source trim + speed must be applied once: $firstEnd", firstEnd in 3980..4020)
        assertEquals(vm.state.value.project.clips.last().id, vm.state.value.selectedId)
        // Move the ruler line continuously across the second segment, then make the second cut.
        ruler.performTouchInput { swipe(Offset(width * .2f, height * .8f), Offset(width * .6f, height * .8f), 400) }
        text("Split").assertIsDisplayed().performClick()
        val three = vm.state.value.project
        assertEquals(3, three.clips.size); assertTrue(three.clips[1].trimEndMs in 7920..8080)
        assertEquals(initial.durationMs, three.durationMs)
        strip.performTouchInput { click(Offset(width * .4f, height * .5f)) }
        assertEquals(three.clips[1].id, vm.state.value.selectedId)
        text("Remove").assertIsDisplayed().performClick()
        assertEquals(listOf(three.clips.first(),three.clips.last()), vm.state.value.project.clips)
        text("Undo").performClick(); assertEquals(three, vm.state.value.project)
        text("Redo").performClick()
        // Hold the first remaining segment and drop it on the last one.
        strip.performTouchInput {
            down(Offset(width * .1f, height * .5f)); advanceEventTime(750)
            moveTo(Offset(width * .12f, height * .5f)); moveTo(Offset(width * .8f, height * .5f), 160); up()
        }
        val moved = vm.state.value.project
        assertEquals(listOf(three.clips.last(), three.clips.first()), moved.clips)
        assertEquals(three.clips.first().id, vm.state.value.selectedId)
        text("Move").performClick(); text("Position 1 · portrait").performClick()
        assertEquals(three.clips.first(), vm.state.value.project.clips.first())
        seek(350); text("Trim").performClick(); text("Trim start to line").performClick()
        assertEquals(2700, vm.state.value.project.clips.first().trimStartMs)
        seek(300); text("Trim").performClick(); text("Trim end to line").performClick()
        assertEquals(3300, vm.state.value.project.clips.first().trimEndMs)
        text("Remove").performClick(); text("Remove").performClick()
        assertTrue(vm.state.value.project.clips.isEmpty()); text("Undo").performClick()
        assertEquals(1, vm.state.value.project.clips.size)
    }

    @Test fun browseEachRowWithoutMovingOtherRowOrPlayheadThenSeekInItsOwnCoordinates() {
        val a = fixture("red", 1000); val b = fixture("portrait", 12_000)
        val vm = clipSetup(listOf(a,b)); val snapshot = vm.state.value.project
        ui.waitUntil(12_000) { ui.runOnUiThread { attachedPlayer()?.playbackState == Player.STATE_READY } }
        strip.performTouchInput { swipe(Offset(width * .85f, height * .8f), Offset(width * .1f, height * .8f), 350) }
        val footage = startOf(strip)
        assertEquals(5000L, footage); assertEquals(0L, startOf(ruler))
        ui.onNodeWithContentDescription("Transition: Cut, clips 1 and 2").assertDoesNotExist()
        ruler.performTouchInput { swipe(Offset(width * .8f, height * .2f), Offset(width * .5f, height * .2f), 350) }
        val ticks = startOf(ruler)
        assertTrue("ruler offset $ticks", ticks in 1600..2600); assertEquals(footage, startOf(strip))
        ui.runOnIdle {
            assertEquals(0L, player().currentPosition); assertFalse(player().playWhenReady)
            assertEquals(a.id, vm.state.value.selectedId); assertSame(snapshot, vm.state.value.project)
        }
        fun pausedNear(ms: Long) = ui.waitUntil(8_000) { ui.runOnUiThread {
            attachedPlayer()?.let { !it.playWhenReady && it.playbackState == Player.STATE_READY && kotlin.math.abs(it.currentPosition - ms) <= 35 } == true
        } }
        // Same x, different film times. Neither explicit seek should recenter the other row.
        strip.performTouchInput { click(Offset(width * .25f, height * .8f)) }; pausedNear(footage + 2000)
        assertEquals(ticks, startOf(ruler)); assertEquals(b.id, vm.state.value.selectedId)
        ruler.performTouchInput { click(Offset(width * .25f, height * .2f)) }; pausedNear(ticks + 2000)
        assertEquals(footage, startOf(strip))
        // Recreate while browsing. Centers are UI state, not project edits.
        ui.activityRule.scenario.recreate(); pausedNear(ticks + 2000)
        assertEquals(ticks, startOf(ruler)); assertEquals(footage, startOf(strip))
        text("Split").performClick()
        val cut = vm.state.value.project.clips
        assertEquals(3, cut.size); assertTrue(kotlin.math.abs(cut[1].trimEndMs - (ticks + 2000 - 1000)) <= 10)
        assertEquals(cut[1].trimEndMs, cut[2].trimStartMs); assertEquals(footage, startOf(strip))
        text("Undo").performClick()
        seek(12_000); pausedNear(12_000); text("Follow playhead").performClick()
        assertEquals(5000L, startOf(strip)); assertEquals(5000L, startOf(ruler)); text("Follow playhead").assertDoesNotExist()
        text("1×").performClick(); text("Show whole film").performClick()
        strip.performTouchInput { swipe(Offset(width * .8f, height * .8f), Offset(width * .2f, height * .8f), 300) }
        assertEquals(0L, startOf(strip)); pausedNear(12_000)
        assertSame(snapshot, vm.state.value.project)
    }

    @Test fun musicFadePresetsUpdateOnlyTheChosenFadeAndStayInSyncWithItsSlider() {
        val first = SampleMusic.LANTERNS.track(instrumentation.targetContext)
        val second = SampleMusic.DRIFT.track(instrumentation.targetContext)
        val vm = clipSetup(listOf(fixture("blue", 1000)), listOf(first, second))
        ui.onNodeWithTag("music-beyond-end").performScrollTo().performClick()
        fun preset(fade: String, value: String) = ui.onNode(hasText("$value s") and
            hasAnyAncestor(hasContentDescription("$fade presets")))
        fun check(inMs: Long, outMs: Long) = ui.runOnIdle {
            assertEquals(listOf(first, second.copy(fadeInMs = inMs, fadeOutMs = outMs)), vm.state.value.project.musicTracks)
        }
        preset("Fade in", "2.5").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        check(2500, 0)
        preset("Fade out", "7.5").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        check(2500, 7500)
        preset("Fade in", "5").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        text("Fade in · 5 s").assertExists()
        check(5000, 7500)
        preset("Fade in", "5").performClick() // Already selected: no extra undo step.
        ui.runOnIdle { vm.undo() }; check(2500, 7500)
        preset("Fade in", "2.5").assertIsSelected()
        ui.onNodeWithContentDescription("Fade in").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(3.125f) }
        check(3125, 7500)
        for (value in listOf("2.5", "5", "7.5")) preset("Fade in", value).assertIsNotSelected()
        preset("Fade out", "7.5").assertIsSelected()
    }

    @Test fun makeRoomForSecondClipThenEditItsOwnFadesJoinAndOrder() {
        val first = SampleMusic.LANTERNS.track(instrumentation.targetContext)
        val second = SampleMusic.STEPS.track(instrumentation.targetContext)
        val vm = clipSetup(listOf(fixture("blue", 1000)), listOf(first, second))
        fun tag(s: String) = ui.onNodeWithTag(s)
        fun setTime(tagName: String, seconds: String) {
            tag(tagName).performScrollTo().performTextReplacement(seconds)
            tag("apply-$tagName").performScrollTo().performClick()
        }
        fun fade(label: String) = ui.onNodeWithContentDescription(label).performScrollTo()
        fun setFade(label: String, seconds: Float) = fade(label).performSemanticsAction(SemanticsActions.SetProgress) { it(seconds) }
        fun close() { tag("close-music-inspector").performClick() }
        fun select(id: String) {
            tag("music-clip-selector").performScrollTo().performClick(); tag("select-music-$id").performClick()
        }
        tag("music-beyond-end").performScrollTo().performClick()
        assertEquals(second.id, vm.state.value.selectedMusicId)
        tag("edit-previous-music").performScrollTo().performClick()
        tag("music-trim-end").performScrollTo().performTextReplacement("0.6")
        text("Trim song").performScrollTo().performClick()
        val beforeDrag = vm.state.value.project
        val slider = fade("Fade in")
        slider.performTouchInput {
            down(centerLeft); moveTo(center); moveTo(Offset(width * .75f, centerY))
        }
        ui.runOnIdle { assertSame(beforeDrag, vm.state.value.project) }
        slider.performTouchInput { up() }
        ui.runOnIdle {
            assertTrue(vm.state.value.project.musicTracks.first().fadeInMs in 6_000..9_000)
            vm.undo(); assertEquals(beforeDrag, vm.state.value.project)
        }
        setFade("Fade in", .1f); setFade("Fade out", .2f)
        tag("music-join-overlap").performScrollTo().performClick(); setTime("music-overlap", "0.15")
        val editedFirst = vm.state.value.project.musicTracks.first()
        assertEquals(600L, editedFirst.trimEndMs); assertEquals(100L, editedFirst.fadeInMs)
        assertEquals(200L, editedFirst.fadeOutMs); assertEquals(150L, editedFirst.crossfadeToNextMs)
        // A cut temporarily disables the overlap; reverting it leaves the clip's manual fades intact.
        tag("music-join-cut").performScrollTo().performClick(); assertEquals(0L, vm.state.value.project.musicTracks.first().crossfadeToNextMs)
        tag("music-join-overlap").performScrollTo().performClick(); setTime("music-overlap", "0.15")
        select(second.id); tag("music-film-range").assertTextEquals("In film: 0.45–1 s")
        setFade("Fade in", .03f); setFade("Fade out", .04f)
        val editedSecond = vm.state.value.project.musicTracks.last()
        assertEquals(30L, editedSecond.fadeInMs); assertEquals(40L, editedSecond.fadeOutMs)
        assertEquals(editedFirst, vm.state.value.project.musicTracks.first())
        tag("music-move-before").performScrollTo().performClick()
        assertEquals(listOf(editedSecond, editedFirst), vm.state.value.project.musicTracks)
        assertEquals(second.id, vm.state.value.selectedMusicId)
        tag("music-move-after").performScrollTo().performClick()
        assertEquals(listOf(editedFirst, editedSecond), vm.state.value.project.musicTracks)
        close(); tag("music-beyond-end").assertDoesNotExist()
        tag("music-interval-${first.id}").assertExists(); tag("music-interval-${second.id}").assertExists()
        // A positive gap overrides the overlap; positioning the second clip edits only its own gap.
        seek(800); tag("music-interval-${second.id}").performClick(); text("Start music at playhead").performClick()
        assertEquals(200L, vm.state.value.project.musicTracks.last().startAtMs)
        assertEquals(editedFirst, vm.state.value.project.musicTracks.first())
        tag("music-interval-${second.id}").performClick(); text("Remove music track").performClick()
        assertEquals(listOf(editedFirst), vm.state.value.project.musicTracks)
        text("Undo").performClick(); assertEquals(second.id, vm.state.value.project.musicTracks.last().id)
    }

    @Test fun playbackContinuesWhileBrowsingUntilATapSeeksAndPositionsMusic() {
        val a = fixture("red", 1000); val b = fixture("portrait", 12_000)
        val music = MusicTrack(a.uri, "Fixture song", sourceDurationMs = 1000, loop = false)
        val vm = clipSetup(listOf(a,b), listOf(music))
        ui.waitUntil(12_000) { ui.runOnUiThread { attachedPlayer()?.playbackState == Player.STATE_READY } }
        ui.runOnIdle { player().play() }
        ui.waitUntil(5_000) {
            val line = ruler.fetchSemanticsNode() // Fetch the current semantics snapshot, not the pre-play snapshot.
            ui.runOnUiThread { line.config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo].current > 300f }
        }
        val beforeDrag = ui.runOnUiThread { player().currentPosition }
        strip.performTouchInput { swipe(Offset(width * .8f, height * .8f), Offset(width * .3f, height * .8f), 400) }
        val offset = startOf(strip); assertTrue(offset > 2000)
        ui.onNodeWithTag("music-interval-${music.id}").assertDoesNotExist()
        ui.waitUntil(4_000) { ui.runOnUiThread { player().isPlaying && player().currentPosition > beforeDrag } }
        assertEquals(a.id, vm.state.value.selectedId)
        val rulerOffset = startOf(ruler)
        strip.performTouchInput { click(Offset(width * .25f, height * .8f)) }
        val expected = offset + 2000
        ui.waitUntil(8_000) { ui.runOnUiThread { !player().playWhenReady && player().playbackState == Player.STATE_READY && kotlin.math.abs(player().currentPosition - expected) < 35 } }
        assertEquals(rulerOffset, startOf(ruler))
        assertEquals(b.id, vm.state.value.selectedId)
        seek(4500); ui.onNodeWithTag("timeline-music").performTouchInput { click() }
        text("Start music at playhead").performClick()
        assertEquals(4500L, vm.state.value.project.musicTracks.single().startAtMs)
        ui.onNodeWithTag("music-interval-${music.id}").assertIsDisplayed()
        ui.onNodeWithTag("timeline-music").performClick(); text("Remove music track").performClick()
        assertTrue(vm.state.value.project.musicTracks.isEmpty()); text("Undo").performClick()
        assertEquals(4500L, vm.state.value.project.musicTracks.single().startAtMs)
        text("1×").performClick(); text("Show whole film").performClick()
        strip.performTouchInput { click(Offset(width * .9f, height * .5f)) }
        ui.waitUntil(8_000) { ui.runOnUiThread { player().currentPosition in 11550..11850 && !player().playWhenReady } }
    }
}
