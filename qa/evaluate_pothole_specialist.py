"""Evaluate pinned public specialist weights; allow only known model types."""
import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2',YOLO_AUTOINSTALL='false')
import hashlib,importlib,json,requests,torch,cv2
from pathlib import Path
from ultralytics import YOLO
torch.set_num_threads(2);cv2.setNumThreads(2)
root=Path(__file__).resolve().parents[1];p=root/'build/windows/potholes/specialist';p.mkdir(parents=True,exist_ok=True)
revision='42b586f1ff38944fdd5fcc8fd6112451bbe15fb9'
base='https://huggingface.co/DanielsStulpe/pothole-detection/resolve/'+revision+'/'
records=[]
for name in ['README.md','baseline_yolov8.pt','yolo26_best.pt']:
    dest=p/name
    if not dest.exists():
        r=requests.get(base+name,timeout=90);r.raise_for_status();dest.write_bytes(r.content)
    records.append(dict(file=name,sha256=hashlib.sha256(dest.read_bytes()).hexdigest(),source=base+name))
(p/'sources.json').write_text(json.dumps(records,indent=2))
results=[]
for name in ['baseline_yolov8.pt','yolo26_best.pt']:
    path=p/name;allowed=[]
    for symbol in torch.serialization.get_unsafe_globals_in_checkpoint(path):
        if not symbol.startswith(('torch.nn.modules.','ultralytics.nn.modules.','ultralytics.nn.tasks.')):raise ValueError(symbol)
        module,key=symbol.rsplit('.',1);allowed.append(getattr(importlib.import_module(module),key))
    original=torch.load
    def safe(*args,**kwargs):kwargs['weights_only']=True;return original(*args,**kwargs)
    with torch.serialization.safe_globals(allowed):
        torch.load=safe
        try:model=YOLO(path)
        finally:torch.load=original
    print(name,model.names,flush=True)
    for path in sorted((root/'build/windows/qa/road-corrections').glob('potholes-*.jpg')):
        if 'contact' in path.name:continue
        im=cv2.imread(str(path));pred=model.predict(im,imgsz=640,conf=.25,device='cpu',verbose=False)[0]
        detections=[dict(label=int(c),score=float(s),box=b.tolist()) for b,s,c in zip(pred.boxes.xyxy.cpu(),pred.boxes.conf.cpu(),pred.boxes.cls.cpu())]
        results.append(dict(model=name,image=path.name,detections=detections))
        cv2.imwrite(str(p/(Path(name).stem+'-'+path.name)),pred.plot())
    print(name,'detections',sum(len(r['detections']) for r in results if r['model']==name),flush=True)
(p/'evaluation.json').write_text(json.dumps(results,indent=2))
