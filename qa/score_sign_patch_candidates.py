"""Score held-out patches equally; do not call this full-frame road accuracy."""
import argparse, json
from pathlib import Path
from sign_checkpoint import load
from ultralytics import YOLO


def iou(a,b):
    inter=max(0,min(a[2],b[2])-max(a[0],b[0]))*max(0,min(a[3],b[3])-max(a[1],b[1]))
    return inter/max(1e-8,(a[2]-a[0])*(a[3]-a[1])+(b[2]-b[0])*(b[3]-b[1])-inter)


def score(checkpoint,dataset,base=False):
    model=load(checkpoint) if base else YOLO(checkpoint)
    model.model.model[-1].end2end=False
    rows=[]
    images=sorted((dataset/'images/val').glob('*.jpg'))
    for path,result in zip(images,model.predict([str(p) for p in images],imgsz=320,batch=2,
                            conf=.55,iou=.4,device=0,verbose=False,stream=True)):
        expected=[]
        for line in (dataset/'labels/val'/path.with_suffix('.txt').name).read_text().splitlines():
            c,x,y,w,h=map(float,line.split());expected.append((int(c),[(x-w/2)*320,(y-h/2)*320,(x+w/2)*320,(y+h/2)*320]))
        detections=[dict(label=int(b.cls[0]),confidence=float(b.conf[0]),box=b.xyxy[0].tolist()) for b in result.boxes]
        matched=set();correct=wrong=missed=0
        for label,box in expected:
            candidates=[(iou(box,d['box']),i) for i,d in enumerate(detections) if i not in matched]
            overlap,index=max(candidates,default=(0,-1))
            if overlap<.5:missed+=1
            else:
                matched.add(index)
                if detections[index]['label']==label:correct+=1
                else:wrong+=1
        rows.append(dict(image=path.name,source='road' if path.name.startswith('road-') else 'catalog',
                         expected=len(expected),correct=correct,wrong_class=wrong,missed=missed,
                         unmatched_detections=len(detections)-len(matched),detections=detections))
    return dict(rows=rows,summary={group:{k:sum(r[k] for r in rows if group=='all' or r['source']==group)
                 for k in ('expected','correct','wrong_class','missed','unmatched_detections')}
                 for group in ('all','road','catalog')},
                 caveat='Fixed 320px reviewed patches, confidence 0.55 and IoU 0.5. Not road-wide accuracy or Android throughput.')


if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('checkpoint',type=Path);p.add_argument('dataset',type=Path)
    p.add_argument('output',type=Path);p.add_argument('--base',action='store_true');a=p.parse_args()
    result=score(a.checkpoint,a.dataset,a.base);a.output.write_text(json.dumps(result,indent=2));print(json.dumps(result['summary']))
