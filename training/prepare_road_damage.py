"""Prepare attributed public potholes and private, reviewed road-frame labels.

No dataset code is executed. Keep footage and annotations under build/.
Train/validation/test road windows are disjoint, with buffer intervals.
"""
from pathlib import Path
import hashlib, json, zipfile, shutil
from collections import defaultdict
import requests, cv2

ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'build/windows/road-damage'
REV='e1f14d0eb790c1a5d6d2c9e7accee79e17509bd1'
BASE=f'https://huggingface.co/datasets/manot/pothole-segmentation2/resolve/{REV}/'

def prepare_public():
    raw=OUT/'public';raw.mkdir(parents=True,exist_ok=True)
    provenance=[]
    for split in ('train','valid','test'):
        z=raw/(split+'.zip')
        if not z.exists():
            r=requests.get(BASE+'data/'+z.name,timeout=90);r.raise_for_status();z.write_bytes(r.content)
        provenance.append(dict(file=z.name,sha256=hashlib.sha256(z.read_bytes()).hexdigest(),source=BASE+'data/'+z.name))
        folder=raw/split;folder.mkdir(exist_ok=True)
        with zipfile.ZipFile(z) as archive:
            for entry in archive.infolist():
                dest=(folder/entry.filename).resolve()
                if not dest.is_relative_to(folder.resolve()):raise ValueError('Invalid archive path')
            archive.extractall(folder)
        coco=next(folder.rglob('_annotations.coco.json'))
        data=json.loads(coco.read_text());ann=defaultdict(list)
        for a in data['annotations']:ann[a['image_id']].append(a)
        for item in data['images']:
            stem='public-'+Path(item['file_name']).stem
            image=OUT/'dataset/images'/split/(stem+'.jpg');label=OUT/'dataset/labels'/split/(stem+'.txt')
            image.parent.mkdir(parents=True,exist_ok=True);label.parent.mkdir(parents=True,exist_ok=True)
            im=cv2.imread(str(coco.parent/item['file_name']))
            if im is None:raise ValueError(item['file_name'])
            h,w=im.shape[:2];cv2.imwrite(str(image),im)
            lines=[]
            for a in ann[item['id']]:
                x,y,bw,bh=a['bbox']
                if bw>0 and bh>0:lines.append(f'3 {(x+bw/2)/w:.7f} {(y+bh/2)/h:.7f} {bw/w:.7f} {bh/h:.7f}')
            label.write_text('\n'.join(lines)+'\n')
        print(split,len(data['images']),flush=True)
    (raw/'provenance.json').write_text(json.dumps(dict(author='Gurgen Hovsepyan',license='CC BY 4.0',revision=REV,files=provenance),indent=2))
    (OUT/'dataset/data.yaml').write_text('path: '+str((OUT/'dataset').resolve()).replace('\\','/')+'\ntrain: images/train\nval: images/valid\ntest: images/test\nnames: [longitudinal_crack, transverse_crack, degraded_surface, pothole]\n')

def prepare_private():
    annotations=json.loads((OUT/'reviewed-annotations.json').read_text())
    for record in annotations:
        sec=record['seconds'];split=record['split'];source=record.get('image',f'{sec}.jpg')
        image=cv2.imread(str(OUT/'review'/source))
        if image is None:raise ValueError(source)
        for variant,(x0,y0,x1,y1) in enumerate([(0,520,1920,1080),(160,560,1760,1080)]):
            patch=image[y0:y1,x0:x1];hh,ww=patch.shape[:2]
            prefix='negative' if record.get('negative') else 'road'
            stem=f'{prefix}-{sec}-{variant}'
            cv2.imwrite(str(OUT/'dataset/images'/split/(stem+'.jpg')),patch)
            labels=[]
            for c,x,y,bw,bh in record['boxes']:
                a,b=max(x,x0),max(y,y0);d,e=min(x+bw,x1),min(y+bh,y1)
                if d-a>4 and e-b>4:labels.append(f'{c} {((a+d)/2-x0)/ww:.7f} {((b+e)/2-y0)/hh:.7f} {(d-a)/ww:.7f} {(e-b)/hh:.7f}')
            (OUT/'dataset/labels'/split/(stem+'.txt')).write_text('\n'.join(labels)+'\n')
    train=[]
    for p in sorted((OUT/'dataset/images/train').glob('*.jpg')):
        repeats=6 if p.name.startswith('road-') else (4 if p.name.startswith('negative-') else 1)
        train.extend([str(p.resolve()).replace('\\','/')]*repeats)
    (OUT/'dataset/train-balanced.txt').write_text('\n'.join(train)+'\n',newline='\n')
    original=(OUT/'dataset/data.yaml').read_text()
    (OUT/'dataset/balanced.yaml').write_text(original.replace('train: images/train','train: train-balanced.txt'))
    print('Balanced training entries',len(train),'reviewed private frames',len(annotations),flush=True)

if __name__=='__main__':
    import sys
    if '--private' in sys.argv:prepare_private()
    else:prepare_public()
