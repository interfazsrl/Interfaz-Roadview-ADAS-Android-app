"""Export a locally trained, trusted checkpoint for the Android sign branch."""
import os
os.environ.update(OMP_NUM_THREADS='2', MKL_NUM_THREADS='2', YOLO_AUTOINSTALL='false')
import argparse, json, shutil, hashlib
from pathlib import Path
import torch
from ultralytics import YOLO
torch.set_num_threads(2)
p=argparse.ArgumentParser();p.add_argument('checkpoint',type=Path);p.add_argument('output',type=Path)
a=p.parse_args();a.output.mkdir(parents=True,exist_ok=True)
model=YOLO(a.checkpoint)
print('Loaded local candidate:',len(model.names),'classes',flush=True)
directory=Path(model.export(format='ncnn',imgsz=320,quantize=16,device='cpu',batch=1,end2end=False,nms=False,verbose=False))
files={}
for ext in ('param','bin'):
    dest=a.output/('signs.'+ext);shutil.copyfile(directory/('model.ncnn.'+ext),dest)
    files[dest.name]=dict(bytes=dest.stat().st_size,sha256=hashlib.sha256(dest.read_bytes()).hexdigest())
(a.output/'export.json').write_text(json.dumps(dict(classes=model.names,files=files,
    source_sha256=hashlib.sha256(a.checkpoint.read_bytes()).hexdigest(),precision='FP16 weights',input=320,
    pnnx='20260526',ncnn='20261020',ultralytics='8.4.234'),indent=2))
print(json.dumps(files),flush=True)
