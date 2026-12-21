# PocketCut

An independent, extensible **Android video editor** for local, on-device editing. Built with Kotlin, Jetpack Compose and Media3. Android 10+ (API 29).

This is a working-code **v0.7 development build**, not a full CapCut clone. No CapCut APK, private source, assets or private services were used. The implementation was built by applying the repository's [Reverse Engineering Anything skill](.agents/skills/reverse-engineering-anything/SKILL.md) in reference-inspired / clean-room mode. Preview and export have been exercised on an Android 15 emulator; physical-device codec validation is still required.

## Included

- Import photos (JPEG, PNG, static WebP) and videos together through Android's document picker; originals remain untouched. Photos start at 5 seconds, with duration presets and exact adjustment.
- A dark editing workspace with persistent **Media**, **Music**, **Animate** and **Transitions** shortcuts. Photo tools show duration and motion instead of unsupported source-audio/frame controls.
- The main player previews the entire stitched film with transitions, captions and the music mix. It stays above the editor while you scroll. **Full screen** expands the same player without restarting it.
- Trim with exact decimal-second input, keep/delete a selected range, split at the playhead, trim to the playhead, reorder, duplicate and remove clips.
- A live, duration-scaled timeline below the preview. Swipe the thumbnail strip or the numbered ruler to browse that row independently without pausing playback. Tap either row to seek to its displayed time, or drag the ruler’s ▼ playhead to scrub. **Follow playhead** brings both rows back to the current frame. Split at the line, trim either edge, remove segments, or hold and drag a segment to reorder. A time-aligned music lane sits underneath. Fit/1×–8× zoom and a clip list help navigate long films and select tiny pieces.
- **Cut → Inspect source frames** steps through actual video presentation timestamps and can keep the selected frame as the first or last. Works with bounded local H.264/HEVC sources; ordinary time-based trim remains available.
- **Motion** adds zoom and pan with two editable keyframes and linear or eased movement. Keyframes stay anchored to source time when trimming or splitting.
- Fade-through-black/white and overlapping cross-dissolve transitions at each join, adjustable duration and apply-to-all. Dissolves blend both moving clips and shorten the film by the overlap, capped at half of each neighbor. Films containing dissolves render a temporary, on-device preview after edits; a progress state is shown before playback. Films using cuts/colour fades retain instant composition preview.
- Bounded undo/redo; fixed speeds from 0.5× to 2×.
- Rotate, mirror, brightness, contrast, saturation and black-and-white.
- Static per-clip text and **offline English speech-to-subtitles**, with editable text/timings, size/position controls, and burned-in preview/export.
- Manual timed subtitles and local SRT import/export for each clip, using original-source times.
- A compact music dropdown with six offline instrumentals you can preview and use in personal or commercial videos without royalties or attribution. You can also import your own audio.
- Arrange multiple audio clips under the footage. Each has its own trim, volume, mute, lead-in or gap, and fade-in/fade-out. Use a cut or a timed crossfade at each join. The last clip can loop to the film end.
- Landscape, portrait and square canvases; 720p/1080p short-edge output.
- Save, reopen, rename and delete local projects. **Save** on an existing project offers **Rename**, **Save As** and **Save changes**. Renaming or deleting another project in **Open** leaves the editor unchanged; acting on the active project saves or detaches its current edits as appropriate.
- H.264/AAC MP4 export, progress/cancel, and saving to `Movies/PocketCut`.
- Versioned project schema, typed effect registry, separate domain/platform code and tests.

**Honest boundaries:** film preview uses the same composition as export, but playback, codec compatibility and preview/export parity still need device validation. Media3 1.10.1's live overlapping preview can stall at video-gap boundaries, so cross-dissolve films use an accurate temporary rendered MP4 instead. This costs local storage and rendering time after edits; it is not instantaneous multi-track playback. **Audition song** plays the trimmed song alone. Colour dips keep film length unchanged; cross-dissolves overlap neighboring visuals and shorten the film. Audio crossfades overlap adjacent music clips independently. Offline auto subtitles currently support English only and require video audio. Arbitrary user-arranged video layers, arbitrary multi-keyframe tracks, voice recording, reverse/freeze, speed curves, stabilization, tracking, background removal and multilingual caption generation are not implemented. See the [feature matrix and roadmap](docs/REVERSE_ENGINEERING.md).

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

