# Recorded-road sign evaluation

`qa/sign_road_stream.cpp` builds against the application's actual C++ `SignModel`,
`Detector`, `SpeedReader`, `SignTimeline` and `SignIcons`. It receives chronological
frames through a loopback-only connection forwarded by ADB. It does not receive
expected sign classes, annotated boxes, user timestamps or teacher labels.

`qa/scan_road_signs.py` sends sampled frames from local recordings. Each output row
records source time, current-frame detections, the badge set, and the SHA-256 of
the native rendered frame. The native harness draws a highlight only for an
actual detector result. The original, unannotated detector input is retained
alongside it. The report generator never moves or adds a box.

These are exported detector frames, not screenshots of the complete application
UI. The full player UI has separate Android instrumentation tests.

`qa/road_sign_report.py` groups observations into tentative physical-sign tracks.
A review may accept a correctly detected sign or reject a false positive,
misclassification, ambiguous image or duplicate. A review does not supply labels
to inference or generate replacement detections. One-frame detections and
multiple-frame tracks remain distinguishable. The target count refers to unique
reviewed signs, not repeated frames of the same sign.

`qa/reuse_sign_review.py` can transfer an existing visual review to a new run
only when the source image SHA-256 is identical and the new detector produced
the same sign kind/value at an overlapping location in that exact frame. It
counts at most one new track per previously reviewed physical sign. Ambiguous
or unmatched tracks remain unreviewed. This reuses evaluation labels; it never
passes them to inference, changes a detection, or paints an expected box.

Important limits:

- Chronological sampling is an offline recognition test, not a live-device
  performance or full-video recall measurement.
- Seeing a badge of the same type is recorded separately from a current-frame
  detection. Persistent badges do not count as new signs.
- This sign-only harness does not run the lane, road-motion, zebra or railway
  passage logic. It cannot establish that a badge disappears at the correct
  physical location.
- A sparse scan can miss brief signs. The absence of a detection is retained;
  expected locations are never inserted as detections.
- Selected regression windows are generated around every prior automatic
  candidate, including rejected mistakes. Their protocol records the windows;
  they are not an unbiased continuous-video recall test. No expected boxes or
  classes are sent to the detector.
- If a reviewed road frame is later used for training, its evidence remains a
  real detector output but no longer counts as independent validation of that
  trained model. Training provenance records this distinction.
- Private videos, detector inputs and detailed evidence reports stay outside the
  public source repository.

Build the harness with `build-native.ps1 -Abi x86_64 -TestSource qa/sign_road_stream.cpp`.
Use the explicitly selected local emulator; do not connect this evaluator to a
live car by default. Models and Android shared libraries must be staged in the
private QA directory before invoking the runner.
