# Interfaz RoadView

<img src="docs/images/interfaz.png" alt="Interfaz" width="64">

RoadView draws tracked vehicles, pedestrians, road boundaries and selected traffic signs over an Android camera or a local video. Lane Lab is its Windows companion for preparing and evaluating lane-training candidates from driving recordings.

**RoadView 0.4.12 for Android and Lane Lab 1.3 for Windows** are available under **Releases**, along with SHA-256 checksums.

RoadView uses a light interface with white labels on orange selections. On TEYES CC4 and CC4 Pro, the controls stay below the system bar. Phones keep the full-screen layout.

![RoadView lane ribbons and perspective panels during local video replay](docs/images/lane-replay.png)

## Android

1. Download `Interfaz-RoadView-0.4.12-arm64.apk` from the latest release.
2. Install it on an ARM64 device running Android 10 or later. Choose **Camera** and allow access for a live preview, or choose **Video** to open a clip.
3. Open the menu for detection, lane, calibration, performance and sign settings.

In the 0.5.0 preview, **Video** works without camera access. Open **Menu → Privacy** to see how RoadView handles camera frames, videos and saved annotations.

In the preview, open **Menu → Camera setup → Assigned sources** and tap **Scan camera sources**. Next to a thumbnail, choose **Assign to** and save the camera positions you want. Tap the thumbnail to open **Viewport adjustment** for that camera.

On a TEYES CC4, start with **Camera ▾ → Auto**. Scan only while parked. [Camera setup and local reports](docs/CC4-CAMERA.md).

**Menu → User interface** changes the size, visible controls and auto-hide delay. The starting scale is 90% on phones and up to 110% on CC4. Saved preferences take priority. **About** shows your installed version.

Models run locally without an account, root or a computer. Physical ARM64 devices can use the CPU or Vulkan on supported GPUs.

![RoadView detection settings](docs/images/settings.png)

- Cars, pedestrians, two-wheelers, trucks and buses have separate display options.
- Vehicle-direction filtering and lead-vehicle selection are experimental.
- Under **Lanes**, choose **Road markings** or **Lane centering**. The [color key](docs/images/lane-colors.png) updates with your choice.
- The experimental pothole branch can draw yellow warning triangles with an orange glow, but live detection is still sparse. Enable **Potholes** under **Detections > Road surface**. Cracks and broken asphalt do not have warning categories.
- Center and horizon calibration uses a draggable reference point. Save hides its guides.
- Under **Signs**, choose which signs appear at the top center and [adjust their timers](docs/images/signs.png).
- Use the [video controls](docs/VIDEO-PLAYER.md) to seek, pause or change playback speed. Choose **Mark lanes** to annotate a frame.
- **FPS** measures displayed frames per second. **AI/s** counts new vehicle and pedestrian detection results accepted each second. **ms** reports detector latency.

Hiding an object category does not improve the detector's accuracy on other categories. See [how detection works](docs/ARCHITECTURE.md).

## Windows Lane Lab

1. Download and extract `Interfaz-RoadView-Lane-Lab-1.3-Windows-x64.zip`.
2. Install **64-bit Python 3.13**, including pip and Tcl/Tk, from [python.org](https://www.python.org/downloads/windows/).
3. Run `Start.cmd` and select a video folder, or drop that folder onto the command.

The first neural-training run downloads PyTorch and dependencies. Later processing can run offline. An NVIDIA GPU speeds up training. CPU training is also supported. Use only recordings you are entitled to process.

Automatic labels come from UFLDv2 and YOLOP, with consistency checks between mirrored and nearby frames. They reduce manual work but are not ground truth. Training exports are saved under `Workspace/neural-exports`. **RoadView does not automatically load these neural exports.** They must be evaluated and integrated separately. [Lane Lab guide](docs/LANE-LAB.md).

## Current limits

RoadView is an experimental visualization tool. It does not control steering or braking. Do not rely on its overlays for driving decisions.

Nighttime direction filtering, dashed boundaries, small potholes and end-of-overtaking signs remain difficult. Billboards can be mistaken for vehicles. See [test results and known errors](docs/ROAD-CORRECTIONS-20261214.md). Screenshots show video replay in the Android emulator. Performance varies by device.

## Development

- [Build on Windows](docs/BUILD.md)
- [Architecture and model sources](docs/ARCHITECTURE.md)
- [Contributor and AI instructions](AGENTS.md)
- [Third-party notices](NOTICE.md)

RoadView project code is provided under [AGPL-3.0](LICENSE). Third-party components retain their own licenses. The original Interfaz logo identifies the project. Do not redraw it or imply an unrelated product is an official Interfaz release.
