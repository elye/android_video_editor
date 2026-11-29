# PocketCut

An independent, extensible **Android video editor** for local, on-device editing. Built with Kotlin, Jetpack Compose and Media3. Android 10+ (API 29).

This is a working-code **v0.5 development build**, not a full CapCut clone. No CapCut APK, private source, assets or private services were used. The implementation was built by applying the repository's [Reverse Engineering Anything skill](.agents/skills/reverse-engineering-anything/SKILL.md) in reference-inspired / clean-room mode. Preview and export have been exercised on an Android 15 emulator; physical-device codec validation is still required.

## Included

- Import multiple videos through Android's document picker; originals remain untouched.
- The main player previews the entire stitched film with transitions, captions and the music mix. It stays above the editor while you scroll. **Full screen** expands the same player without restarting it.
- Trim with exact decimal-second input, keep/delete a selected range, split at the playhead, trim to the playhead, reorder, duplicate and remove clips.
- A live, duration-scaled timeline below the preview. Swipe the thumbnail strip or the numbered ruler to browse that row independently without pausing playback. Tap either row to seek to its displayed time, or drag the ruler’s ▼ playhead to scrub. **Follow playhead** brings both rows back to the current frame. Split at the line, trim either edge, remove segments, or hold and drag a segment to reorder. A time-aligned music lane sits underneath. Fit/1×–8× zoom and a clip list help navigate long films and select tiny pieces.
- **Cut → Inspect source frames** steps through actual video presentation timestamps and can keep the selected frame as the first or last. Works with bounded local H.264/HEVC sources; ordinary time-based trim remains available.
- **Motion** adds zoom and pan with two editable keyframes and linear or eased movement. Keyframes stay anchored to source time when trimming or splitting.
- Fade-through-black/white transitions at each cut, adjustable duration and apply-to-all.
- Bounded undo/redo; fixed speeds from 0.5× to 2×.
- Rotate, mirror, brightness, contrast, saturation and black-and-white.
- Static per-clip text and **offline English speech-to-subtitles**, with editable text/timings, size/position controls, and burned-in preview/export.
- Manual timed subtitles and local SRT import/export for each clip, using original-source times.
- Original-audio and song volume/mute; choose local music or preview one of three bundled PocketCut Originals. The included instrumentals can be used in personal and commercial videos without royalties or attribution.
- Song trim, start time in the film, optional looping, and whole-bed fade-in/fade-out.
- Landscape, portrait and square canvases; 720p/1080p short-edge output.
- Named, local project saves and reopen.
- H.264/AAC MP4 export, progress/cancel, and saving to `Movies/PocketCut`.
- Versioned project schema, typed effect registry, separate domain/platform code and tests.

**Honest boundaries:** film preview uses the same composition as export, but playback, codec compatibility and preview/export parity still need device validation. **Audition song** plays the trimmed song alone. Transitions are non-overlapping colour dips, not cross-dissolves. Offline auto subtitles currently support English only. Overlapping video tracks, arbitrary multi-keyframe tracks, voice recording, reverse/freeze, speed curves, stabilization, tracking, background removal and multilingual caption generation are not implemented. See the [feature matrix and roadmap](docs/REVERSE_ENGINEERING.md).

## Open and build

1. Open this folder in Android Studio.
2. Use **JDK 17** and install **Android SDK Platform 36** plus **Build Tools 35.0.0**.
3. Ensure **Python 3.8+** is available as `python3`, then let Gradle sync. The first build downloads pinned dependencies and a checksum-verified English speech model (~40 MB compressed). This build-time network access is not needed by the installed editor.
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

