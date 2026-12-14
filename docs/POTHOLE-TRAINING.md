# Pothole model adaptation

The Android pothole branch is a separately trained YOLOv8n network, converted
to ncnn. It processes a road crop at 960 x 288 and emits only the pothole class.
Longitudinal cracks, transverse cracks and broken asphalt remain competing
classes inside the model, but never create warning icons. Depth is not measured.

The upstream checkpoint is [dronefreak/rdd2022-yolov8n](https://huggingface.co/dronefreak/rdd2022-yolov8n), AGPL-3.0.
The public adaptation data is Gurgen Hovsepyan's pothole-detection v2,
[mirrored here](https://huggingface.co/datasets/manot/pothole-segmentation2),
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
Exact revisions and hashes are retained in the bundled model notices.
Public segmentation annotations are converted to detection rectangles.

## Reproduce the workflow

Use a dedicated Python environment with `training/requirements-road-damage.txt`.
The recorded environment used PyTorch 2.7.1 + CUDA 11.8, Ultralytics 8.4.234 and
safetensors 0.8.0. Training was bounded to two CPU threads and small GPU batches.

```powershell
python training/prepare_road_damage.py
python training/train_road_damage.py
python training/prepare_road_damage.py --private
python training/refine_road_damage.py
python training/refine_road_detail.py
python qa/evaluate_road_holdout.py build/windows/road-damage/runs/road-detail/weights/best.pt --split valid
```

The public stage can be reproduced without private recordings. The remaining
steps require your own reviewed frames in `build/windows/road-damage/review`
and `reviewed-annotations.json`. Each record has `seconds`, `split` (train,
valid or test), an optional `image` filename, and `boxes` containing
`[class, x, y, width, height]` in the original 1920 x 1080 frame. Use class 3
for visible potholes, class 2 for broken surface and empty boxes for reviewed
negative frames. Classes 0/1 are cracks. Do not label every dark patch as a hole.

The preparation script generates two road crops per frame and oversamples
training examples only. Keep an entire nearby sequence in one split, with
buffer intervals. Adjacent frames and two crops of one frame are correlated;
they do not count as independent driving events. The included adaptation
scripts intentionally do not generate self-labels from the candidate being tested.
Full-resolution coordinate review is necessary for small holes: approximate
contact-sheet boxes can substantially distort overlap scores.

`qa/evaluate_damage_confidence.py CHECKPOINT` compares display thresholds on
the public validation split. The shipped branch accepts proposals at 0.35,
requires two observations for weaker predictions, or a single observation at
0.60. All displayed positions still require current-frame motion alignment.

Select a checkpoint using validation, then reserve the test split for final
measurement. `qa/evaluate_road_holdout.py` uses the Android crop and image size.
It draws only raw predicted boxes, without inserting reference annotations.
`qa/road_damage_stream.cpp` and `qa/replay_road_damage.py` run the native detector
and actual warning renderer; the resulting video is serialized replay, not
a live-device frame-rate benchmark.

```powershell
python qa/export_road_damage.py PATH_TO_SELECTED_CHECKPOINT --install
```

This writes `road-damage.param` and `road-damage.bin` to the Android assets and
records their hashes. Update the model-cache revision in `Engine.java`, rebuild,
and verify native outputs before publishing. Private footage, references,
training checkpoints and local reports are excluded from the public repository.
