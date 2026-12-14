"""Evaluate public RDD weights on actual footage; save raw predictions separately."""
import os
os.environ.update(OMP_NUM_THREADS='2', MKL_NUM_THREADS='2', YOLO_AUTOINSTALL='false')
import json, hashlib
from pathlib import Path
import cv2, torch
from safetensors.torch import load_file
from ultralytics import YOLO
from ultralytics.nn.tasks import DetectionModel

torch.set_num_threads(2)
root=Path(__file__).resolve().parents[1]
directory=root/'build/windows/potholes'
model=YOLO('yolov8n.yaml')
model.model=DetectionModel('yolov8n.yaml',nc=4,verbose=False)
model.model.load_state_dict(load_file(str(directory/'model.safetensors')),strict=True)
model.model.names={0:'longitudinal_crack',1:'transverse_crack',2:'alligator_crack',3:'pothole'}
model.model.args={'imgsz':416,'task':'detect','model':'yolov8n.yaml'}
model.save(str(directory/'rdd-local.pt'))
samples=root/'build/windows/qa/road-corrections'
results=[]
for path in sorted(samples.glob('potholes-*.jpg')):
    if path.stem.endswith('contact'):continue
    bgr=cv2.imread(str(path))
    for size in (416,640):
        pred=model.predict(bgr,imgsz=size,conf=.25,device='cpu',verbose=False)[0]
        detections=[{'class':int(c),'confidence':float(p),'box':b.tolist()} for b,p,c in zip(pred.boxes.xyxy.cpu(),pred.boxes.conf.cpu(),pred.boxes.cls.cpu())]
        results.append({'image':path.name,'size':size,'detections':detections})
        cv2.imwrite(str(directory/f'{path.stem}-{size}.jpg'),pred.plot())
(directory/'evaluation.json').write_text(json.dumps(results,indent=2))
print('Frames',len(results),'pothole detections',sum(d['class']==3 for r in results for d in r['detections']),flush=True)
export=model.export(format='ncnn',imgsz=416,quantize=16,device='cpu',batch=1,end2end=False,nms=False,verbose=False)
print('Export',export,flush=True)