1. Tap **+ Media → Photos & videos** and choose local files. Photo-only and video-only choices are also available. Photos start at 5 seconds; select a photo and use **Duration** for 3/5/10-second presets or exact seconds. Choose **Zoom in**, **Zoom out**, or a pan preset to animate it; **Animate** opens detailed keyframes. A new film starts with the first photo/video’s display orientation, including camera rotation tags. Later clips keep that canvas. If you want an older landscape project to **export** in portrait, choose **Canvas & output → 9:16**. You don’t need to change its canvas for full-screen playback.
2. Edit on the horizontal timeline below the player. To remove an interior section, tap its start in the thumbnails and tap **Split**, then tap its end and **Split** again. Swipe to browse more footage without moving the cut position. If the whole film fits, choose **2×** or higher to make room to scroll. Tap the middle piece and **Remove**; the gap closes. To trim an edge, put the white line at the cut and choose **Trim → Trim start to line** or **Trim end to line**. Hold and drag a segment onto another to reorder, or choose **Move → Position**. **Undo** reverses one edit. For exact source seconds, **Clip tools → Cut** still offers **Keep range** and **Delete range**.
3. Tap the diamond on the thumbnail strip at the join between two clips. The **Edit transition** dialog names both clips. Choose **Cut**, **Fade through black**, **Fade through white**, or **Cross dissolve**, set the duration, then tap **Apply**. The **Transitions** shortcut opens the selected clip’s next join (or the final join when the last clip is selected). A dissolve starts the next clip early, reducing film duration by the effective overlap; the music stays at its project-time placement. **Cancel** keeps the existing join. To set every join at once, use the clip tools’ **Transition** tab and **Apply to every cut**.
4. Use **Look**, **Text** (tap **Apply caption**) and **Audio** for clip-level edits. For spoken captions, open **Subtitles → Generate subtitles from voice**, review/edit each cue, and choose its size and position.
5. Tap **+ Music** below the footage, choose a track from the dropdown, then **Preview** or **Use track**. **Choose audio file…** imports a local file instead. Tap a music clip → **Add another music clip** to append without replacing it. To switch from guitar to piano, for example, trim the guitar to the desired length, then choose **Edit** on the guitar → **Join to** the piano → **Crossfade**. Set the overlap in seconds. A gap on the incoming clip must be zero for a crossfade. In the same editor you can reorder clips and set each clip’s volume, fade-in and fade-out. Music never extends the film: if a song fills the film, trim it to make room for the next.
6. Choose canvas/resolution, enter a project name, and tap **Save**. A new project saves directly unless the name is taken; a blank name gets an available **Untitled film** name. For an already-saved project choose **Rename** (save current edits under a new title), **Save As** (save the current edits as a separate project), or **Save changes** (update the original title and save its edits). Under **Open**, renaming the active project also saves its current edits; renaming another project changes only its title. These library actions do not refresh the editor unless they affect the active project. Delete asks for confirmation, leaves source files and exported videos untouched, and keeps an open project’s edits as an unsaved draft. There is no autosave. Schemas 1–5 open in memory as schema 6; old clips remain videos and opening alone never changes a file.
7. Press **Play** in the main player. Tap the video to show controls, then **Full screen** to hide the editor and system bars. Full screen matches the current video’s orientation. Portrait and landscape videos start in **Fill** and stay filled when you rotate. The picture—not the surrounding project canvas—covers the display without stretching. Edges may be cropped. If the file itself contains black borders, tap the video and move **Zoom** to crop further. **Fit entire film** shows the export framing again. Under **Orientation**, choose **Portrait**, **Landscape** or **Follow device**. If Android boxes the app into a smaller window rather than rotating, playback follows the device instead. A square video starts fitted. **Exit full screen** or Android Back returns to editing at the same position. These display options do not affect export.
8. Tap **Export MP4** and keep the app visible. Open the result from the completion card or your gallery's `Movies/PocketCut` folder.

