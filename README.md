# PocketCut

An independent, extensible **Android video editor** for local, on-device editing. Built with Kotlin, Jetpack Compose and Media3. Android 10+ (API 29).

This is a working-code **v0.1 foundation**, not a full CapCut clone. No CapCut APK, private source, assets or private services were used. The implementation was built by applying the repository's [Reverse Engineering Anything skill](.agents/skills/reverse-engineering-anything/SKILL.md) in reference-inspired / clean-room mode. Device export validation is still required.

## Included

- Import multiple videos through Android's document picker; originals remain untouched.
- Sequential clip timeline with selected-clip preview and seeking.
- Trim, split at the preview playhead, reorder, duplicate and remove clips.
- Bounded undo/redo; fixed speeds from 0.5× to 2×.
- Rotate, mirror, brightness, contrast, saturation and black-and-white.
- Static per-clip text captions.
- Original-audio volume/mute and one adjustable, looped music bed.
- Landscape, portrait and square canvases; 720p/1080p short-edge output.
- Named, local project saves and reopen.
- H.264/AAC MP4 export, progress/cancel, and saving to `Movies/PocketCut`.
- Versioned project schema, typed effect registry, separate domain/platform code and tests.

**Honest boundaries:** preview plays the selected clip, not the entire composition; music is export-only. Transitions, overlapping video tracks, keyframes, timed subtitles, voice recording, reverse/freeze, speed curves, stabilization, tracking, background removal and AI captions are not implemented. See the [feature matrix and roadmap](docs/REVERSE_ENGINEERING.md).

## Open and build

1. Open this folder in Android Studio.
2. Use **JDK 17** and install **Android SDK Platform 35** plus **Build Tools 35.0.0**.
3. Let Gradle sync. Dependencies are pinned; the first build needs internet access.
4. Select the `app` configuration and an Android 10+ device/emulator, then Run.

For command-line builds, set `ANDROID_HOME` to your SDK path (or create an untracked `local.properties` containing `sdk.dir=/your/sdk/path`).

```bash
# macOS, if JDK 17 is installed:
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
export ANDROID_HOME="$HOME/Library/Android/sdk"

# Validates the skill, runs JVM tests, builds app/test APKs and runs lint.
bash scripts/check.sh
```

The check script keeps Gradle caches in `.gradle-user-home/` unless you set `GRADLE_USER_HOME`. These caches are ignored. The Gradle wrapper includes a pinned distribution checksum.

Debug APK:

```text
app/build/outputs/apk/debug/app-debug.apk
```

To install yourself on a deliberately selected test device:

```bash
adb devices
adb -s YOUR_DEVICE_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
```

Only run installation against a device you intend to modify. No device installation is performed by `scripts/check.sh`.

## First film

1. Tap **Add videos** and choose local video files.
2. Select a timeline tile. Play or seek its preview, then use **Cut** to trim, split, change speed or rearrange.
3. Use **Look**, **Text** (tap **Apply caption**) and **Audio** for clip-level edits.
4. Choose canvas/resolution and optionally add a music bed. Music starts at project time zero, loops, and ends with the film.
5. Tap **Save** to keep the project. Project saves are explicit, not automatic.
6. Tap **Export MP4** and keep the app visible. Open the result from the completion card or your gallery's `Movies/PocketCut` folder.

Retain the original media files. Saved projects reference content URIs; moving/removing files or revoking provider permissions may prevent reopening/export. Project JSON is not a portable media bundle. Uninstalling removes app-private projects. Unsaved edits and in-memory history do not survive process death.

The app has no `INTERNET` permission, account, analytics, or cloud processing. A document provider may itself download a cloud file; select already-local files for offline editing. The build tools need internet for dependencies, not the installed editor.

## Add your own features

Read [Architecture and extension guide](docs/ARCHITECTURE.md). For a simple visual effect:

1. Add its stable ID, ranges and defaults to `core/src/main/kotlin/dev/pocketcut/core/Effects.kt`.
2. Add its renderer to `app/src/main/kotlin/dev/pocketcut/media/EffectCompiler.kt`.
3. Numeric controls appear under Look automatically; custom inputs need their own Compose controls.
4. Add tests and check preview/export parity on device.

The existing brightness feature demonstrates validation, UI generation, persistence and rendering end to end. Larger features such as transitions and multi-track composition need model changes, not just new effect entries.

## Reusable skill

The skill lives at `.agents/skills/reverse-engineering-anything/SKILL.md`. It covers authorized evidence collection, behavior mapping, clean-room specifications, extension architecture and truthful validation. It is not Android-specific.

A new Tau session discovers it; in the current session, use **`/reload`** to refresh resources. No skill upload or sharing has been performed.

## Validation and release limits

See [Validation](docs/VALIDATION.md) for checks actually run and the real-device acceptance checklist. A successful compile does not prove codec behavior, A/V sync or visual quality. This is a development build, not a production or Play Store release.

Known limits include 200 clips, source durations from 0.1 seconds to 24 hours, no background export service, no automatic draft recovery, and no limiter on mixed audio. Device codecs determine input/output support. HDR export is SDR tone-mapped; preview can differ on HDR displays. Failed/cancelled operations clean their own partial output, but abrupt process death still needs recovery hardening.

Dependency notices: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
