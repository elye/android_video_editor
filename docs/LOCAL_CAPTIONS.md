# Local captions (v0.4)

## Use

1. Import a video and select its timeline tile.
2. Trim to the spoken section. This version transcribes up to **10 minutes per selected clip**.
3. Scroll the clip-tool tabs to **Subtitles**, then tap **Generate subtitles from voice**.
4. Keep the app visible. First use copies and verifies the bundled model (~71 MB) into private app storage. There is no runtime download.
5. Review the recognized English text. Tap a subtitle card to edit its text and original-source start/end times, or delete it. Use the page controls for longer transcripts.
6. Adjust size and top/middle/bottom position. **Show subtitles in video** toggles rendering without deleting the text.
7. Play the film in the editor to review captions across clip boundaries, **Save** the project, and **Export MP4**. Enabled subtitles are burned into the exported pixels; the MP4 contains no subtitle track.
8. For manual captions use **Add timed subtitle**. **Import SRT…** reads a numbered UTF-8 file and asks before applying. **Export new SRT…** saves the selected clip's stored cues (including hidden and out-of-trim cues) to a new local file. All SRT times are relative to the original source, not the film.

Recognition uses the first audio track in the original video, inside the current trim, at its original speed. Muting the clip, changing its playback speed, or adding background music does not change the recognition input. The source video is never modified.

## Scope and limitations

- **English only**, using the small US English Vosk model. Other language models, language detection, translation, speaker labels and automatic punctuation are not implemented.
- Automatic captions can be wrong. Music, overlapping speakers, accents and noisy audio can reduce accuracy. Always review before publication.
- Maximum 500 cues per clip, 5,000 per project, and 160 characters per cue. The existing 2 MB UTF-8 project-file limit still applies and is checked before writing.
- Recognition needs several hundred MB of memory; the app refuses to start when Android reports low memory or less than 400 MiB available. The guard is not a guarantee against low-memory termination. Use short clips on constrained devices.
- Cancellation is cooperative between copy/decode/inference chunks. A running native model-load or inference call must return before resources can be freed.
- Existing subtitles are replaced only after successful nonempty recognition. Cancellation, errors and no-speech results leave them unchanged. Regeneration prompts before replacing manual corrections. Undo restores the previous successful subtitle set.
- Caption generation survives activity rotation, not process death. It is not a foreground-service job; keep the app visible. Save edits explicitly.
- Subtitles are automatically wrapped; long manual text may be reduced in size to fit. Static Text overlays can overlap them; move subtitles or remove the static text.
- Codec support depends on the device. The speech decoder handles platform-decoded PCM16/float audio, downmixes 1–8 channels and resamples 8–192 kHz sources to mono PCM16 at 16 kHz. Protected media and mid-stream audio-format changes are rejected.
- The bundled-model silence smoke test, caption preview/export pixels and local SRT round trip were exercised on an API 35 emulator. Speech accuracy, physical-device performance and real-speech alignment remain unverified. See [VALIDATION.md](VALIDATION.md).

## Privacy and timing

The installed app has no INTERNET or RECORD_AUDIO permission. It does not invoke Android's potentially cloud-backed speech-recognition service. Vosk reads PCM in this process; no audio is uploaded, recorded from a microphone or saved as an intermediate audio file. Completed subtitle text is stored in app-private project JSON when you tap Save. OS document providers can themselves be cloud-backed; choose a local video for fully offline operation.

Cues use original-source milliseconds. Split/duplicate operations retain these coordinates; trim and ripple-delete intersect them at render time. `CaptionTimeline` converts intersections to project time and accounts for speed and preceding clips. The inline/full-screen player and export both render in project time, after speed mapping and before colour-dip transitions. Start times are inclusive and end times exclusive.

## Reproducible model packaging

- Engine: `com.alphacephei:vosk-android:0.3.75` with JNA 5.18.1, pinned Maven dependencies.
- Weights: `vosk-model-small-en-us-0.15`, unmodified official ZIP, Apache-2.0.
- Source: <https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip>
- Archive SHA-256: `30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498`.
- Model catalog/license: <https://alphacephei.com/vosk/models>.

`prepareCaptionModel` runs `scripts/prepare_caption_model.py` before Android's build. Python 3.8+ is required. On a clean build it downloads the official ZIP over HTTPS, verifies the pinned hash, rejects unsafe/duplicate ZIP paths and missing weights, then generates assets plus per-file checksums. Archives and generated weights stay under ignored `app/build/`; no binary model is added to source control. A normal Gradle incremental build reuses prepared assets. `clean` removes them and requires another download unless you preserve the ignored archive cache.

The Maven `vosk-model-en` AAR inspected during implementation contained only metadata, so it is deliberately not used as proof of bundled speech weights. The generated asset manifest and packaged APK were inspected to confirm actual weights are present.

At first use, `OfflineSpeechModel` checks each copied file against the manifest before atomically activating its versioned private cache. Incomplete feature-owned caches are cleaned; user media and saved projects are never deleted by model setup. The model's original README and Apache license/attribution are included in APK assets. Review all transitive native-library notices before public redistribution.

## Extension path

Keep recognition separate from subtitles. An alternative local engine should return word start/end times relative to supplied PCM, then use `CaptionBuilder` and `CaptionTimeline`. Do not replace source coordinates with rendered timeline positions in persisted cues. Add a model/language selector only when its actual weights, license, resource limits and failure paths are implemented. Never silently fall back to a network speech service.
