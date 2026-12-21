# Validation record

## v0.7.0 photos and visual transitions

- `bash scripts/check.sh --offline` passed after the rendered-preview fallback: 124 core and 39 app JVM tests, 5 Python packaging tests, app/test APK builds, and lint (0 errors, 6 warnings). The debug APK identifies as 0.7.0, code 13; project schema is 6.
- On a disposable API 35 arm64 emulator at 720×1280, density 320 (360 dp), photo import tests and both media-first UI tests passed. The UI test exercises photo duration, motion, invalid duration rejection, undo, dissolve selection and the music shortcut. No personal device was modified.
- All three photo rendering tests passed after normalizing Media3 image duration to the trimmed virtual source span. Real preview and decoded MP4 checks cover a photo-only film, a photo followed by video, and split-photo pieces, with motion, music and finite expected duration. Source bytes remain unchanged; test cleanup targets only fixtures created by each test.
- Decoded cross-dissolve export verified two live moving inputs and opposing source-audio ramps. Source-tone expectations account for the pinned Media3 speed processor's pitch scaling. Direct live multi-input preview stalled in both ImageReader and actual PlayerView at a secondary gap-to-video boundary; a gap-free two-input control completed. The approved fallback renders the same composition to a temporary private MP4, then plays it with ExoPlayer.
- Eight focused fallback/device tests passed, covering moving pixels, seek/end, photo/music, viewport/player identity, invalidation, retry, cancellation for export, serial playback, and empty operation cache after cleanup. This verifies an accurate rendered preview, **not live multi-video CompositionPlayer support**. Reopening a dissolve preview rerenders it; full-resolution encoding costs local time and storage.
- Regression checks found that forcing the multi-input graph on serial films stalled cross-clip seeks. Serial CompositionPlayer now keeps its default single-input graph; the rendered dissolve path remains separate. All 14 targeted viewport, live-timeline and rendered-preview tests then passed. Viewport pixel checks hide the paused controller before sampling so its dimming layer is not mistaken for black letterboxing.
- Final full instrumentation run: **94/94 tests passed** on the disposable API 35 emulator at 360 dp width. The fullscreen test helper explicitly shows controls and suspends auto-hide while selecting orientation, eliminating a control-visibility race without weakening pixel assertions. Final repository checks also passed; debug APK signature and 16 KB alignment checks passed. The refreshed empty editor was visually inspected with all four bottom actions visible and readable system icons.
- Evidence is under `app/build/reports/photos-api35/` (`final-check.txt`, `final-device-tests.txt`, `editor-final.png`, and focused rendering/seek logs). All device checks used the disposable emulator, not physical hardware; device-specific codec support, thermal behavior and perceptual quality remain unverified.


## v0.6.0: music dropdown, audio clips and crossfades

- `bash scripts/check.sh --offline` passed: 113 core and 34 app JVM tests, 5 Python packaging tests, app/test APK builds, and lint (0 errors, 15 warnings). The debug APK identifies as 0.6.0, code 12, and passed signature and alignment checks. Schema tests cover versions 1–4 with and without a song, stable migrated IDs, independent duplicate-source edits, strict invalid data, and schema 5 round trips.
- All 37 instrumentation tests passed on the isolated API 35 arm64 AVD. At 360 dp wide, both music library tests and the timeline clip-editing test passed again. Tests cover dropdown preview/cancel, choosing the jazz track, append vs replace on a selected clip, undo/redo, making room with trims, separate fade settings, overlaps, reordering and removal.
- In a two-second red/blue film, a 440 Hz clip and a 960 Hz clip crossfade for 400 ms across the video cut. Frequency measurements in the final preview PCM sink **and** in audio decoded from a rendered MP4 verified each tone in its solo section, its absence outside its clip and opposing gain ramps during the overlap. A separate saved/reopened project with two trimmed bundled songs exported non-silent audio over silent footage. The planner tests also cover gaps, a cut partway through an overlap, independently applied clip fades and no three-way overlap.
- All six packaged M4As are stored uncompressed and match their source bytes; the original three recordings still match the previous release. FFprobe measured 80 s (Cedar Postcards), 90 s (Intervals of Light) and 64 s (Corner Table Hop), all stereo 44.1 kHz AAC. Integrated loudness was −16.0, −16.0 and −16.1 LUFS respectively. The six recordings total 7,703,781 bytes. The packaged license matches the source notice. Logs: `app/build/reports/audio-playlist-api35/`. No physical-device or subjective listening test was performed.

