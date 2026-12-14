"""Mine training patches. IDs are local to this fixed set of extracted frames."""
import csv, random, math
from PIL import Image, ImageDraw, ImageFont
from pathlib import Path
from collections import defaultdict
import sys
base=Path('training')
def iou(a,b):
    ax,ay,aw,ah=a[2:]
    bx,by,bw,bh=b[2:]
    area=max(0,min(ax+aw,bx+bw)-max(ax,bx))*max(0,min(ay+ah,by+bh)-max(ay,by))
    return area/max(1,aw*ah+bw*bh-area)
def cut(im,b,pad=0):
    x,y,w,h=b[2:]
    return im.crop((round(max(0,x-w*pad)),round(max(0,y-h*pad)),round(min(960,x+w*(1+pad))),round(min(540,y+h*(1+pad)))))
def collection(source):
    frames=defaultdict(lambda:[[],[]])
    with (base/(source+'.csv')).open() as f:
        for row in csv.reader(f):
            idx,net,label=map(int,row[:3])
            frames[idx][net].append((label,*map(float,row[3:])))
    return frames
def sheets(items,title,cols=10,rows=8):
    font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',13)
    for start in range(0,len(items),cols*rows):
        group=items[start:start+cols*rows]
        out=Image.new("RGB",(cols*100,math.ceil(len(group)/cols)*88),(8,16,18))
        draw=ImageDraw.Draw(out)
        for j,(source,idx,b,tag) in enumerate(group):
            with Image.open(base/'data'/source/f'{idx:05}.jpg') as im:
                crop=cut(im,b,.12)
                crop.thumbnail((98,68))
                sx=100*(j%cols);sy=88*(j//cols)
                out.paste(crop.resize((98,68)),(sx,sy))
                draw.text((sx+2,sy+68),str(start+j)+'  '+tag,fill='#eeeeee',font=font)
        out.save(base/f'{title}{start//(rows*cols)}.jpg',quality=90)
if __name__=='__main__':
    rng=random.Random(16)
    ambiguous=[];ride=[];big=[]
    for source in sys.argv[1:]:
        frames=collection(source)
        for idx,(small,teacher) in frames.items():
            for b in small:
                c,s,x,y,w,h=b
                if c in (2,5,7) and w>=20 and h>=15 and s>.19:
                    sim=max((iou(b,t) for t in teacher if t[0] in (2,5,7) and t[1]>.25),default=0)
                    if sim<.37:ambiguous.append((source,idx,b,f'{c} {s:.2f}'))
            bikes=[b for b in small+teacher if b[0] in (1,3) and b[1]>.17 and b[4]>13]
            if bikes:
                b=max(bikes,key=lambda b:b[1])
                c,s,x,y,w,h=b
                ride.append((source,idx,(c,s,x-.16*w,y-h,w*1.32,h*2.1),f'{source[0]}{idx} {c}'))
            for b in teacher:
                if b[0] in (5,7) and b[1]>.58 and b[4]>60:big.append((source,idx,b,f'{source[0]}{idx} {b[0]}'))
    rng.shuffle(ambiguous)
    ride.sort(key=lambda row:-row[2][1])
    print(len(ambiguous),'ambiguous',len(ride),'2W',len(big),'truck and bus')
    with (base/'review.csv').open('w') as out:
        writer=csv.writer(out)
        for j,(src,idx,b,tag) in enumerate(ambiguous):writer.writerow([j,src,idx,*b])
    sheets(ambiguous,'review')
    sheets(ride[:160],'riders')
    sheets(big[:80],'heavy')