1. Tap **Add videos** and choose local video files. A new film starts with the first video’s display orientation, including camera rotation tags. Later clips keep that canvas. If you want an older landscape project to **export** in portrait, choose **Canvas & output → 9:16**. You don’t need to change its canvas for full-screen playback.
2. Edit on the horizontal timeline below the player. To remove an interior section, tap its start in the thumbnails and tap **Split**, then tap its end and **Split** again. Swipe to browse more footage without moving the cut position. If the whole film fits, choose **2×** or higher to make room to scroll. Tap the middle piece and **Remove**; the gap closes. To trim an edge, put the white line at the cut and choose **Trim → Trim start to line** or **Trim end to line**. Hold and drag a segment onto another to reorder, or choose **Move → Position**. **Undo** reverses one edit. For exact source seconds, **Clip tools → Cut** still offers **Keep range** and **Delete range**.
3. Tap the diamond on the thumbnail strip at the join between two clips. The **Edit transition** dialog names both clips. Choose **Cut**, **Fade through black**, or **Fade through white**, set the duration for a fade, then tap **Apply**. **Cancel** keeps the existing join. To set every join at once, use the clip tools’ **Transition** tab and **Apply to every cut**.
4. Use **Look**, **Text** (tap **Apply caption**) and **Audio** for clip-level edits. For spoken captions, open **Subtitles → Generate subtitles from voice**, review/edit each cue, and choose its size and position.
5. Tap **+ Music** in the lane below the footage. Tap **Preview** beside a built-in song, then **Use track**, or tap **Choose audio file…** to import your own. The colored band shows where the song plays. Tap the lane to place its start at the playhead, replace it or remove it. In **Music & song volume**, trim its source range and adjust volume, mute, looping and fades. **Audition song** plays it alone and pauses video preview. Music never extends the film.
6. Choose canvas/resolution and tap **Save**. Project saves are explicit, not automatic. v1–v3 projects migrate to schema 4 in memory when opened; their files change only when saved.
7. Press **Play** in the main player. Tap the video to show controls, then **Full screen** to hide the editor and system bars. Full screen matches the current video’s orientation. Portrait and landscape videos start in **Fill** and stay filled when you rotate. The picture—not the surrounding project canvas—covers the display without stretching. Edges may be cropped. If the file itself contains black borders, tap the video and move **Zoom** to crop further. **Fit entire film** shows the export framing again. Under **Orientation**, choose **Portrait**, **Landscape** or **Follow device**. If Android boxes the app into a smaller window rather than rotating, playback follows the device instead. A square video starts fitted. **Exit full screen** or Android Back returns to editing at the same position. These display options do not affect export.
8. Tap **Export MP4** and keep the app visible. Open the result from the completion card or your gallery's `Movies/PocketCut` folder.

Retain the original media files. Saved projects reference content URIs; moving/removing files or revoking provider permissions may prevent reopening/export. Project JSON is not a portable media bundle. Uninstalling removes app-private projects. Unsaved edits and in-memory history do not survive process death.

The app has no `INTERNET` permission, account, analytics, or cloud processing. A document provider may itself download a cloud file; select already-local files for offline editing. The build tools need internet for dependencies, not the installed editor.

## Included music

| Track | Length | Style |
| --- | --- | --- |
| Paper Lanterns | 1:12 | Mellow keys and brushed drums, 80 BPM |
| Sidewalk Steps | 1:36 | Upbeat plucked synth and bass, 120 BPM |
| Blue Hour Drift | 2:00 | Ambient pads and bells, 72 BPM |

All three tracks ship in the APK and work offline. The [music license](app/src/main/assets/licenses/pocketcut-original-music.txt) covers both the compositions and recordings, including monetized videos and client work. It does not cover imported music. The optional [score and renderer](scripts/render_sample_music.mjs) uses no third-party sounds; Node and FFmpeg are needed only to regenerate the checked-in audio.

## Offline voice captions

English speech recognition and its model are bundled in the APK. It works on local video audio without internet or microphone permission. First use unpacks ~71 MB into private storage; allow several hundred MB of working memory. Process one trimmed clip at a time, up to 10 minutes. Cancel/error/no-speech results preserve existing subtitles; successful regeneration is undoable.

See [Local captions](docs/LOCAL_CAPTIONS.md) for usage, model provenance, privacy, resource limits and the device-validation caveat. Review generated text before sharing. Under **Subtitles**, use **Add timed subtitle**, **Import SRT…** or **Export new SRT…** for source-timed text. VTT and automatic transcription in other languages are not included.

## Add your own features

Read [Architecture and extension guide](docs/ARCHITECTURE.md). For a simple visual effect:

1. Add its stable ID, ranges and defaults to `core/src/main/kotlin/dev/pocketcut/core/Effects.kt`.
2. Add its renderer to `app/src/main/kotlin/dev/pocketcut/media/EffectCompiler.kt`.
3. Numeric controls appear under Look automatically; custom inputs need their own Compose controls.
4. Add tests and check preview/export parity on device.

The existing brightness feature demonstrates validation, UI generation, persistence and rendering end to end. Colour-dip transitions use a separate typed boundary model and project-time renderer. Overlapping cross-dissolves and multi-track composition need further model changes, not just new effect entries.

## Reusable skill

The skill lives at `.agents/skills/reverse-engineering-anything/SKILL.md`. It covers authorized evidence collection, behavior mapping, clean-room specifications, extension architecture and truthful validation. It is not Android-specific.

A new Tau session discovers it; in the current session, use **`/reload`** to refresh resources. No skill upload or sharing has been performed.

## Validation and release limits

See [Validation](docs/VALIDATION.md) for checks actually run and the real-device acceptance checklist. A successful compile does not prove codec behavior, A/V sync or visual quality. This is a development build, not a production or Play Store release.

Known limits include 200 clips, source durations from 0.1 seconds to 24 hours, at most 1,000 trimmed-song repeats per export, no background export service, no automatic draft recovery, and no limiter on mixed audio. Device codecs determine input/output support. HDR export is SDR tone-mapped; preview can differ on HDR displays. Failed/cancelled operations clean their own partial output, but abrupt process death still needs recovery hardening.

Dependency notices: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
