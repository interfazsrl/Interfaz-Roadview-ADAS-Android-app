import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2')
import json,cv2,numpy as np
from pathlib import Path
root=Path(__file__).resolve().parents[1]
p=root/'build/windows/potholes/alternative'
cv2.setNumThreads(2)
net=cv2.dnn.readNetFromONNX(str(p/'best.onnx'))
results=[]
for path in sorted((root/'build/windows/qa/road-corrections').glob('potholes-*.jpg')):
    if 'contact' in path.name:continue
    bgr=cv2.imread(str(path));h,w=bgr.shape[:2];scale=640/max(w,h)
    resized=cv2.resize(bgr,(round(w*scale),round(h*scale)))
    canvas=np.full((640,640,3),114,np.uint8);y=(640-resized.shape[0])//2;x=(640-resized.shape[1])//2
    canvas[y:y+resized.shape[0],x:x+resized.shape[1]]=resized
    net.setInput(cv2.dnn.blobFromImage(canvas,1/255,swapRB=True))
    out=net.forward()[0].T
    boxes=[];scores=[];classes=[]
    for row in out:
        cls=int(row[4:].argmax());score=float(row[cls+4])
        if score<.25:continue
        cx,cy,bw,bh=row[:4];box=[float((cx-bw/2-x)/scale),float((cy-bh/2-y)/scale),float(bw/scale),float(bh/scale)]
        boxes.append(box);scores.append(score);classes.append(cls)
    indices=cv2.dnn.NMSBoxes(boxes,scores,.25,.45)
    found=[]
    for i in indices:
        box=boxes[i];found.append(dict(box=box,score=scores[i],label=classes[i]))
        x,y,bw,bh=map(round,box);cv2.rectangle(bgr,(x,y),(x+bw,y+bh),(0,255,255),2)
        cv2.putText(bgr,f'{classes[i]} {scores[i]:.2f}',(x,y-5),0,.7,(0,255,255),2)
    cv2.imwrite(str(p/path.name),bgr)
    results.append(dict(image=path.name,detections=found))
(p/'evaluation.json').write_text(json.dumps(results,indent=2))
print([(r['image'],[(d['label'],round(d['score'],2)) for d in r['detections']]) for r in results])
