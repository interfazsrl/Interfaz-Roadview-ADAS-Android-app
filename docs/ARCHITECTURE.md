# Architecture

`CameraSource` and `ClipSource` feed a preview and a bounded inference pipeline. `Engine` bridges Java and native C++. Object detection uses YOLOX Nano/Tiny through ncnn; the native tracker updates positions between accepted detections. Appearance and motion evidence support experimental direction filtering and lead-vehicle selection.

Lane geometry uses the native lane/curve/curb estimators, temporal identity and fitted paint-candidate weights. Solid/dashed classification, physical-edge identity, panel projection, centering colors and crossing pulses are distinct concerns. Neural Lane Lab exports are research candidates and are not the live Android lane model in version 0.4.6.

The traffic-sign branch uses a public European sign detector plus OpenCV CRNN for printed speed values. Detailed proposal tiles alternate with full-scene scans. Vehicle context rejects some speed stickers on vehicles. A separate timeline manages confirmed badges and crossing passage. Model proposals are not rendered as confirmed detections.

The pothole branch uses an adapted YOLOv8n/ncnn model on a 960 x 288 road crop. It has its own persistent executor, a single outstanding job, source epochs and a 120 ms minimum submission interval. It never queues a backlog. Batched forward/backward optical flow carries delayed detections through a bounded exposure history to the current frame; stale observations expire. Crack and broken-asphalt model classes are not displayed.

## Switches and performance

### Preview and camera recovery

The camera and local video fill the app window with a centered crop. The source aspect ratio is preserved. On CC4 the system bars stay outside this window. Calibration maps through the complete preview rectangle, including its off-screen portions. The detector and lane editor keep the full usable frame. Sign badges are composed within the visible crop.

On CC4 and CC4 Pro, Camera2 starts with the vendor preview defaults and a SurfaceTexture on a dedicated camera thread. A single reusable RGBA buffer feeds the render worker. Native code takes an owned copy for inference. If fresh frames stop or the output is invalid, a new session alternates between texture and YUV capture and can try smaller advertised sizes. Phones keep the original YUV path.

Only a successful surface post counts as a delivered frame. The CC4 checks sample pixels to reject solid green frames and detect a repeated image even when camera timestamps advance. The checks run only on live CC4 input. A completely static, noiseless feed may also trigger a retry. The watchdog cannot recover a blocked camera driver call or supply a missing camera signal.

### Inference

Most object-category switches change display filtering, not the underlying YOLOX classes. Lane processing can stop when both lane boundaries and lead-vehicle selection are disabled. Disabling traffic signs stops new submissions to the sign branch. Disabling potholes stops submissions to their branch. Reduced contention may help throughput, but it does not automatically improve the remaining model's accuracy.

`AI/s` is accepted new vehicle/person detector outputs per second. Preview FPS, sign scans and tracked intermediate frames are not added to this counter. The sign-image review measures only the sign branch, so its scan time must not be interpreted as this UI counter.

## Public components

| Component | Purpose | License |
| --- | --- | --- |
| [YOLOX](https://github.com/Megvii-BaseDetection/YOLOX) | Objects | Apache-2.0 |
| [ncnn](https://github.com/Tencent/ncnn) | Mobile inference | BSD-3-Clause and bundled notices |
| [OpenCV](https://github.com/opencv/opencv) | Image processing and OCR runtime | Apache-2.0 |
| [European sign detector](https://huggingface.co/dsilbermann/traffic_sign_detection_europe) | Traffic signs | AGPL-3.0 |
| [Adapted RDD2022 YOLOv8n](https://huggingface.co/dronefreak/rdd2022-yolov8n) | Potholes | AGPL-3.0; adaptation data CC BY 4.0 |
| [OpenCV Zoo CRNN](https://github.com/opencv/opencv_zoo/tree/main/models/text_recognition_crnn) | Speed-number reading | Apache-2.0 |
| [UFLDv2](https://github.com/cfzd/Ultra-Fast-Lane-Detection-v2) | Offline lane teacher | MIT |
| [YOLOP](https://github.com/hustvl/YOLOP) | Offline drivable-area teacher | MIT |

Exact conversion notes, hashes and source links are in the Android model notices and Lane Lab guide. Original training videos and private evaluation images are not distributed in this repository.
