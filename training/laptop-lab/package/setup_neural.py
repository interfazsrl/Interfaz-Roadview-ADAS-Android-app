"""Install isolated neural training dependencies for the current GPU."""
import argparse
import os
import subprocess
import venv
from pathlib import Path


def choose_backend(requested):
    if requested != "auto":
        return requested
    try:
        result = subprocess.run(
            ["nvidia-smi", "--query-gpu=compute_cap", "--format=csv,noheader"],
            check=True, capture_output=True, text=True, timeout=15)
        capabilities = [float(line.strip()) for line in result.stdout.splitlines()]
        # CUDA 11.8 wheels retain support for Pascal (GTX 1060).
        return "cu118" if min(capabilities) < 7.5 else "cu128"
    except (OSError, ValueError, subprocess.SubprocessError):
        return "cpu"


def setup(backend):
    base = Path(__file__).resolve().parent
    py = base / ".neural" / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    if not py.exists():
        venv.EnvBuilder(with_pip=True).create(base / ".neural")
    version = "2.7.1" if backend == "cu118" else "2.10.0"
    stamp = py.parent.parent / f"ready-{version}-{backend}"
    if not stamp.exists():
        print(f"Installing PyTorch {version} ({backend}). First setup needs Internet.", flush=True)
        subprocess.run([str(py), "-m", "pip", "install", "--upgrade", "pip"], check=True)
        subprocess.run([str(py), "-m", "pip", "install", f"torch=={version}", "--index-url",
                        "https://download.pytorch.org/whl/" + backend], check=True)
        subprocess.run([str(py), "-m", "pip", "install", "numpy==2.2.6",
                        "opencv-python-headless==4.12.0.88", "onnx==1.20.1",
                        "onnxruntime==1.24.4"], check=True)
        # Execute a kernel: an import alone does not establish GPU compatibility.
        code = "import torch,cv2,onnx,onnxruntime; "
        if backend != "cpu":
            code += "assert torch.cuda.is_available(), 'CUDA unavailable'; "
            code += "x=torch.ones(32,32,device='cuda'); assert float((x@x).sum())==32768; "
        code += "print('Validated PyTorch',torch.__version__)"
        subprocess.run([str(py), "-c", code], check=True)
        stamp.write_text("ready", encoding="utf-8")
    print(f"Neural training environment ready: {backend}.", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--backend", choices=("auto", "cu118", "cu128", "cpu"), default="auto")
    setup(choose_backend(parser.parse_args().backend))
