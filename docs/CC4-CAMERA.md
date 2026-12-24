# CC4 camera preview

In RoadView 0.4.12, tap **Camera ▾** on a CC4 to change sources. Start with **Auto**. Phones keep the standard Android camera.

| Source | Behavior |
| --- | --- |
| Auto | Shares the native front feed when a compatible Virtual Cockpit is installed. On a standalone unit with a configured front DVR, opens that channel directly. Falls back to Android if the automatic preview cannot start. |
| Android | Uses the system camera. Keeps the same texture format and resolution on reconnect. A vendor camera service failure can still interrupt the image. |
| Virtual Cockpit | Receives only the front preview from a running compatible cockpit. Requires the trusted RoadView build and Virtual Cockpit 0.7.11 or later. |
| ADAS front / rear | Opens DVR channel 5 or 7. |
| 360 front / rear / left / right | Opens surround channel 0, 1, 2 or 3. |

Virtual Cockpit, root and Shizuku are optional. Direct access depends on the unit's DVR service and can interrupt another preview. Manual choices never silently switch to a different camera. If a camera has no signal, select a connected input or return to **Auto**.

## Frame a CC4 camera

While parked, tap **Zoom** on an ADAS, Auto, Android or shared feed. On a 360 camera tap **Lens**. Pinch to zoom from 1× to 4× and drag with one finger to reposition the image. The **−** and **+** buttons adjust zoom in steps of 0.01×. Use the smallest zoom that hides the camera housing. **Done** saves the view for the selected input. **Cancel** or Back discards the edit. Auto has its own settings.

For a 360 camera, start with **Full frame** and 1× to keep the sensor edges. Black margins may be visible around the lens or where the screen and camera have different proportions. **Fisheye** adjusts straightening. **Center** and the four arrow buttons adjust local zoom-out independently. **Original** resets all corrections and zoom. Turn off **Full frame** to use the previous, tighter perspective.

The GPU applies these changes before detection. A secondary cylindrical projection helps the detector recognize nearby cars in wide left and right views (Full frame, up to 1.10×). Its results are mapped back onto the displayed image. This additional inference can lower the detection rate. The view is approximate. It does not calibrate distances or change the factory 360 app or cockpit feed. Check the horizon after reframing. Rear and side driving overlays have not been validated in traffic.

## Validation

Tests on a stationary CC4 Pro with DVR 13 included the shared front camera and both sides. The front surround camera was disconnected. On the dedicated emulator, run the instrumentation modes `lens` and `framing` to check GPU sampling, saved settings and touch gestures. These checks do not establish reliability in traffic.