## v0.5.2: bundled original music

- `bash scripts/check.sh --offline` passed (102 core + 34 app JVM tests, 5 Python packaging tests, app/test APK builds and lint). The debug APK identifies as 0.5.2, code 11, and passed signature and alignment checks. Inspected the ZIP to confirm the three M4A resources are stored uncompressed and byte-identical to their source files, and the music license is packaged under `assets/licenses/`.
- FFprobe measured 72.000 s (Paper Lanterns), 96.000 s (Sidewalk Steps) and 120.000 s (Blue Hour Drift), all stereo 44.1 kHz AAC. The recordings total 4,264,024 bytes. FFmpeg full-track EBU R128 scans measured −16.0 LUFS integrated for each track; true peaks were −1.4, −2.1 and −4.9 dBFS respectively.
- All 29 instrumentation tests passed on the isolated API 35 arm64 AVD. Each private catalogue URI yielded the expected AAC format and duration; a nonzero PCM waveform was decoded near the end of each recording. The picker test exercised actual preview playback, cancel without changing the project, add, replace and undo. It also passed at 720×1280/density 320 (360 dp wide).
- Saved and reopened a project using a trimmed second of Sidewalk Steps over a video-only blue fixture; the normal export engine published its MP4 and the decoded exported audio had nonzero peaks across most bins. The test cleaned up only its own project and media entries. Evidence: `app/build/reports/sample-music-api35/`. No physical device or listening-panel check was performed.

## v0.5.1: independent timeline scrolling

- `bash scripts/check.sh --offline` passed: 102 core and 34 app JVM tests, 5 Python packaging tests, app/test APK builds and lint. The 0.5.1 debug APK (code 10) passed signature and alignment checks.
- All 26 Android instrumentation tests passed on the isolated API 35 arm64 AVD at 720×1600, density 220. The three timeline gesture tests also passed at 720×1280, density 320 (360 dp wide). Real swipes moved each viewport without moving the other, seeking the paused player, changing clip selection or editing the project. During playback browsing left the film running until an explicit tap.
- With a 13 s film at 1×, the footage window was panned to 5–13 s and the ruler to an earlier range. Tapping the same horizontal fraction in the two rows sought the different expected film times. The independent centers survived activity recreation; Split hit the expected source time after seeking on the ruler. Follow playhead realigned both windows without changing film time. Tests also cover music/joins following footage, Fit absorbing swipes without seeking, and playhead-handle scrubbing and drag reorder. Evidence: `app/build/reports/independent-scroll-api35/`. No physical device was used.

## v0.5.0: live timeline editing

- `bash scripts/check.sh --offline` passed: 101 core and 34 app JVM tests, 5 Python packaging tests, app/test APK builds and lint. Debug APK: version 0.5.0, code 9. Schema remains 4.
- All 25 Android instrumentation tests passed on the isolated API 35 arm64 AVD at 720×1600, density 220. The two new gesture tests also passed at 720×1280, density 320 (360 dp wide). Starting with a trimmed 2× clip, the tests tap the filmstrip and drag the ruler to split twice, remove the middle piece, undo/redo, long-press and drag to reorder, move to an explicit position, trim both edges, remove the last clip and undo. No vertical scroll to the inspector. A music test checks playback advancing the line, a swipe pausing and seeking across a join, placing and removing a music bed, undo and seeking in Fit view.
- Repeated cross-clip scrubs exposed a buffering stall past a short, non-looping music track. The graph now pads that track with explicit silence to film end; seek requests are coalesced during buffering. Five consecutive focused scrub runs passed after these changes. Thumbnail decoding stays off the UI thread, and bitmap publication explicitly returns to Main.
- Manual edited export on the AVD: opened a saved synthetic 8.010 s red/blue film, split twice, removed the 1.018 s middle piece, moved blue to position one, set music start to 1.003 s on the lane, and exported. Timeline duration: 6.992 s. `ffprobe`: 1280×720 H.264 (6.969 s), AAC (6.999 s). Decoded pixels were blue at 2 s and red at 5 s; in the blue shot, average audio level was −91.0 dB before the music start and −30.3 dB after. Screenshots, test logs and `timeline-cut-export.mp4` are in `app/build/reports/live-timeline-api35/`. Physical touch hardware and multi-video compositing were not tested or claimed.

## v0.4.4: full-screen picture coverage

