"""Create a private environment from the supplied Python 3.13 Windows wheels."""
import os
import sys
from pathlib import Path
import subprocess
import hashlib
import venv


def main():
    if sys.version_info[:2]!=(3,13) or sys.platform!="win32" or sys.maxsize<2**32:
        raise SystemExit("Use 64-bit CPython 3.13 for Windows.")
    base=Path(__file__).resolve().parent
    python=base/".runtime"/"Scripts"/"python.exe"
    marker=base/".runtime"/"roadview-ready"
    lock=base/"requirements.lock"
    stamp=hashlib.sha256(lock.read_bytes()).hexdigest()
    if marker.is_file() and python.is_file() and marker.read_text().strip()==stamp:
        return
    print("Preparing a private environment from offline wheels. This can take a minute.",flush=True)
    venv.EnvBuilder(with_pip=True).create(str(base/".runtime"))
    subprocess.run([str(python),"-I","-m","pip","--isolated","--disable-pip-version-check","install",
        "--no-index","--no-cache-dir","--no-compile","--only-binary=:all:","--require-hashes",
        "--find-links",str(base/"wheels"),"-r",str(lock)],check=True,cwd=base)
    subprocess.run([str(python),"-I","-c","import cv2,numpy,onnxruntime"],check=True)
    marker.write_text(stamp,encoding="ascii")
    print("Ready.",flush=True)


if __name__=="__main__":main()
