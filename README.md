# Interfaz RoadView

<img src="docs/images/interfaz.png" alt="Interfaz" width="64">

RoadView draws tracked vehicles, pedestrians, road boundaries and selected traffic signs over an Android camera or a local video. Lane Lab is its Windows companion for preparing and evaluating lane-training candidates from driving recordings.

**Latest: RoadView 0.4.6 for Android and Lane Lab 1.3 for Windows.** Open **Releases** above to download both packages and their SHA-256 checksums.

The December 14 replacement APK adds playback-speed arrows, individual sign display/timer settings, two-second chevron expiry, improved far lane contacts and an experimental pothole branch with low recall. It retains the fragmented-MP4 seek repair, version 0.4.6 and the existing signing identity. Download it again to replace the earlier APK. [Lane/pothole update](docs/LANES-POTHOLES-20261214.md) · [Player controls](docs/VIDEO-PLAYER.md) · [Corrections and measured limits](docs/ROAD-CORRECTIONS-20261214.md).

![RoadView lane ribbons and perspective panels during local video replay](docs/images/lane-replay.png)

## Android

1. Download `Interfaz-RoadView-0.4.6-arm64.apk` from the latest release.
2. Install it on an ARM64 Android 10 or newer device and allow camera access.
3. Choose **Camera** or **Video**. Open the hamburger menu for detection, lane, calibration, performance and sign settings.

No account, root, external computer or proprietary automotive SDK is required. Models run locally. Vulkan acceleration depends on the device; CPU mode is also available on physical ARM64 devices.

![RoadView detection settings](docs/images/settings.png)

- Cars, pedestrians, two-wheelers, trucks and buses have separate display options.
- Vehicle-direction filtering and lead-vehicle selection are experimental.
- Curved lane ribbons, adjacent boundaries and perspective panels are supported. Red indicates solid markings or a confirmed physical road edge; green indicates dashed markings; gray indicates uncertainty. Optional centering colors instead show relative lateral position.
- The experimental pothole branch can draw yellow warning triangles with an orange glow, but live detection is still sparse. Enable **Potholes** under **Detections > Road surface**. Cracks and broken asphalt do not have warning categories.
- Center and horizon calibration uses a draggable reference point. Save hides its guides.
- Selected traffic signs appear at the top center. Speed values require a readable number.
- Video controls include up/down speed arrows beside the seek bar. Temporary rewind/fast-forward holds return to the selected speed.
- **FPS** measures displayed frames. **AI/s** counts accepted new vehicle/person detector results each second; tracking can update between them. **ms** reports detector latency. These are different measurements.

Disabling a displayed object category does not retrain the detector or make its remaining categories intrinsically more accurate. Some independent processing branches stop when their outputs are no longer needed; see [the architecture notes](docs/ARCHITECTURE.md).

## Windows Lane Lab

1. Download and extract `Interfaz-RoadView-Lane-Lab-1.3-Windows-x64.zip`.
2. Install **64-bit Python 3.13**, including pip and Tcl/Tk, from [python.org](https://www.python.org/downloads/windows/).
3. Run `Start.cmd` and select a video folder, or drop that folder onto the command.

The first neural-training run downloads PyTorch and dependencies. Later processing can run offline. An NVIDIA GPU helps; CPU training is supported but slower. Use only recordings you are entitled to process.

Automatic labels come from UFLDv2 and YOLOP, with consistency checks between mirrored and nearby frames. They reduce manual work but are not ground truth. Training exports are saved under `Workspace/neural-exports`. **Android 0.4.6 does not automatically load these neural exports.** They must be evaluated and integrated separately. [Lane Lab guide](docs/LANE-LAB.md).

## Current limits

This is an experimental visualization and research application, not a certified driving aid. It does not control steering or braking. Detections, road-edge interpretation and sign lifetimes can be wrong or missing. Nighttime direction filtering and end-of-overtaking signs remain difficult. Do not rely on its overlays for driving decisions.

Version 0.4.6 adds selectively trained chevron/end-of-overtaking recognition and player controls with a larger seek target, tap/double-tap and hold gestures. Some dashed boundaries still drop out, billboard rejection is unresolved, and pothole recall is still limited, especially for small or blurred holes. Broader training candidates were rejected after regression tests. See [current corrections and remaining errors](docs/ROAD-CORRECTIONS-20261214.md) and [player controls](docs/VIDEO-PLAYER.md). Vehicle weights are unchanged. Screenshots are replay examples, not a physical-device performance benchmark.

## Development

- [Build on Windows](docs/BUILD.md)
- [Architecture and model sources](docs/ARCHITECTURE.md)
- [Contributor and AI instructions](AGENTS.md)
- [Third-party notices](NOTICE.md)

RoadView project code is provided under [AGPL-3.0](LICENSE). Third-party components retain their own licenses. The original Interfaz logo is included for project identification; do not redraw it or imply an unrelated product is an official Interfaz release.
