# Interfaz RoadView contributor instructions

## Scope

This repository contains an independent Android computer-vision application and a Windows lane-training lab. Use only the public models and libraries recorded in `app/src/main/assets/notices/SOURCES.txt` and `NOTICE.md`.

- Keep code, application strings, documentation and release notes in English.
- Preserve the original Interfaz logo. Do not substitute a newly drawn letter.
- Keep human documentation brief; put implementation and validation details in `docs/`.
- Do not commit credentials, signing keys, local paths, private footage, screen recordings, runtime caches or user-identifying metadata.
- Keep model provenance, exact versions and third-party notices when updating dependencies.

## Engineering

- The camera preview, object inference, tracking, lane processing and sign branch have separate timing. Preserve latest-frame backpressure and source-epoch checks; never let stale queued frames accumulate.
- Do not conceal detector instability with delayed low-pass box animation. Measure current-frame alignment, track continuity and latency separately.
- Preserve road-edge identity separately from solid/dashed paint style. Panel perspective must depend on image depth and the calibrated horizon, not detected path length.
- Pothole warnings must come from model outputs and current-frame tracking. Never insert reference labels or treat all cracks/dark patches as holes. Preserve temporal holdouts and state the small-data validation limits.
- Keep the `AI/s` label. It counts accepted new object detector results, not every rendered/tracked frame or every independent sign scan.
- Automatic teacher labels are fallible. Validation against them measures teacher agreement, not human-annotated accuracy. Keep train/test splits and disclose duplicated frames.
- Do not claim a lane-training export is integrated into Android until the loading and inference path actually uses it.
- Do not install experimental builds on a live vehicle by default. Local test instructions target the dedicated emulator explicitly.

## Validation and release

Build with `Build-Windows.ps1`; add `-HostTest` for x86_64 GPU replay and `-Lint` for Android lint. The local emulator CPU inference path has a known instruction-set compatibility issue; it is not an ARM64 phone result.

Use the native tests in `qa/` for geometry, temporal state and sign semantics. Report source, hardware, sampling and whether a result is a raw detection or a confirmed displayed badge. Repeated inference on one still image does not establish real-time recall.

Before a release, verify APK architecture/version/signature, test the Windows package from a clean environment, retain model notices, generate SHA-256 checksums, and verify public downloads. Private release-signing credentials must stay outside the checkout. Never replace the official signing identity with a newly generated key.