- Reproduced on 0.4.3 with a rotation-tagged portrait clip fitted inside an existing 16:9 canvas: even with Fill selected, both side samples in a landscape window were `#000000`. Separately, with Android ignoring orientation requests, window-manager diagnostics showed a 720×540 compatibility window inside a 720×1600 display. These are distinct from borders encoded in source pixels.
- `bash scripts/check.sh --offline` passed (97 core + 34 app JVM tests; 5 Python packaging tests; debug/test APKs and lint). APK metadata identifies 0.4.4, code 8; signature and alignment verified. No personal device used.
- All 22 instrumentation tests passed on the isolated API 35 arm64 emulator at 720×1600. All six viewport tests passed again at 900×1200 with a simulated camera cutout. The test plays the tagged portrait shot inside a 16:9 project, samples within three pixels of each portrait display edge, switches to landscape while paused, compares Fill and Fit pixels, and seeks to a differently shaped second shot. Player identity and project snapshot are preserved. A separate 9:16 H.264 fixture has black borders encoded around a centered green rectangle: its corners remain black by default, turn green in playback at 3× zoom, and return to black in Fit.
- The restricted-orientation test passed separately with `ignoreOrientationRequest=true`, comparing the actual PlayerView dimensions to a full display screenshot after requesting landscape. Evidence: `app/build/reports/picture-fill-api35/`. Physical phone/OEM behavior and the reported user's particular movie were not tested.

## v0.4.3: portrait framing and full-screen orientation

- `bash scripts/check.sh --offline` passed: 96 core and 34 app JVM tests, 5 Python packaging tests, app/test APK builds and lint. The 0.4.3 debug APK (code 7) passed signature and alignment checks. Core tests include square, missing dimensions, quarter-turn rotation, multi-import, manual/saved canvas and undo/redo.
- All 19 Android instrumentation tests passed on the isolated API 35 arm64 emulator with a 720×1600 display. Real H.264 fixtures contain red, green and blue bands: one is coded 180×320; the other is 320×180 with a 90° display matrix. Both went through the editor import path. With the film paused, screen pixels at 3% and 97% on both axes show the expected colours in full-screen Fill. The tests also check match-film on a landscape project, portrait/landscape overrides, playing/paused continuity, player/view identity and Back restoring the editor orientation policy. All three viewport tests also passed at 720×1280.
- Picker-to-export check: opened the tagged portrait file from Downloads, entered full screen, compared the same upper pixel (red in Fill, black in Fit), then chose Follow device. With Android auto-rotate enabled, simulated gravity rotated the window to 1600×720 and back to 720×1600. A separate playing pass showed 0:01 in portrait, 0:04 in landscape and 0:06 back in portrait. Exited and exported from the editor. `ffprobe`: 12.000 s H.264, coded 1280×720 with 90° rotation (display 720×1280), plus AAC. Decoded upright pixels at 3 s were red above, green in the middle and blue below. Captures, MP4 and instrumentation log: `app/build/reports/portrait-api35/`. Physical phones, foldables and vendor-specific orientation restrictions are unverified.

## v0.4.2: inline film preview and full screen

- `bash scripts/check.sh --offline` passed (93 core and 34 app JVM tests, 5 Python packaging tests, app/test APK builds and lint). The debug APK identifies as 0.4.2, code 6, and passed signature and alignment checks.
- All 17 instrumentation tests passed on the isolated API 35 arm64 emulator. `FilmViewportUiTest` verifies the main player initially pauses at zero with the entire two-second film loaded despite the second clip being selected. It plays across the join, seeks into clip two, checks the same player and view and preserved paused position on expand/return/Back, and checks full activity bounds. A screenshot pixel outside the fitted video must be blue in Fill mode even while paused.
- Manual check with the saved eight-second captioned red/blue film: paused upper display pixels were black in Fit and red in Fill; there was no editor toolbar, title or reserved footer in full screen. Started playback inline, expanded during the red shot, and returned with Back; the inline player continued into the blue shot. Screenshots and device log: `app/build/reports/viewport-api35/`. Physical display cutouts, gesture navigation variants and other OEMs are not verified.

## v0.4.1: timeline transition button

On the isolated Android 15 (API 35) emulator, `TimelineTransitionUiTest` tapped the first card’s **Transition: Cut** with the second clip selected. The dialog appeared with both names. Cancelling a white fade kept the cut; applying a black fade updated the first card without changing the second clip or its selection. Undo restored the cut. The full instrumentation suite passed (16 tests).

