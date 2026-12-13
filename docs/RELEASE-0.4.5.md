# RoadView 0.4.5 / Lane Lab 1.3

This publication contains the latest existing Android functionality and a portable Windows lab package. It does not claim a newly trained vehicle or traffic-sign model.

## Android

- Sectioned hamburger menu: Detections, Lanes, Calibration, Performance; visible version number and original Interfaz logo.
- Curved lane ribbons, independent road-edge identity, temporal paint-style confidence and perspective panels.
- Relative lane-centering colors and draggable center/horizon calibration.
- Red crossing pulses on the affected side, based on a tracked boundary crossing the calibrated camera reference.
- Independent sign inference, stacked sign proposals, numeric confirmation and crossing-badge passage tracking.

## Windows

Lane Lab 1.3 includes automatic UFLDv2/YOLOP labeling, neural candidate training, optional contour correction, portable video-folder selection and older-GPU dependency selection. Teacher models and locked runtime wheels are included. Source videos and previous workspaces are not included.

## Publication checks

- ARM64 Android release signature verified against the existing publisher certificate.
- A fresh public-source ARM64 debug build and Android lint completed successfully.
- Latest UI and lane replay inspected in the dedicated Android 33 GPU emulator.
- Windows dependencies installed from the packaged wheels in a fresh Python 3.13 environment.
- Native scanner self-check passed; both automatic teachers loaded and produced finite, correctly shaped outputs in a one-frame smoke test. This test is not a quality score.
- The [62-frame traffic-sign diagnostic](SIGN-IMAGE-REVIEW.md) documents delays and remaining misses.

Full vehicle validation and a new sign-training run were not performed for this publication. Lane neural exports still require evaluation and explicit Android integration.
