# Far lane contacts and visible potholes

This is a replacement of RoadView **0.4.6**, with the same version code and
signing identity. Download the APK again and install it over the previous build.
Windows Lane Lab 1.3 is unchanged.

## Lane placement

Paired lane tips share the supported far depth without forcing the width of
a straight-road perspective projection. That old projection could move both
tips away from correctly measured paint on curves. The far-field refinement
now checks narrow paint ridges in the current image and preserves nearby
geometry. During short dash gaps, optical flow uses motion measured at different
image depths instead of applying one near-field translation to the entire line.

![Native left-curve rendering](images/curve-left-contact.jpg)
![Native right-curve rendering](images/curve-right-contact.jpg)

Native regression checks passed for curved contacts, near-geometry preservation,
solid-to-dashed changes, panel perspective, red crossing and filtered occlusion.
The renderer processed 2,880 consecutive source frames across four recorded-road
windows: 05:00–05:10, 28:10–28:20, 42:35–42:55 and 20:02–20:10. Eighteen still
frames were also compared with the previous implementation. These checks do
not establish perfect lane detection: intermittent missing contours remain,
particularly at long dash gaps, and incorrect candidate lines are still possible.

## Potholes

Open **Detections > Road surface > Potholes**. This option is enabled once when
upgrading; later changes to the switch are remembered. Warnings use a small
yellow exclamation triangle with an orange glow, without a bounding box.
The interface reports loading or an unavailable model instead of silently
presenting an unready branch as operational.

The 960 x 288 input removes blank padding while retaining the useful resolution
of the default 16:9 road crop. Compared with 960 x 480, it processes 40% fewer
input pixels. This is not a measured 40% speed increase.

Only pothole predictions can generate warnings. The trained network retains
separate crack and broken-surface classes as counterexamples. This does not
guarantee that every crack or patch is rejected. No depth is inferred.

![Actual native pothole warning, recorded-road replay](images/pothole-native-replay.jpg)

The screenshot is an actual model-driven rendering from the development
recording, including a training window; it is not an independent accuracy example.
No reference annotation is inserted into the renderer.

Training ran for 23, 17 and 9 epochs in three stages (49 total), with a
validation-selected checkpoint rather than the last epoch,
using the attributed public dataset and 47 visually reviewed private frames.
Private frames were separated into 25 training, 9 validation and 13 test frames,
with temporal buffers. Two crops of one frame stay in the same split.
Repeated training crops are not independent samples. The 665 public images
retain their supplied train/validation/test split; no exact duplicate image
hashes were found across those splits. Near-duplicate or upstream pretraining
overlap has not been exhaustively audited.

A single observation needs confidence 0.60; weaker proposals need repeated
confirmation. On the 133 public validation images, the 0.60 threshold had
71 matched and 3 unmatched boxes, compared with 45 and 2 at 0.68. These are
photo-validation results, not Android video accuracy. Hidden association can
survive 1.3 seconds of verified flow, but visible warnings still expire after
650 ms without a fresh model observation.

## Measured limits

The full Android player test at 1x rendered a pothole warning in only **4 frames**
of the 92-second fixture. It used all enabled detector branches in a two-core
Android emulator and a transcoded 1280 x 720 MPEG-4 fixture. Nine integration
checks passed (controls, loading, seeking, advancing and actual warning output),
but this is **not satisfactory real-time road detection**. The higher count in
the serialized replay below must not be presented as live-player performance.
Physical OnePlus/CC4 performance has not been measured in this update.


- On the 66 public test images, a 640-pixel PyTorch scan at confidence 0.35 and
  overlap 0.5 produced 68 matched boxes, 9 unmatched boxes and 109 missed
  reference boxes. This is a separate photo test, not Android road-video recall.
- On nine reviewed road validation frames, the Android-sized crop produced
  1 matched pothole, 4 misses and no unmatched predictions at the same thresholds.
  Four coarse reference frames were audited against full-resolution coordinates;
  validation outputs had already been inspected. This is development validation,
  not a blinded benchmark.
- The 13 reserved road test frames contained one annotated hole; it was missed.
  None of those frames produced a pothole prediction. The test reference was
  coordinate-audited before inspecting its predictions. This tiny set cannot
  establish general performance.
- The actual Android detector and warning renderer processed the complete
  47:28–49:00 interval: 2,760 frames at 30 source frames/s, with 690 inference
  frames. It emitted 51 raw boxes and displayed warnings in 92 frames. These
  are repeated observations, **not 51 distinct potholes**. Development review found clear cavities as well as ambiguous
  shoulder/dark-patch cases. Small holes and brief appearances remain difficult.

That native replay was serialized on the local emulator/GTX 1060. It is not a
physical OnePlus or CC4 frame-rate measurement. Warnings are propagated using
current image motion and expire when stale; some brief warnings still disappear
when tracking cannot be confirmed. The model remains experimental and requires
more varied reviewed examples before reliable road-wide recall can be claimed.

See [training and provenance](POTHOLE-TRAINING.md) and
[machine-readable validation](validation/lanes-potholes-20261214.json).