## v0.4.0 timeline review and animation (2026-11-29)

**Build:** macOS arm64, Java 17, compile SDK 36, target 35, min 29, Media3 1.10.1, project schema 4. `bash scripts/check.sh --offline` passed: 88 core and 34 app JVM tests (122 total; no failures or skips), 5 Python packaging tests, app/test APKs and lint. Lint had no errors. Development build, not a Play release.

**Android:** all 15 instrumentation tests passed on the dedicated API 35 arm64 Pixel Tablet emulator. These include real VFR/B-frame source index and exact-frame colour checks, decoded waveform/no-track cases, a multi-clip colour join, motion pixels in selected/film playback and decoded export, and subtitles with a transition and music. The emulator used an isolated AVD and ADB server; no installation on a personal device. Physical hardware and full TalkBack testing are outstanding.

**Editor workflow:** picked synthetic red/audible and blue/silent videos, viewed source thumbnails and the measured waveform, changed timeline zoom and tapped a film-time thumbnail to select/seek the second clip. In the frame inspector applied a nonzero source trim. Imported one local SRT cue and exported a new SRT with the same text and source timestamps. Added a 0.6 s white dip and local looping AAC music at 35%, saved, reopened, previewed, exported and decoded the MP4. The preview and exported red shot both displayed “PocketCut review”; the transition frame at 4.01 s averaged RGB (203, 204, 254), followed by blue (0, 0, 253) at 4.42 s. At 6 s, inside the originally silent clip, exported audio measured −30.4 dB mean over 0.6 s. Output was 1280×720 H.264 (7.987 s) with AAC (8.044 s). This is not a sample-accurate A/V sync or perceptual-quality certification.

**Regressions found and fixed:** Media3 1.9.4 mis-timed the exported second clip at 0.5×; its 1 s lead plus 1.5 s animated shot produced 3.5 s of video instead of 2.5 s. On 1.10.1, decoded video duration and sampled motion pixels matched expectations. Media3 also reused the subtitle overlay after releasing its GL resources between clips; keeping the transparent bitmap valid fixes the combined export. Cross-clip thumbnail seeks now wait for the clip player to be ready before seeking while paused.

Local run evidence (ignored build artifacts): `app/build/reports/v04-api35/` contains the instrumentation log, timeline/frame/seek and preview screenshots, the animated two-clip export, and the editor's `caption-transition-music.mp4`. Tests use synthetic fixtures; HEVC/HDR camera media, memory/thermal limits, multi-device accessibility and real-speech accuracy still need validation.

## Whole-film preview update (2026-11-29)

- `bash scripts/check.sh --offline` passed after resolving Media3 1.9.4. The current reports show 62 core and 29 app JVM tests passing (91 total), 5 Python packaging tests passing, both debug APKs built, and lint with 0 errors and 12 warnings. The new PCM test checks fade gain after a seek inside a music repeat.
- The updated debug APK passed signature and 16 KB packaging alignment checks. Its manifest declares ACCESS_NETWORK_STATE, WAKE_LOCK and the app-scoped receiver permission; it has no INTERNET permission.
- All **6 instrumentation tests passed** on a fresh API 35 arm64 Pixel Tablet emulator. `FilmPreviewPlaybackTest` rendered the one-second red and blue H.264 fixtures in order with a delayed music repeat, reached `STATE_ENDED` and reported a two-second duration. The duration assertion runs after preparation/playback, not when Media3 may still report `TIME_UNSET`. The test inspects video pixels, not the audio waveform.
- UI check: extended the synthetic inputs to roughly four seconds each, selected both in Android's document picker, then tapped **Preview film**. The screen showed two clips; full-screen captures showed red before the join and blue afterwards. **Back to editor** returned to the edit session. One UI issue was visible: the preview heading and duration had low contrast on the dark background.
- Tapped **Export MP4** in the editor and pulled the resulting MP4 from the disposable emulator's `Movies/PocketCut` folder. `ffprobe` reported 1280×720 H.264 (8.070 s) and AAC (8.114 s). Decoded average RGB was (253, 0, 0) at 1.5 s and (0, 0, 253) at 5.7 s, matching the preview order. Audio measured −21.3 dB mean in the red clip and at the PCM measurement floor in the silent blue clip. This did not test arbitrary codecs, all effects, seek accuracy, or preview/export audio parity.
- Local run evidence: `app/build/reports/film-preview-api35/` contains both preview captures, a side-by-side PNG, the exported MP4 and the instrumentation log. Only the isolated emulator received the APKs and synthetic media. It was shut down after the tests; physical-device checks remain outstanding.

