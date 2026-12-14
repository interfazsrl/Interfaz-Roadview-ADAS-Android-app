import json, cv2, numpy as np
from pathlib import Path
p=Path(__file__).resolve().parents[1]/'build/windows/qa/road-corrections'
tiles=[];data=[];i=0
for row in (p/'billboards-baseline.tsv').read_text().splitlines():
    cols=row.split('\t')
    if cols[0]=='IMAGE':
        name=Path(cols[1]).name;image=cv2.imread(str(p/name))
    elif cols[0]=='BOX' and int(cols[1])==7:
        x,y,w,h=map(float,cols[-4:]);crop=image[int(y):int(y+h),int(x):int(x+w)]
        tile=cv2.resize(crop,(240,150))
        cv2.putText(tile,f'{i} {name}',(3,15),0,.4,(0,255,255),1)
        tiles.append(tile);data.append(dict(id=i,image=name,box=[x,y,w,h],score=float(cols[2])));i+=1
(p/'truck-crops.json').write_text(json.dumps(data,indent=2))
while len(tiles)%3:tiles.append(np.zeros_like(tiles[0]))
cv2.imwrite(str(p/'truck-crops.jpg'),np.vstack([np.hstack(tiles[i:i+3]) for i in range(0,len(tiles),3)]))
