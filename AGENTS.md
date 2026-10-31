# PocketCut contributor guidance

- Read `docs/ARCHITECTURE.md` and `docs/REVERSE_ENGINEERING.md` before changing the model or rendering pipeline.
- Use `.agents/skills/reverse-engineering-anything/SKILL.md` for reference analysis. This is a clean-room alternative, not verified CapCut reverse engineering or full parity.
- Keep domain logic Android-free in `:core`. Keep media processing local; do not add network services, telemetry, credentials or uploads without explicit user approval.
- Domain timestamps are milliseconds in source coordinates. Convert to Media3 microseconds only in adapters. ExoPlayer clip positions are relative to trim start.
- Register new effect IDs in both `EffectCatalog` and `EffectCompiler`, and add tests. Version/migrate incompatible persisted changes. Do not silently discard unknown effects.
- Run `bash scripts/check.sh` for skill validation, JVM tests, app/test APK builds and lint. It does not install anything.
- Do not claim device export support from compile-only checks. Follow the device checklist in `docs/VALIDATION.md` and report exactly what ran.
- Keep planned features out of working controls. Update the feature matrix when behavior changes.
- Do not modify original user media. Test cleanup must target only fixtures created by the test.
