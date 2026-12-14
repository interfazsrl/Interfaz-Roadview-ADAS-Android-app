"""Score private temporal holdouts with the same crop/size as Android.

Labels are review input only; highlights contain raw model predictions.
"""
import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2',YOLO_AUTOINSTALL='false')
import argparse,json,cv2,torch
from pathlib import Path
from ultralytics import YOLO
torch.set_num_threads(2);cv2.setNumThreads(2)
p=argparse.ArgumentParser();p.add_argument('model');p.add_argument('--split',default='valid');p.add_argument('--name',default='native-crop');a=p.parse_args()
root=Path(__file__).resolve().parents[1];work=root/'build/windows/road-damage';out=work/'evaluation'/a.name;out.mkdir(parents=True,exist_ok=True)
model=YOLO(a.model);annotations=json.loads((work/'reviewed-annotations.json').read_text());records=[];tp=fp=fn=0
def iou(a,b):
    x=max(a[0],b[0]);y=max(a[1],b[1]);r=min(a[2],b[2]);d=min(a[3],b[3]);inter=max(0,r-x)*max(0,d-y)
    return inter/max(1,(a[2]-a[0])*(a[3]-a[1])+(b[2]-b[0])*(b[3]-b[1])-inter)
for record in annotations:
    if record['split']!=a.split:continue
    name=record.get('image',str(record['seconds'])+'.jpg');im=cv2.imread(str(work/'review'/name));im=cv2.resize(im,(1280,720));top=round(.52*720)
    crop=im[top:];result=model.predict(crop,imgsz=(288,960),rect=False,device='cpu',conf=.35,verbose=False)[0]
    detections=[]
    for b,s,c in zip(result.boxes.xyxy.cpu(),result.boxes.conf.cpu(),result.boxes.cls.cpu()):
        if int(c)!=3:continue
        box=b.tolist();box[1]+=top;box[3]+=top;detections.append(dict(box=box,score=float(s)))
        cv2.rectangle(im,(round(box[0]),round(box[1])),(round(box[2]),round(box[3])),(0,200,255),2)
        cv2.putText(im,f'pothole {float(s):.2f}',(round(box[0]),round(box[1])-5),cv2.FONT_HERSHEY_SIMPLEX,.45,(0,200,255),1)
    truth=[[(x)*2/3,y*2/3,(x+w)*2/3,(y+h)*2/3] for c,x,y,w,h in record['boxes'] if c==3];used=set();matches=[]
    for d in detections:
        score,index=max([(iou(d['box'],t),i) for i,t in enumerate(truth) if i not in used],default=(0,-1))
        matches.append(score)
        if score>=.5:tp+=1;used.add(index)
        else:fp+=1
    fn+=len(truth)-len(used)
    records.append(dict(image=name,seconds=record['seconds'],truth=truth,detections=detections,matched_iou=matches))
    cv2.imwrite(str(out/name),im)
report=dict(split=a.split,frames=len(records),tp=tp,fp=fp,fn=fn,confidence=.35,iou=.5,records=records)
(out/(a.split+'.json')).write_text(json.dumps(report,indent=2));print({k:v for k,v in report.items() if k!='records'},flush=True)
