# Sign image review — 2026-12-13

This is a diagnostic test of the unmodified 0.4.5 sign pipeline, not a model-training result or an accuracy benchmark.

62 supplied images were grouped into 44 series. Letter-suffixed frames remain in the same series; different numbered occurrences remain separate. There are 61 unique images: cases 021 and 022 are byte-identical.

The native Android x86_64 probe uses GPU inference, the production sign model and OCR, and YOLOX vehicle context. Each isolated image receives eight scans, resetting proposal state between images. A second test scans each supplied frame once, retaining proposal state within a series. Letter order has no measured video timing. The confirmed-badge timeline is not evaluated.

| Observation | Result |
| --- | --- |
| Images with any accepted output on the first scan | 28 / 62 |
| Images with any accepted output within eight scans | 37 / 62 |
| Images with any accepted output in the sequence test | 28 / 62 |
| Median sign-branch scan time, isolated test | 213.1 ms |
| Median sign-branch scan time, sequence test | 214.2 ms |

These are output-presence counts, **not recall or precision**: frames can contain multiple signs, unsupported classes and false outputs. Timing is from a bounded local Android emulator on an Intel i5-6600 / GTX 1060 host; it is not a phone or vehicle benchmark and excludes the initial vehicle-context pass.

The extra nine images with outputs after repeated scans confirm that a still image can require several proposal rotations. Stacked signs are not always recovered together. End-of-overtaking and end-of-speed signs remain weak. Curve chevrons, settlement-name text and painted road symbols are not supported output classes and must not be silently counted as successful detections.

The [case table](sign-image-cases.json) records accepted outputs with English case IDs. An output is not necessarily correct. Original images, filenames and the annotated HTML review remain private. Probe source is in `qa/sign_image_probe.cpp`. No model weights or thresholds were changed by this test.
