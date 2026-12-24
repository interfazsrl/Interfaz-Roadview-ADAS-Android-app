# CC4 camera preview

In RoadView 0.4.11, tap **Camera ▾** on a CC4 to change sources. Start with **Auto**. Phones keep the standard Android camera.

| Source | Behavior |
| --- | --- |
| Auto | Shares the native front feed when a compatible Virtual Cockpit is installed. On a standalone unit with a configured front DVR, opens that channel directly. Falls back to Android if the automatic preview cannot start. |
| Android | Uses the system camera. Keeps the same texture format and resolution on reconnect. A vendor camera service failure can still interrupt the image. |
| Virtual Cockpit | Receives only the front preview from a running compatible cockpit. Requires the trusted RoadView build and Virtual Cockpit 0.7.11 or later. |
| ADAS front / rear | Opens DVR channel 5 or 7. |
| 360 front / rear / left / right | Opens surround channel 0, 1, 2 or 3. |

Virtual Cockpit, root and Shizuku are optional. Direct access depends on the unit's DVR service and can interrupt another preview. Manual choices never silently switch to a different camera. If a camera has no signal, select a connected input or return to **Auto**.

## Adjust a surround camera

Select a 360 input and tap **Lens**. Move the slider to straighten the image. **Original** restores the full fisheye view. **Done** saves the setting separately for that camera. The initial setting is 85%. A stronger correction crops more of the outer view.

The GPU applies an approximate equidistant lens model before detection. At 100% the virtual horizontal field of view is about 120° before screen cropping. This is a visual adjustment. It does not calibrate distances or change the factory 360 app. Rear and side driving overlays have not been validated.

## Validation

Stationary CC4 Pro tests with DVR 13 covered shared and direct ADAS front, ADAS rear, 360 rear and both sides. The front surround camera was disconnected. Rear captures covered 0%, 85% and 100%. The emulator tests cover source selection, loss of signal, player controls and window layout. These tests do not establish reliability in traffic.
