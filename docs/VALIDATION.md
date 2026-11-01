# Validation record

Date: 2026-10-31, updated for v0.3.0 / project schema 3. Host: macOS arm64, Java 17, Android SDK 35, Gradle 8.14.2.

## Checks actually run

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

## Checks not run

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
- [ ] Trim non-keyframe boundaries, split at the preview playhead, reorder and duplicate clips. Verify order and total duration within media sample tolerances.
- [ ] Enter exact source times, keep a range, delete a middle/prefix/suffix range, delete the last remaining clip and Undo. Confirm no original files change.
- [ ] Preview/export black and white dips with nonzero source trims at all supported speeds, after several preceding clips. Check caption fading, peak colour at the boundary, shortened windows on tiny clips and unchanged project duration.
- [ ] Apply a transition to every cut, then split/duplicate/reorder/remove clips and undo/redo. Verify that boundary ownership matches the UI.
- [ ] Export at 0.5×, 1×, 1.5× and 2× with a visible clap/audio transient. Confirm A/V sync, output duration and acceptable pitch behavior.
- [ ] Export a silent-first sequence followed by an audible clip, then reverse that order. Verify generated silence, audio presence and speed handling.
- [ ] Export muted and attenuated original audio. Add music shorter/longer than the project; verify looping, start time, end time and gain. Test clipping when gains sum above one.
- [ ] Trim a song, delay it in the film, toggle looping, and export with fades spanning several repeats. Verify silence before the start, no fade restart per loop, correct final truncation and no extension past the video end. Test mono/stereo and supported sample rates.
- [ ] Audition a song, change its volume/trim/loop, scroll its panel off-screen, background the app, start an export and open another project. Confirm no unintended simultaneous playback or leaked player.
- [ ] Open a v1 project containing music, confirm actual metadata resolution and preserved edits/volume, save as schema 3, then reopen. Missing/revoked sources must fail without rewriting the original JSON.
- [ ] Export 16:9, 9:16 and square canvases at both resolutions. Inspect MP4 H.264/AAC tracks and exact dimensions using a media inspector or ffprobe.
- [ ] Save/reopen after app restart. Verify edits, effects and URI grants. Revoke access to a disposable source and confirm an actionable error without overwriting the saved project.
- [ ] Cancel during encoding and during gallery copying. Verify no completed/partial film is falsely reported and originals remain untouched.
- [ ] Rotate during playback and export; background the app; test low storage and codec rejection. Explicitly test process death and record orphan-cache/pending-entry behavior.
- [ ] Confirm named saves survive rotation and explicit reopen; unsaved draft loss on process death remains a documented limitation.
- [ ] Check small/large screens, landscape layout, large fonts, TalkBack labels, slider controls and touch targets.
- [ ] In airplane mode, generate English subtitles from clean speech in AAC, Opus and other supported video audio. Test no-audio and silent sources, low memory, insufficient cache space and revoked source access.
- [ ] Transcribe nonzero trim starts with mono/stereo audio at 8/16/44.1/48 kHz. Compare word timing against the original voice; include audio/video start offsets and source timestamp gaps.
- [ ] Edit cue text/times, hide/show captions and change size/position. Compare selected-clip preview with decoded MP4 frames across trims, splits, duplication, ripple deletion, speed changes, preceding clips and colour-dip transitions.
- [ ] Cancel while unpacking weights and while recognizing. Verify old subtitles remain unchanged and model/codec handles are released. Regenerate with manual corrections and Undo; no-speech should preserve existing captions.
- [ ] Rotate/background during transcription, then test process death separately. Check first-run model extraction and subsequent cached starts on both 4 KB and 16 KB arm64 devices.
- [ ] Open/save v1/v2 projects without subtitles, reopen schema 3 with subtitles, and confirm no migration discards previous effects or music edits.
- [ ] Run all storage, composition-graph and offline-caption instrumentation tests on a deliberately selected device:

```bash
# This command installs the app and test APKs on the selected device.
ANDROID_SERIAL=YOUR_DEVICE_SERIAL ./gradlew :app:connectedDebugAndroidTest
```

For repeatable media testing, add licensed/synthetic fixtures and decoded-output assertions. Emulator results alone are not evidence of hardware codec, battery or thermal reliability.
