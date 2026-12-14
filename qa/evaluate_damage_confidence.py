"""Compare display-confidence thresholds on public validation images only."""
import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2',YOLO_AUTOINSTALL='false')
import torch,cv2,json,argparse
from pathlib import Path
from ultralytics import YOLO
p=argparse.ArgumentParser();p.add_argument('checkpoint');a=p.parse_args()
torch.set_num_threads(2);cv2.setNumThreads(2)
root=Path(__file__).resolve().parents[1];work=root/'build/windows/road-damage'
model=YOLO(a.checkpoint);images=sorted((work/'dataset/images/valid').glob('public-*'));rows=[]
for result in model.predict([str(i) for i in images],conf=.35,imgsz=640,device=0 if torch.cuda.is_available() else 'cpu',batch=4,verbose=False,stream=True):
    h,w=result.orig_shape;truth=[]
    for line in (work/'dataset/labels/valid'/(Path(result.path).stem+'.txt')).read_text().splitlines():
        c,x,y,bw,bh=map(float,line.split())
        if int(c)==3:truth.append([(x-bw/2)*w,(y-bh/2)*h,(x+bw/2)*w,(y+bh/2)*h])
    rows.append((truth,result.boxes.data.cpu().tolist()))
report=[]
for threshold in (.35,.5,.55,.6,.68):
    tp=fp=fn=0
    for truth,predictions in rows:
        used=set()
        for x,y,r,b,score,c in predictions:
            if int(c)!=3 or score<threshold:continue
            best=0;index=-1
            for j,t in enumerate(truth):
                if j in used:continue
                inter=max(0,min(r,t[2])-max(x,t[0]))*max(0,min(b,t[3])-max(y,t[1]))
                overlap=inter/max(1,(r-x)*(b-y)+(t[2]-t[0])*(t[3]-t[1])-inter)
                if overlap>best:best,index=overlap,j
            if best>=.5:tp+=1;used.add(index)
            else:fp+=1
        fn+=len(truth)-len(used)
    report.append(dict(threshold=threshold,tp=tp,fp=fp,fn=fn,precision=tp/max(1,tp+fp),recall=tp/max(1,tp+fn)))
out=work/'evaluation/display-threshold-valid.json';out.parent.mkdir(parents=True,exist_ok=True)
out.write_text(json.dumps(dict(images=len(images),input=640,iou=.5,thresholds=report),indent=2),encoding='utf-8')
print(report)