Retain the original media files. Saved projects reference content URIs; moving/removing files or revoking provider permissions may prevent reopening/export. Project JSON is not a portable media bundle. Uninstalling removes app-private projects. Unsaved edits and in-memory history do not survive process death.

The app has no `INTERNET` permission, account, analytics, or cloud processing. A document provider may itself download a cloud file; select already-local files for offline editing. The build tools need internet for dependencies, not the installed editor.

## Included music

| Track | Length | Style |
| --- | --- | --- |
| Cedar Postcards | 1:20 | Solo fingerstyle acoustic guitar |
| Intervals of Light | 1:30 | Solo contemporary piano waltz |
| Corner Table Hop | 1:04 | Upbeat swing quartet: muted trumpet, piano, upright bass and drums |
| Paper Lanterns | 1:12 | Mellow keys and brushed drums, 80 BPM |
| Sidewalk Steps | 1:36 | Upbeat plucked synth and bass, 120 BPM |
| Blue Hour Drift | 2:00 | Ambient pads and bells, 72 BPM |

All six tracks ship in the APK and work offline. The [music license](app/src/main/assets/licenses/pocketcut-original-music.txt) covers both the compositions and recordings, including monetized videos and client work. It does not cover imported music. The [original renderer](scripts/render_sample_music.mjs) and [acoustic-style renderer](scripts/render_acoustic_music.mjs) synthesize the scores without third-party sounds. Node and FFmpeg are needed only to regenerate the audio.

## Offline voice captions

English speech recognition and its model are bundled in the APK. It works on local video audio without internet or microphone permission. First use unpacks ~71 MB into private storage; allow several hundred MB of working memory. Process one trimmed clip at a time, up to 10 minutes. Cancel/error/no-speech results preserve existing subtitles; successful regeneration is undoable.

See [Local captions](docs/LOCAL_CAPTIONS.md) for usage, model provenance, privacy, resource limits and the device-validation caveat. Review generated text before sharing. Under **Subtitles**, use **Add timed subtitle**, **Import SRT…** or **Export new SRT…** for source-timed text. VTT and automatic transcription in other languages are not included.

## Add your own features

Read [Architecture and extension guide](docs/ARCHITECTURE.md). For a simple visual effect:

1. Add its stable ID, ranges and defaults to `core/src/main/kotlin/dev/pocketcut/core/Effects.kt`.
2. Add its renderer to `app/src/main/kotlin/dev/pocketcut/media/EffectCompiler.kt`.
3. Numeric controls appear under Look automatically; custom inputs need their own Compose controls.
4. Add tests and check preview/export parity on device.

The existing brightness feature demonstrates validation, UI generation, persistence and rendering end to end. Colour-dip transitions use a separate typed boundary model and project-time renderer. Audio crossfades use separate mixer inputs; overlapping video cross-dissolves would require a video compositor, not just a new effect entry.

## Reusable skill

The skill lives at `.agents/skills/reverse-engineering-anything/SKILL.md`. It covers authorized evidence collection, behavior mapping, clean-room specifications, extension architecture and truthful validation. It is not Android-specific.

A new Tau session discovers it; in the current session, use **`/reload`** to refresh resources. No skill upload or sharing has been performed.

## Validation and release limits

See [Validation](docs/VALIDATION.md) for checks actually run and the real-device acceptance checklist. A successful compile does not prove codec behavior, A/V sync or visual quality. This is a development build, not a production or Play Store release.

Known limits include 200 clips, source durations from 0.1 seconds to 24 hours, at most 1,000 trimmed-song repeats per export, no background export service, no automatic draft recovery, and no limiter on mixed audio. Device codecs determine input/output support. HDR export is SDR tone-mapped; preview can differ on HDR displays. Failed/cancelled operations clean their own partial output, but abrupt process death still needs recovery hardening.

Dependency notices: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
