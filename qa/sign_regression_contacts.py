"""Visual review of measured model outputs, with no ground-truth boxes supplied."""
import argparse,json,collections
from pathlib import Path
from PIL import Image,ImageDraw,ImageFont
from compare_sign_runs import read
p=argparse.ArgumentParser();p.add_argument('images',type=Path);p.add_argument('baseline',type=Path);p.add_argument('candidate',type=Path);p.add_argument('output',type=Path);a=p.parse_args();a.output.mkdir(exist_ok=True,parents=True)
def index(path):
    out=collections.defaultdict(list)
    for r in read(path):
        for s in r['signs']:
            if not any(x['kind']==s['kind'] and x['value']==s['value'] and sum(abs(v-w) for v,w in zip(x['box'],s['box']))<.03 for x in out[r['id']]):out[r['id']].append(s)
    return out
b=index(a.baseline);c=index(a.candidate)
font=ImageFont.truetype('C:/Windows/Fonts/arial.ttf',14)
for start in range(1,63,18):
    page=Image.new('RGB',(1400,6*190),'#17242b');d=ImageDraw.Draw(page)
    for j in range(18):
        n=start+j
        if n>62:break
        x=j%3*466;y=j//3*190
        d.text((x+3,y),f'Image {n}: BASE / TRAINED',fill='white',font=font)
        with Image.open(a.images/f'image-{n:03}.jpg') as original:
            im=original.convert('RGB');w,h=im.size
            for col,data in enumerate((b[n],c[n])):
                for k,s in enumerate(sorted(data,key=lambda x:-x['confidence'])[:2]):
                    bx,by,bw,bh=s['box'];cx=(bx+bw/2)*w;cy=(by+bh/2)*h;rr=max(bw*w,bh*h)*.8
                    crop=im.crop((max(0,int(cx-rr)),max(0,int(cy-rr)),min(w,int(cx+rr)),min(h,int(cy+rr))))
                    crop.thumbnail((108,112));page.paste(crop,(x+col*233+k*112,y+55))
                    d.text((x+col*233+k*112,y+22),f'{s["label"]} / {s["value"]}',font=font,fill='#50efd0')
                    d.text((x+col*233+k*112,y+38),f'{s["confidence"]:.2f}',font=font,fill='#50efd0')
                if not data:d.text((x+col*233+10,y+65),'NO DETECTION',font=font,fill='#ff9488')
    page.save(a.output/f'compare-{start:02}.jpg',quality=92)
