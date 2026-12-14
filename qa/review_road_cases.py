"""Extract repeatable road examples; no annotations are synthesized here."""
import json
from pathlib import Path
import cv2

root = Path(__file__).resolve().parents[1]
out = root / 'build/windows/qa/road-corrections'
out.mkdir(parents=True, exist_ok=True)
cap = cv2.VideoCapture(str(root/'traffic-videos/valea-oltului.mp4'))
cases = {'billboards': [791,792,793,794,795],
         'potholes': list(range(2848,2941,8)),
         'end-passing': [1522,1523,1524,1600,1601,1602,1658,1659,1660,1718,1719,1720]}
manifest=[]
for name,times in cases.items():
    tiles=[]
    for seconds in times:
        cap.set(cv2.CAP_PROP_POS_MSEC, seconds*1000)
        ok,frame=cap.read()
        if not ok: raise RuntimeError(seconds)
        filename=f'{name}-{seconds}.jpg'
        cv2.imwrite(str(out/filename),frame)
        manifest.append({'case':name,'seconds':seconds,'image':filename})
        tile=cv2.resize(frame,(480,270))
        cv2.putText(tile,f'{seconds//60:02}:{seconds%60:02}',(8,24),cv2.FONT_HERSHEY_SIMPLEX,.7,(0,255,255),2)
        tiles.append(tile)
    import numpy as np
    while len(tiles)%3:tiles.append(np.zeros_like(tiles[0]))
    cv2.imwrite(str(out/(name+'-contact.jpg')),np.vstack([np.hstack(tiles[i:i+3]) for i in range(0,len(tiles),3)]))
(out/'inputs.json').write_text(json.dumps(manifest,indent=2))
cap.release()
print(out)
