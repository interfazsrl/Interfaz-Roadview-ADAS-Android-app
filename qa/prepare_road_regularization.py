"""Preserve road-domain examples when adapting a public detector to catalog art.

Pseudo labels are fallible. This source is excluded from independent road tests.
No manually supplied test boxes or expected event timestamps are used.
"""
import argparse,json,shutil,hashlib
from pathlib import Path
import cv2
from sign_checkpoint import load
p=argparse.ArgumentParser();p.add_argument('base',type=Path);p.add_argument('video',type=Path);p.add_argument('output',type=Path);a=p.parse_args()
a.output.mkdir(parents=True,exist_ok=True);shutil.copyfile(a.base,a.output/'europe.pt')
images=a.output/'dataset/images/train';labels=a.output/'dataset/labels/train'
images.mkdir(parents=True,exist_ok=True);labels.mkdir(parents=True,exist_ok=True)
model=load(a.base)
cap=cv2.VideoCapture(str(a.video));fps=cap.get(cv2.CAP_PROP_FPS);end=cap.get(cv2.CAP_PROP_FRAME_COUNT)/fps
records=[]
for index in range(160):
    seconds=60+(end-65)*index/159
    cap.set(cv2.CAP_PROP_POS_MSEC,seconds*1000);ok,im=cap.read()
    if not ok:continue
    h,w=im.shape[:2];im=cv2.resize(im,(960,round(h*960/w)),interpolation=cv2.INTER_AREA)
    result=model.predict(im,imgsz=640,conf=.40,device=0,verbose=False)[0]
    rows=[]
    for box,label,confidence in zip(result.boxes.xywhn.cpu().tolist(),result.boxes.cls.cpu().tolist(),result.boxes.conf.cpu().tolist()):
        rows.append((int(label),box,float(confidence)))
    name=f'road-{index:04d}';cv2.imwrite(str(images/(name+'.jpg')),im,[cv2.IMWRITE_JPEG_QUALITY,94])
    (labels/(name+'.txt')).write_text(''.join(f'{label} '+ ' '.join(f'{v:.7f}' for v in box)+'\n' for label,box,_ in rows))
    records.append(dict(image=name,source_seconds=seconds,teacher_detections=rows))
    if index%20==0:print('Prepared road-domain frame',index,flush=True)
cap.release()
(a.output/'road-domain-protocol.json').write_text(json.dumps(dict(source=a.video.name,source_used_for_training=True,
    excluded_from_independent_evaluation=True,teacher='Unchanged public base checkpoint',threshold=.4,
    note='Pseudo labels are fallible; no accuracy claim from agreement with this teacher.',frames=records),indent=2))
print('Prepared',len(records),'road-domain frames',flush=True)
