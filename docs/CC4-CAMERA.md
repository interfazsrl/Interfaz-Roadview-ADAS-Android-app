# Camera setup

## Phones

Open **Menu → Camera setup → Assigned sources** and tap **Scan camera sources**. RoadView checks the compatible Camera2 inputs Android makes available to apps. A phone with several lenses may expose just one rear camera. The first usable frame of each input appears beside **Assign to**. Select one or more positions, then **Save**.

The camera selector on the main screen lists the available inputs and their saved positions. **Auto** keeps the standard rear camera. Scanning alone leaves the active camera unchanged.

![Two emulated Camera2 sources assigned to front and rear positions](images/camera-assignments.png)

## CC4 camera preview

Tap **Camera ▾** on a CC4 to change sources. Start with **Auto**. The original profile below remains in use until you save a change. Phones use the standard Android camera.

| Source | Behavior |
| --- | --- |
| Auto | Shares the native front feed when a compatible Virtual Cockpit is installed. On a standalone unit with a configured front DVR, opens that channel directly. Falls back to Android if the automatic preview cannot start. |
| Android | Uses the system camera. Keeps the same texture format and resolution on reconnect. A vendor camera service failure can still interrupt the image. |
| Virtual Cockpit | Receives only the front preview from a running compatible cockpit. Requires the trusted RoadView build and Virtual Cockpit 0.7.11 or later. |
| ADAS front / rear | Opens DVR channel 5 or 7. |
| 360 front / rear / left / right | Opens surround channel 0, 1, 2 or 3. |

Virtual Cockpit, root and Shizuku are optional. Direct access depends on the unit's DVR service and can interrupt another preview. Manual choices never silently switch to a different camera. If a camera has no signal, select a connected input or return to **Auto**.

## Check a missing camera in the 0.5.0 preview

1. Park and select **ADAS front**. If it fails, leave RoadView open so the last preview status is available.
2. Open **Menu → Camera setup → Assigned sources → Scan camera sources**. RoadView pauses its preview and checks up to 12 DVR inputs one at a time. This can temporarily interrupt other previews.
3. Check what each thumbnail shows. **Live** means the image changed during the test. A working surround camera does not establish that the ADAS camera is connected. Some units suggest DVR 0 for ADAS front based on the TEYES configuration. A suggestion never changes a setting.
4. Tap **Assign to** next to a thumbnail, select the matching positions and tap **Save**. You can assign more than one position to the same input. Clearing a custom assignment restores the original channel for that position. **Reset** asks for confirmation before restoring all six defaults. Only RoadView preferences change.
5. Before closing the results, tap **Export report**. Save pending changes first. Find the text file in **Downloads/RoadView/CC4-camera-YYYYMMDD-HHMMSS.txt**. It lists versions, routing settings, saved assignments, the latest available status for each front preview and test counters. Thumbnails stay in memory. The app does not upload the report or open a share sheet.

Close setup and select **ADAS front** to check the chosen input. If you see the wrong view, restore the original assignment. A retry count in the old “Reconnecting camera” message was independent of the DVR channel number.

## Frame a phone or CC4 camera

Tap a thumbnail after a scan or select **Viewport adjustment** and choose a source above the live image. **Zoom** includes horizontal and vertical pan. **Lens** adjusts fisheye correction, center and full-frame mode. **Corners** adjusts each corner separately. A phone input using the software YUV fallback has zoom and pan only.

**Save** stores the view for this input. Save before switching inputs or leaving the editor. **Use camera** saves the current adjustments and switches the main view to that camera. On a CC4, assign a position first. **Reset** previews the original framing until you save it.

![Live lens controls on an emulated phone camera](images/camera-lens.png)

While parked, tap **Zoom** on a phone or on an ADAS, Auto, Android or shared feed. On a 360 camera tap **Lens**. Pinch to zoom from 1× to 4× and drag with one finger to reposition the image. The **−** and **+** buttons adjust zoom in steps of 0.01×. Use the smallest zoom that hides the camera housing. **Done** saves the view for the selected position. **Cancel** or Back discards the edit. Auto has its own settings.

For a 360 camera, start with **Full frame** and 1× to keep the sensor edges. Black margins may be visible around the lens or where the screen and camera have different proportions. **Fisheye** adjusts straightening. **Center** and the four arrow buttons adjust local zoom-out independently. **Original** resets all corrections and zoom. Turn off **Full frame** to use the previous, tighter perspective.

The GPU applies these changes before detection. A secondary cylindrical projection helps the detector recognize nearby cars in wide left and right views (Full frame, up to 1.10×). Its results are mapped back onto the displayed image. This additional inference can lower the detection rate. The view is approximate. It does not calibrate distances or change the factory 360 app or cockpit feed. Check the horizon after reframing. Rear and side driving overlays have not been validated in traffic.

## Validation

Earlier tests on a stationary CC4 Pro with DVR 13 included the shared front camera and both sides. The front surround camera was disconnected. The new scanner still needs testing on affected units. On the dedicated emulator, use `camera-menu` and `phone-sources` with the emulated cameras enabled. Use `camera-mapping`, `dvr-routing`, `camera-report`, `camera-scan` and `front-feed` for assignments, routing, file export and synthetic streams. Use `lens`, `framing` and `hud` to check sampling, gestures and inactivity. These checks do not establish reliability in traffic.
