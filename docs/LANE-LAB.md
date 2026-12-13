# Lane Lab 1.3

The release ZIP contains the Windows tools, teacher weights, native scanner and locked runtime wheels. It needs Windows x64 and Python 3.13 x64 with pip and Tcl/Tk. Extract the whole ZIP before starting; do not run it inside the archive.

## Automatic workflow

Run `Start.cmd` or `Auto-Train.cmd`, then select a video folder. Dropping a folder onto the command also works. Videos remain local. The first minute of long recordings is skipped; by default up to 2,000 samples per video are spread over the recording, with a five-second sampling step.

UFLDv2 proposes up to four painted-boundary trajectories. YOLOP supplies drivable-area masks. Mirrored and neighboring-frame consistency checks reject some uncertain examples. These teachers can still miss curves, curbs or faint markings. They do not label every road boundary or reliably distinguish all solid/dashed/curb classes.

The neural stage trains an image-to-mask network on the generated examples. On its first run it downloads PyTorch and dependencies into `.neural`. The installer selects CUDA 11.8 / PyTorch 2.7.1 for older NVIDIA GPUs with compute capability below 7.5, or CUDA 12.8 / PyTorch 2.10.0 otherwise. CPU fallback uses two threads. A GPU with at most 4 GB uses a bounded batch size. Initial downloads take several GB; later processing can run offline.

`Auto-Train.cmd` defaults to 30 epochs. `Train-Neural.cmd` defaults to 12. Pass `--epochs 30` to choose another count. `Auto-Labels.cmd --limit 0` removes the per-video sample cap; `--step 2` samples more densely. Stop with Ctrl+C and run again to reuse completed labeling work.

## Results

`Workspace/neural-exports` receives a timestamped ZIP containing `lane-net.onnx`, `lane-net.pt`, `report.json` and previews. Input is RGB float32 in [0,1], NCHW `1x3x192x320`; output channels are lane-geometry and drivable-surface logits. Apply sigmoid for probabilities.

The final fifth of each video is held out with a ten-second buffer. Scores measure agreement with automatic teachers, not independently annotated road truth. Examine validation previews, especially curves, unpainted edges, rail tracks, fences, shadows and night scenes.

**These exports are candidates. RoadView Android 0.4.5 does not load them automatically.** Keep the ZIP for evaluation and a later integrated model release. This workflow does not train vehicle or sign detection.

## Optional tools

- `Auto-Labels.cmd`: prepare teacher examples only.
- `Train-Neural.cmd`: train from saved teacher examples.
- `Contours.cmd`: optional manual contour correction and propagation.
- `Legacy.cmd`, `Review.cmd`, `Fit.cmd`: older paint-candidate fitting workflow.
- `Verify.cmd`: check the bundled legacy native scanner and YOLOP runtime.

Manual corrections are optional. Propagated contours must still be inspected; optical tracking can drift. Never treat automatic propagation as verified annotation.

## Teacher provenance

- UFLDv2 CULane ResNet34 ONNX conversion: [PINTO model zoo](https://github.com/PINTO0309/PINTO_model_zoo/tree/main/324_Ultra-Fast-Lane-Detection-v2), upstream [UFLDv2](https://github.com/cfzd/Ultra-Fast-Lane-Detection-v2), MIT. SHA-256 `36e1f6741644d334cf262da47ee030e62b7e64e85257a7d951519ea08d79c3be`.
- YOLOP ONNX, upstream commit `8d8f68df318c71f01d6f813c024df646c7d1978f`, MIT. SHA-256 `cd66a3e0087a7258ae07768cc02cb742eed93865727ae4c9baf969b8fa190696`.

The repository contains source; the release ZIP additionally includes these large teacher files and runtime wheels. No driving videos or existing user workspaces are bundled.
