"""Dense native-resolution footage scan using the public ONNX candidate."""
import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2')
from pathlib import Path
import cv2,numpy as np,json
root=Path(__file__).resolve().parents[1];p=root/'build/windows/potholes/alternative'
cv2.setNumThreads(2);net=cv2.dnn.readNetFromONNX(str(p/'best.onnx'))
cap=cv2.VideoCapture(str(root/'traffic-videos/valea-oltului.mp4'))
log=(p/'dense.jsonl').open('w');count=0
for ms in range(2848000,2940001,250):
    cap.set(cv2.CAP_PROP_POS_MSEC,ms);ok,bgr=cap.read()
    if not ok:break
    found=[]
    for tile,(x0,y0,x1,y1) in enumerate([(0,0,1920,1080),(300,520,1620,1080)]):
        patch=bgr[y0:y1,x0:x1];h,w=patch.shape[:2];scale=640/max(w,h)
        resized=cv2.resize(patch,(round(w*scale),round(h*scale)))
        canvas=np.full((640,640,3),114,np.uint8);y=(640-resized.shape[0])//2;x=(640-resized.shape[1])//2
        canvas[y:y+resized.shape[0],x:x+resized.shape[1]]=resized
        net.setInput(cv2.dnn.blobFromImage(canvas,1/255,swapRB=True));out=net.forward()[0].T
        boxes=[];scores=[];classes=[]
        for row in out:
            cls=int(row[4:].argmax());score=float(row[cls+4])
            if score<.25:continue
            cx,cy,bw,bh=row[:4]
            boxes.append([float((cx-bw/2-x)/scale+x0),float((cy-bh/2-y)/scale+y0),float(bw/scale),float(bh/scale)])
            scores.append(score);classes.append(cls)
        for i in cv2.dnn.NMSBoxes(boxes,scores,.25,.45):
            found.append(dict(box=boxes[i],score=scores[i],label=classes[i],tile=tile))
    log.write(json.dumps(dict(ms=ms,detections=found))+'\n');log.flush()
    holes=[d for d in found if d['label']==3]
    if holes:
        count+=len(holes)
        for d in holes:
            x,y,w,h=map(round,d['box']);cv2.rectangle(bgr,(x,y),(x+w,y+h),(0,255,255),2)
            cv2.putText(bgr,f"{d['score']:.2f}",(x,y-5),0,.7,(0,255,255),2)
        cv2.imwrite(str(p/f'dense-{ms}.jpg'),bgr)
    if ms%5000==0:print(ms,'pothole outputs',count,flush=True)
cap.release();log.close();print('Done',count,flush=True)
