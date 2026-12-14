"""Private test fixtures, never packaged in the application."""
import sys,cv2,numpy as np
from pathlib import Path
root=Path(__file__).resolve().parents[1];sys.path.insert(0,str(root/'training'))
from prepare import collection,iou
out=root/'build/windows/qa/road-corrections'
cap=cv2.VideoCapture(str(root/'traffic-videos/valea-oltului.mp4'));fps=cap.get(cv2.CAP_PROP_FPS)
cap.set(cv2.CAP_PROP_POS_MSEC,2555000)
writer=cv2.VideoWriter(str(out/'speed-fixture.mp4'),cv2.VideoWriter_fourcc(*'mp4v'),30,(640,360))
assert writer.isOpened()
for i in range(round(60*fps)):
    ok,frame=cap.read()
    if not ok:break
    if i%2==0:writer.write(cv2.resize(frame,(640,360)))
writer.release();cap.release()
tiles=[];count=0
for source in ['bucharest','valea-oltului']:
    for idx,(small,teacher) in collection(source).items():
        boxes=[b for b in teacher if b[0]==0 and b[1]>.8 and b[4]>=20 and b[5]>=40 and any(a[0]==0 and a[1]>.5 and iou(a,b)>.6 for a in small)]
        if not boxes:continue
        im=cv2.imread(str(root/'training/data'/source/f'{idx:05}.jpg'))
        if im is None:continue
        for b in boxes[:1]:
            x,y,w,h=map(round,b[2:]);patch=im[max(0,y):y+h,max(0,x):x+w]
            if patch.size==0:continue
            cv2.imwrite(str(out/f'person-{count:03}.jpg'),patch)
            tile=cv2.resize(patch,(80,120));cv2.putText(tile,str(count),(4,15),0,.45,(0,255,255),1);tiles.append(tile);count+=1
        if count>=48:break
    if count>=48:break
while len(tiles)%12:tiles.append(np.zeros_like(tiles[0]))
cv2.imwrite(str(out/'people-review.jpg'),np.vstack([np.hstack(tiles[i:i+12]) for i in range(0,len(tiles),12)]))
print('Pedestrian review crops',count)
