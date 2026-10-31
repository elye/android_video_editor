# Validation record

Date: 2026-10-31. Host: macOS arm64, Java 17, Android SDK 35, Gradle 8.14.2.

## Checks actually run

| Check | Result |
| --- | --- |
| `python3 scripts/validate_skill.py` | Passed: frontmatter, name/path, description, bounded length, no unresolved placeholders |
| `:core:test` | 19 tests passed; 0 failures, 0 skipped |
| `:app:testDebugUnitTest` | 6 PCM volume-processing tests passed; 0 failures, 0 skipped |
| `:app:assembleDebug` | Passed; debug APK generated |
| `:app:assembleDebugAndroidTest` | Passed; storage instrumentation test APK generated, **not run** |
| `:app:lintDebug` | Passed; 0 errors, 12 warnings about pinned dependency versions and target API |
| `bash scripts/check.sh` | Passed using the checked-in, checksum-pinned Gradle wrapper |
| SDK `aapt dump badging` | Package `dev.pocketcut`, version 0.1.0, minimum SDK 29, target SDK 35 |
| SDK `apksigner verify --print-certs` | Passed; development/debug certificate, not a release signing identity |
| Packaged permission inspection | No INTERNET, camera, microphone or broad storage permission; Media3 contributes ACCESS_NETWORK_STATE and AndroidX contributes an app-scoped receiver permission |

Artifacts:

- `app/build/outputs/apk/debug/app-debug.apk` (approximately 35.1 MB)
- `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`
- `core/build/reports/tests/test/index.html`
- `app/build/reports/tests/testDebugUnitTest/index.html`
- `app/build/reports/lint-results-debug.html`

The 19 core tests cover serialization, split/trim boundaries and source coordinates, duration at speed, unique IDs, reordering, duplication/removal, undo/redo/history limits, invalid edits, URI validation, unknown schema/effects, parameter validation, path traversal protection and output dimensions. The six audio tests cover unity gain, mute, gain across interleaved channels, empty buffers, unsupported PCM encoding and invalid gain.

The first compile attempted a Kotlin daemon outside the sandbox and fell back successfully. The project now compiles in-process. SDK metrics initialization still reports an unwritable user metrics setting in this sandbox; this did not fail any build or lint task. No user-wide configuration or security setting was changed. The installed SDK tools also report an SDK metadata-version warning; builds succeeded using the pinned toolchain.

## Checks not run

- No APK was installed or launched on a physical device or emulator.
- The storage instrumentation test was compiled but not executed.
- No actual video was previewed, rendered, decoded, listened to or visually compared.
- No screenshot/Compose UI automation, accessibility device pass, memory/thermal benchmark, or process-death recovery test was performed.
- No CapCut binary or live UI was inspected. No feature-parity certification or security audit is implied.

**Do not treat a successful build as verified end-to-end video editing.** This is a development foundation; the following device checks are required before relying on it for valuable footage or distributing it.

## Real-device acceptance checklist

Use synthetic or disposable media, keep originals, and explicitly select a test device. Begin with Android 10 and a current Android device; include at least two hardware codec vendors.

- [ ] Import landscape H.264/AAC, portrait HEVC, silent video, variable-frame-rate and HDR samples; confirm unsupported inputs fail clearly.
- [ ] Seek/play the selected clip. Compare visual effects, rotation, mirroring, caption position and letterboxing against decoded export frames.
- [ ] Trim non-keyframe boundaries, split at the preview playhead, reorder and duplicate clips. Verify order and total duration within media sample tolerances.
- [ ] Export at 0.5×, 1×, 1.5× and 2× with a visible clap/audio transient. Confirm A/V sync, output duration and acceptable pitch behavior.
- [ ] Export a silent-first sequence followed by an audible clip, then reverse that order. Verify generated silence, audio presence and speed handling.
- [ ] Export muted and attenuated original audio. Add music shorter/longer than the project; verify looping, start time, end time and gain. Test clipping when gains sum above one.
- [ ] Export 16:9, 9:16 and square canvases at both resolutions. Inspect MP4 H.264/AAC tracks and exact dimensions using a media inspector or ffprobe.
- [ ] Save/reopen after app restart. Verify edits, effects and URI grants. Revoke access to a disposable source and confirm an actionable error without overwriting the saved project.
- [ ] Cancel during encoding and during gallery copying. Verify no completed/partial film is falsely reported and originals remain untouched.
- [ ] Rotate during playback and export; background the app; test low storage and codec rejection. Explicitly test process death and record orphan-cache/pending-entry behavior.
- [ ] Confirm named saves survive rotation and explicit reopen; unsaved draft loss on process death remains a documented limitation.
- [ ] Check small/large screens, landscape layout, large fonts, TalkBack labels, slider controls and touch targets.
- [ ] Run the storage instrumentation test on a deliberately selected device:

```bash
# This command installs the app and test APKs on the selected device.
ANDROID_SERIAL=YOUR_DEVICE_SERIAL ./gradlew :app:connectedDebugAndroidTest
```

For repeatable media testing, add licensed/synthetic fixtures and decoded-output assertions. Emulator results alone are not evidence of hardware codec, battery or thermal reliability.