## Earlier v0.3.0 checks (2026-10-31)

| Check | Result |
| --- | --- |
| `python3 scripts/validate_skill.py` | Passed: frontmatter, name/path, description, bounded length, no unresolved placeholders |
| `:core:test` | 62 tests passed; 0 failures, 0 skipped |
| `:app:testDebugUnitTest` | 28 PCM/transition/subtitle-adapter tests passed; 0 failures, 0 skipped |
| `python3 scripts/test_caption_model.py` | 5 packaging tests passed, including unsafe ZIP paths and missing weights |
| `:app:assembleDebug` | Passed; debug APK generated |
| `:app:assembleDebugAndroidTest` | Passed; storage, composition-graph, local-model and subtitle-bitmap instrumentation tests compiled, **not run** |
| `:app:lintDebug` | Passed; 0 errors, 12 warnings about pinned dependency versions and target API |
| `bash scripts/check.sh` | Passed using the checked-in, checksum-pinned Gradle wrapper |
| SDK `aapt dump badging` | Package `dev.pocketcut`, version 0.3.0, minimum SDK 29, target SDK 35 |
| SDK `apksigner verify --print-certs` | Passed; development/debug certificate, not a release signing identity |
| SDK `zipalign -c -P 16 4` | Passed APK packaging alignment; not a device runtime check |
| Native ELF inspection | Vosk/JNA arm64-v8a and x86_64 PT_LOAD alignment is 16 KB; Vosk 32-bit binaries use 4 KB |
| Bundled model verification | All 14 model files in the APK matched their per-file checksums; Apache license/attribution assets are present |
| Model preparation | Official ZIP SHA-256 verified; generated assets built successfully; Python HTTPS fetch checked with normal certificate verification |
| Packaged permission inspection | No INTERNET, camera, microphone or broad storage permission; Media3 contributes ACCESS_NETWORK_STATE and AndroidX contributes an app-scoped receiver permission |

Artifacts:

- `app/build/outputs/apk/debug/app-debug.apk` (approximately 117.8 MB, including the English model and four native ABIs)
- `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`
- `core/build/reports/tests/test/index.html`
- `app/build/reports/tests/testDebugUnitTest/index.html`
- `app/build/reports/lint-results-debug.html`

All **90 JVM tests and 5 Python packaging tests** pass. The original 63 JVM tests continue to pass. New core tests cover speech JSON parsing, word grouping, cue boundaries, source/trim/speed mapping, split/duplicate/ripple-delete behavior, validation, v2→v3 migration, subtitle undo and UTF-8 save-size safety. New app tests cover PCM passthrough, stereo downmix, float conversion, preroll/end trimming, timestamp gaps/overlaps, 8/44.1/48 kHz resampling to 16 kHz, cancellation and malformed frames. These are math/adapter tests, not real speech recognition, MediaCodec device decode, GL shader rendering or encoded-output tests.

The first compile attempted a Kotlin daemon outside the sandbox and fell back successfully. The project now compiles in-process. SDK metrics initialization still reports an unwritable user metrics setting in this sandbox; this did not fail any build or lint task. No user-wide configuration or security setting was changed. The installed SDK tools also report an SDK metadata-version warning; builds succeeded using the pinned toolchain.

## Checks not run in the earlier 2026-10-31 pass (see update above)

- No APK was installed or launched on a physical device or emulator.
- Storage, composition-graph, bundled-model/silence recognition and timed-bitmap instrumentation tests were compiled but not executed.
- No real speech has been transcribed on an Android device; recognition accuracy, latency, native memory, codec timing and subtitle visual quality remain unverified.
- No actual video was previewed, rendered, decoded, listened to or visually compared.
- No screenshot/Compose UI automation, accessibility device pass, memory/thermal benchmark, or process-death recovery test was performed.
- No CapCut binary or live UI was inspected. No feature-parity certification or security audit is implied.

**Do not treat a successful build as verified end-to-end video editing.** This is a development foundation; the following device checks are required before relying on it for valuable footage or distributing it.

## Real-device acceptance checklist

Use synthetic or disposable media, keep originals, and explicitly select a test device. Begin with Android 10 and a current Android device; include at least two hardware codec vendors.

