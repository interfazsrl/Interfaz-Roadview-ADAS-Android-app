"""Score detection against reserved labels and save unedited model outputs."""
import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2',YOLO_AUTOINSTALL='false')
from pathlib import Path
import argparse,json,cv2,torch
from ultralytics import YOLO
torch.set_num_threads(2);cv2.setNumThreads(2)
root=Path(__file__).resolve().parents[1];p=root/'build/windows/road-damage'
parser=argparse.ArgumentParser();parser.add_argument('model');parser.add_argument('--name',default='candidate');parser.add_argument('--split',default='test');args=parser.parse_args()
model=YOLO(args.model);dest=p/'evaluation'/args.name;dest.mkdir(parents=True,exist_ok=True)
records=[];totals={2:dict(tp=0,fp=0,fn=0),3:dict(tp=0,fp=0,fn=0)}
def iou(a,b):
    x=max(a[0],b[0]);y=max(a[1],b[1]);r=min(a[2],b[2]);d=min(a[3],b[3]);inter=max(0,r-x)*max(0,d-y)
    return inter/max(1,(a[2]-a[0])*(a[3]-a[1])+(b[2]-b[0])*(b[3]-b[1])-inter)
for path in sorted((p/'dataset/images'/args.split).glob('*.jpg')):
    im=cv2.imread(str(path));h,w=im.shape[:2];truth=[]
    for line in (p/'dataset/labels'/args.split/(path.stem+'.txt')).read_text().splitlines():
        if not line.strip():continue
        c,x,y,bw,bh=map(float,line.split());truth.append(dict(label=int(c),box=[(x-bw/2)*w,(y-bh/2)*h,(x+bw/2)*w,(y+bh/2)*h]))
    road=path.stem.startswith(('road-','negative-'))
    result=model.predict(im,imgsz=(320,640) if road else 640,rect=False,device='cpu',conf=.35,verbose=False)[0]
    detections=[dict(label=int(c),score=float(s),box=b.tolist()) for b,s,c in zip(result.boxes.xyxy.cpu(),result.boxes.conf.cpu(),result.boxes.cls.cpu()) if int(c)>=2]
    used=set()
    for d in detections:
        choices=[(iou(d['box'],t['box']),i) for i,t in enumerate(truth) if i not in used and t['label']==d['label']]
        match,index=max(choices,default=(0,-1))
        if match>=.5:totals[d['label']]['tp']+=1;used.add(index)
        else:totals[d['label']]['fp']+=1
    for i,t in enumerate(truth):
        if i not in used and t['label'] in totals:totals[t['label']]['fn']+=1
    records.append(dict(image=path.name,road=road,truth=truth,detections=detections))
    if road:cv2.imwrite(str(dest/path.name),result.plot())
(dest/(args.split+'.json')).write_text(json.dumps(dict(model=str(Path(args.model).name),split=args.split,threshold=.35,totals=totals,frames=records),indent=2))
print(args.name,args.split,totals,flush=True)
