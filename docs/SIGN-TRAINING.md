# Traffic-sign training and validation

The public European sign detector is the starting point. Model provenance and
the original checkpoint hash are recorded in the bundled notices. The detector
and training workflow do not use an automotive vendor's proprietary SDK.

The December 2026 reference collection contains 133 images, 132 distinct by hash.
It mostly contains sign illustrations, not annotated driving scenes. Reviewed
labels retain separate classes for height, weight, truck-only prohibitions and
general no-overtaking. Whole rear views of vans with speed stickers are negative
examples for posted speed limits. Composite and ambiguous references are excluded.

The catalog split uses separate original image identities: 100 training
references generate 400 augmented images; 22 held-out references contain 21
positive objects and one negative image. Related artwork can still share style.
Catalog validation is not road-scene accuracy.

Candidates add radar and speed values 5, 35 and 130 to the original 171 classes.
The first run uses 24 epochs, 320-pixel inputs, batch size two, AdamW at 0.0002,
ten frozen layers and seed 4614. Horizontal flips are disabled because sign
direction matters. Existing classification channels are copied when the head
is enlarged. A checkpoint is durably written only after validation.

A second candidate adds 160 road-domain frames with pseudo labels from the
unchanged public model, freezes twenty layers, uses 0.00005 learning rate and
runs for twelve epochs. Its training recording is excluded from independent
recorded-road evaluation. These teacher labels are fallible; they provide domain
regularization, not human ground truth. Weight interpolation is also evaluated
as a candidate, never assumed to improve the detector.

Use `qa/train_sign_model.py BASE DATASET_YAML OUTPUT` with a reviewed YOLO-format
dataset. Exact scripts for export, interpolation and recorded-road checks are
in `qa/`. The private reference images and recordings are not distributed.
An exported model must pass road regression checks before replacing APK assets.

## Reviewed road-error corrections

The focused correction experiment uses 85 visually reviewed road-sign patches
from the first twenty minutes of one recording, plus the 400 catalog training
images. Six scale variants per road patch produce 910 training images. The
validation set has 61 different road targets and 22 catalog references. Road
validation targets are from 20:30 onward, except one separately reserved
minimum-distance sign. Exact source-frame hashes must not cross the split.

This is supervised correction, not a model labelling its own mistakes as truth.
Candidate boxes are reviewed against the original image, the class is corrected
when necessary, and ambiguous objects are omitted. Minimum vehicle spacing has
its own non-displayed class so that it does not teach a no-overtaking response.
Training patches and their annotations are stored separately from immutable
detector evidence. A recording section used for this training is subsequently
development data, not an independent road test.

`qa/prepare_reviewed_sign_corrections.py` requires an explicit reviewed manifest.
`qa/train_sign_corrections.py` trains only selected final classification output
rows. Backbone, localization weights, batch-normalization statistics and other
class rows are frozen and checked for exact equality after every epoch. Weight
decay is disabled to keep masked rows unchanged. This restriction reduces the
scope of an update; it does not guarantee better recognition.

`qa/score_sign_patch_candidates.py` compares fixed-threshold predictions on
held-out patches. `qa/score_sign_native_targets.py` compares the actual Android
detector on unaltered full frames. The native detector receives images only;
the expected class and box are used afterward for scoring. These selected
targets are not exhaustive frame annotations, so unmatched detections are not
silently treated as false positives and target recall is not road-wide recall.

Evaluation distinguishes:

- one neural scan of a still frame;
- repeated scans of a still frame, which can inspect more proposed regions;
- chronological sampled-video detections;
- temporally confirmed badges;
- reviewed unique physical signs and rejected duplicates/errors.

More frames with any detection can mean more false positives. A candidate is
not selected by that count alone. Native rendered evidence and raw JSON retain
the model's mistakes as well as successful detections. See
[recorded-road evidence](ROAD-SIGN-EVIDENCE.md) for the protocol.

## Keeping a useful correction without unrelated regressions

The broad ten-epoch correction candidate improved patch scores, but did not
improve the full-frame target count: both the original and candidate recognized
56 of 61 reviewed targets. Targets with at least one wrong-class observation
increased from 3 to 12. That candidate was rejected.

`qa/select_sign_class_updates.py` copies only the reviewed chevron-class output
rows (160 and 161) into the original 171-class network. Every other original
classification row, backbone/localization weight and normalization statistic
is retained. This is a single network at runtime, not an ensemble. It must still
pass the same native tests: unchanged weights do not guarantee unchanged
predictions because classes compete during postprocessing.

Separate minimum-distance rejection experiments used tight sign patches and
patches retaining road context. Neither fixed the reserved full-frame example.
Those extra channels are excluded from the selected 171-class network. The radar
and additional speed channels from earlier catalog experiments are excluded too;
their catalog training did not establish reliable road recognition.

The dataset preparation, training, export, native scoring and evidence report
steps are scripted. Accepted corrections still require a trustworthy label;
model confidence alone cannot determine whether a missed or misclassified sign
is correct. No test annotation is passed to the inference executable.
