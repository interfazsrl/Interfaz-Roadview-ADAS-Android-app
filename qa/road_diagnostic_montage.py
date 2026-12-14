"""Review raw candidate outputs, without replacing them with manual detections."""
from pathlib import Path
import cv2,numpy as np
root=Path(__file__).resolve().parents[1]
p=root/'build/windows/potholes/alternative'
tiles=[]
for path in sorted(p.glob('dense-*.jpg')):
    im=cv2.imread(str(path));tile=cv2.resize(im,(480,270))
    cv2.putText(tile,path.stem,(8,20),0,.55,(0,255,255),1);tiles.append(tile)
while len(tiles)%3:tiles.append(np.zeros_like(tiles[0]))
cv2.imwrite(str(p/'review.jpg'),np.vstack([np.hstack(tiles[i:i+3]) for i in range(0,len(tiles),3)]))
p=root/'build/windows/qa/road-corrections'
# Reference-only crops isolate individual physical panels in the supplied
# montage/product photographs. These coordinates never enter the detector.
crops={'38744':[(175,70,290,430)],'38746':[(110,300,250,855),(300,485,460,1020),(545,540,725,1100),(770,600,950,1165),(1030,660,1225,1220)],
       '38747':[(500,400,820,1220)],'38748':[(470,300,900,1200)],
       '38749':[(95,60,350,770),(370,200,630,790),(665,275,870,780),(1060,245,1260,760)]}
for name,rects in crops.items():
    im=cv2.imread(str(p/(name+'-bollard.jpg')))
    for i,(x,y,xx,yy) in enumerate(rects):cv2.imwrite(str(p/f'{name}-panel-{i}.jpg'),im[y:yy,x:xx])
