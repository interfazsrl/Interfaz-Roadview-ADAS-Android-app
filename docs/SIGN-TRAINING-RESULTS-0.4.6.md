# Sign training results — RoadView 0.4.6

This update promotes a narrow, measured improvement to chevron recognition.
It does not claim that all traffic-sign misses or classification errors are fixed.

## Controlled full-frame comparison

The original and selected weights were tested using the same current Android
C++ detector, thresholds, numeric reader and postprocessing. Inputs were 61
unaltered full road frames containing 60 reviewed positive targets and one
negative target (a minimum-vehicle-distance sign that should not be displayed).
Expected labels and boxes were used only afterward for scoring.

| Measure | Original weights | Selected weights |
|---|---:|---:|
| Positive targets correct on the first scan | 50 / 60 | 55 / 60 |
| Positive targets correct at least once within eight scans | 56 / 60 | 59 / 60 |
| Positive targets completely missed | 3 | 0 |
| Positive targets with only a wrong-class result | 1 | 1 |
| Negative target correctly ignored | 0 / 1 | 0 / 1 |
| Targets with any wrong-class observation across eight scans | 3 | 3 |

The three recovered targets are chevron panels. Twelve additional targets have
more correct observations across the eight scans. A target can be recognized
correctly in one scan and incorrectly in another; the last row retains those
errors. Eight repeated scans of one still image are **not** eight real video
frames or a measurement of live driving recall. These selected targets are not
exhaustive annotations, so this is not road-wide precision or recall.

The validation examples were kept out of correction training by source-frame
hash and recording section. They still share a route/camera domain, and model
selection uses this set. A broader independent benchmark remains necessary.
The machine-readable counts and changed targets are in
[sign-training-0.4.6.json](sign-training-0.4.6.json).

## Supplied road-frame regression set

The separate 62-image collection contains series of sign approaches. The
original baseline produced a detection in 30 images on the first scan and 39
within eight scans; the selected pipeline produces detections in 33 and 45,
respectively, without losing an output-containing image. The six gained images
were visually reviewed and contain real chevron panels. Detection presence
alone is not accuracy: other incorrect detections and remaining misses are
retained in the local comparison. This pipeline comparison is separate from
the controlled weight-only test above.

## Recorded-road evidence

The selected model and current native pipeline processed **1,108 frames** at
2 sampled frames per second in chronological regression windows. They produced
detections in 324 frames, grouped into 176 candidate tracks. Review retained
**112 distinct physical signs** and excluded 64 mistakes, ambiguous cases,
duplicates or signs addressed to side roads. All 176 candidates remain in the
private evidence report; rejected results are not erased from screenshots.

The detector itself generated every highlight. Original input images, raw
outputs, timestamps, model/native hashes, review decisions and screenshot
SHA-256 hashes accompany the local gallery. Existing reviews were reused only
for identical source images and matching current predictions. Each previously
reviewed physical sign was counted at most once; new cases were visually checked.

This establishes more than 100 real, reviewed detection examples, **not** a
precision/recall score. The scan is sparse and its windows were selected from a
previous run. Some early recording sections also contributed correction crops,
so this is a development regression set, not independent test data. Single-frame
and multiple-frame observations are distinguished in the gallery. The source
recording, inputs and detailed gallery are not distributed in the public repo.

## What was trained and retained

A ten-epoch correction run used 85 reviewed road crops (six scale variants each)
and 400 augmented catalog images: 910 training images. The broad candidate
increased targets with wrong-class observations from 3 to 12, while leaving the
correct-target count unchanged. It was rejected despite better patch scores.

Only its final classification rows for right/left chevrons (160/161) were copied
into the original 171-class network. Other class rows, backbone, localization
and normalization parameters remain exact original tensors. There is no runtime
ensemble or larger input resolution. Direction is also checked within the
already detected chevron crop; geometry never creates a new detection box.

Separate minimum-distance rejection experiments did not fix the reserved road
example, and their additional channels were excluded. Earlier radar and extra
speed catalog training was not promoted either. The vehicle models are unchanged.

The training/export tools and selection audit are described in
[SIGN-TRAINING.md](SIGN-TRAINING.md). Bundled model hashes are recorded in
[SOURCES.txt](../app/src/main/assets/notices/SOURCES.txt).

## Remaining errors

- Minimum-distance signs can still be mistaken for no-overtaking signs.
- Some small, blurred or occluded signs are missed; speed numbers can be wrong.
- Recognizing a sign does not establish that it applies to the camera's road.
  Side-road yield/priority applicability remains unresolved.
- Radar catalog examples did not establish reliable road detection.
- A striped obstacle marker was incorrectly returned as a chevron in the road
  regression. It is retained as a rejected example, not counted as a success.
- A sign-only offline harness does not validate the moment a crossing, junction,
  railway or curve has physically been passed.

## Application checks

The signed ARM64 release and the public source build pass Android lint. Fourteen
player instrumentation checks cover real touch gestures, seek acknowledgement,
pause/play, control visibility and hold/release behavior. Native tests cover sign
semantics, truck-sticker rejection, reminder lifetimes, lane-derived restriction
state, chevron direction and ambiguous red shapes.

These are local PC/emulator tests, not measurements of OnePlus or CC4 frame rate.