- [ ] Import landscape H.264/AAC, portrait HEVC, silent video, variable-frame-rate and HDR samples; confirm unsupported inputs fail clearly.
- [ ] Seek/play the selected clip. Compare visual effects, rotation, mirroring, caption position and letterboxing against decoded export frames.
- [ ] Run `FilmPreviewPlaybackTest` on a selected device. Then use the main player inline and in **Full screen** to play across edits and seek on either side of a join; compare picture, clips' audio and delayed/faded music with the exported MP4. Check Back, backgrounding and re-entering preview after editing or reordering. No preview should create a gallery file.
- [ ] Trim non-keyframe boundaries, split at the preview playhead, reorder and duplicate clips. Verify order and total duration within media sample tolerances.
- [ ] Enter exact source times, keep a range, delete a middle/prefix/suffix range, delete the last remaining clip and Undo. Confirm no original files change.
- [ ] Preview/export black and white dips with nonzero source trims at all supported speeds, after several preceding clips. Check caption fading, peak colour at the boundary, shortened windows on tiny clips and unchanged project duration.
- [ ] Apply a transition to every cut, then split/duplicate/reorder/remove clips and undo/redo. Verify that boundary ownership matches the UI.
- [ ] Export at 0.5×, 1×, 1.5× and 2× with a visible clap/audio transient. Confirm A/V sync, output duration and acceptable pitch behavior.
- [ ] Export a silent-first sequence followed by an audible clip, then reverse that order. Verify generated silence, audio presence and speed handling.
- [ ] Export muted and attenuated original audio. Add music shorter/longer than the project; verify looping, start time, end time and gain. Test clipping when gains sum above one.
- [ ] Trim a song, delay it in the film, toggle looping, and export with fades spanning several repeats. Verify silence before the start, no fade restart per loop, correct final truncation and no extension past the video end. Test mono/stereo and supported sample rates.
- [ ] Audition a song, change its volume/trim/loop, scroll its panel off-screen, background the app, start an export and open another project. Confirm no unintended simultaneous playback or leaked player.
- [ ] Open a v1 project containing music, confirm actual metadata resolution and preserved edits/volume, save as schema 4, then reopen. Missing/revoked sources must fail without rewriting the original JSON.
- [ ] Export 16:9, 9:16 and square canvases at both resolutions. Inspect MP4 H.264/AAC tracks and exact dimensions using a media inspector or ffprobe.
- [ ] Save/reopen after app restart. Verify edits, effects and URI grants. Revoke access to a disposable source and confirm an actionable error without overwriting the saved project.
- [ ] Cancel during encoding and during gallery copying. Verify no completed/partial film is falsely reported and originals remain untouched.
- [ ] Rotate during playback and export; background the app; test low storage and codec rejection. Explicitly test process death and record orphan-cache/pending-entry behavior.
- [ ] Confirm named saves survive rotation and explicit reopen; unsaved draft loss on process death remains a documented limitation.
- [ ] Check small/large screens, landscape layout, large fonts, TalkBack labels, slider controls and touch targets.
- [ ] In airplane mode, generate English subtitles from clean speech in AAC, Opus and other supported video audio. Test no-audio and silent sources, low memory, insufficient cache space and revoked source access.
- [ ] Transcribe nonzero trim starts with mono/stereo audio at 8/16/44.1/48 kHz. Compare word timing against the original voice; include audio/video start offsets and source timestamp gaps.
- [ ] Edit cue text/times, hide/show captions and change size/position. Compare the main film preview with decoded MP4 frames across trims, splits, duplication, ripple deletion, speed changes, preceding clips and colour-dip transitions.
- [ ] Cancel while unpacking weights and while recognizing. Verify old subtitles remain unchanged and model/codec handles are released. Regenerate with manual corrections and Undo; no-speech should preserve existing captions.
- [ ] Rotate/background during transcription, then test process death separately. Check first-run model extraction and subsequent cached starts on both 4 KB and 16 KB arm64 devices.
- [ ] Open/save v1/v2/v3 projects without motion, reopen schema 4 with subtitles, and confirm no migration discards previous effects or music edits.
- [ ] Run all storage, composition-graph, film-preview and offline-caption instrumentation tests on a deliberately selected device:

```bash
# This command installs the app and test APKs on the selected device.
ANDROID_SERIAL=YOUR_DEVICE_SERIAL ./gradlew :app:connectedDebugAndroidTest
```

For repeatable media testing, add licensed/synthetic fixtures and decoded-output assertions. Emulator results alone are not evidence of hardware codec, battery or thermal reliability.
