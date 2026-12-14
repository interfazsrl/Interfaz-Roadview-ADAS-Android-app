"""Export the selected local checkpoint for the Android road-only branch."""
import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2',YOLO_AUTOINSTALL='false')
import argparse,shutil,json,hashlib,torch
from pathlib import Path
from ultralytics import YOLO
torch.set_num_threads(2)
parser=argparse.ArgumentParser();parser.add_argument('checkpoint');parser.add_argument('--install',action='store_true');args=parser.parse_args()
root=Path(__file__).resolve().parents[1];out=root/'build/windows/road-damage/export';out.mkdir(parents=True,exist_ok=True)
checkpoint=out/'road-damage.pt';shutil.copy2(args.checkpoint,checkpoint)
model=YOLO(checkpoint)
export=Path(model.export(format='ncnn',imgsz=[288,960],device='cpu',batch=1,half=False,dynamic=False,nms=False,verbose=False))
record=dict(checkpoint_sha256=hashlib.sha256(checkpoint.read_bytes()).hexdigest(),input=[288,960],classes=model.names,artifacts={})
for source,name in [('model.ncnn.param','road-damage.param'),('model.ncnn.bin','road-damage.bin')]:
    p=export/source;record['artifacts'][name]=dict(bytes=p.stat().st_size,sha256=hashlib.sha256(p.read_bytes()).hexdigest())
    if args.install:shutil.copy2(p,root/'app/src/main/assets'/name)
(out/'manifest.json').write_text(json.dumps(record,indent=2)+'\n')
print(record,flush=True)
