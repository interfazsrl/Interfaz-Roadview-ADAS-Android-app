"""Build supervised correction patches from a separately reviewed manifest.

No review is inferred from model confidence. Evidence images remain untouched.
Frames used here become development data, never independent road-test evidence.
"""
import argparse, hashlib, json, random, shutil
from pathlib import Path
import cv2
import numpy as np
import yaml


def build(evidence, reviews, catalog, output, context=1.08):
    rng = random.Random(4615)
    events = {e['id']: e for e in json.loads((evidence/'events.json').read_text())}
    review = json.loads(reviews.read_text())
    names = yaml.safe_load((catalog/'dataset.yaml').read_text())['names']
    names[175] = 'Minimum distance between vehicles'
    records = []
    for split in ('train', 'val'):
        for kind in ('images', 'labels'):
            (output/kind/split).mkdir(parents=True, exist_ok=True)
            for f in (catalog/kind/split).glob('*'):
                if f.is_file() and f.suffix in ('.jpg', '.txt'):
                    shutil.copyfile(f, output/kind/split/f.name)
    for entry in review['items']:
        event = events[entry['event_id']]
        best = event['best']
        source = evidence / best['screenshot'].replace('.png', '-input.jpg')
        im = cv2.imread(str(source))
        if im is None:
            raise ValueError(f'Cannot read {source}')
        ih, iw = im.shape[:2]
        x, y, w, h = best['detection']['box']
        # A reviewed single-object patch, not a purported fully annotated frame.
        if context>1.08:
            side=max(w*iw,h*ih)*context;cx=(x+w/2)*iw;cy=(y+h/2)*ih
            x0=max(0,int(cx-side/2));y0=max(0,int(cy-side/2))
            x1=min(iw,int(cx+side/2)+1);y1=min(ih,int(cy+side/2)+1)
        else:
            x0 = max(0, int((x-.04*w)*iw)); y0 = max(0, int((y-.04*h)*ih))
            x1 = min(iw, int((x+1.04*w)*iw)+1); y1 = min(ih, int((y+1.04*h)*ih)+1)
        if min(w*iw, h*ih) < 10:
            continue
        patch = im[y0:y1, x0:x1]
        ph, pw = patch.shape[:2]
        split = entry['split']
        copies = 6 if split == 'train' else 1
        for n in range(copies):
            bg = rng.randrange(75, 170)
            canvas = np.full((320, 320, 3), bg, dtype=np.uint8)
            edge = (72 if split == 'val' else [24, 40, 64, 88, 112, 144][n])
            if context>1.08:edge=(72 if split=='val' else [24,40,56,72,88,112][n])*context
            scale = edge / max(ph, pw)
            nw, nh = max(5, round(pw*scale)), max(5, round(ph*scale))
            px, py = rng.randrange(10, 310-nw), rng.randrange(10, 310-nh)
            resized = cv2.resize(patch, (nw, nh), interpolation=cv2.INTER_LINEAR)
            canvas[py:py+nh, px:px+nw] = resized
            label = entry['label']
            text = ''
            if label >= 0:
                cx = (x+w/2)*iw-x0; cy = (y+h/2)*ih-y0
                text = f'{label} {(px+cx*nw/pw)/320:.7f} {(py+cy*nh/ph)/320:.7f} {w*iw*nw/pw/320:.7f} {h*ih*nh/ph/320:.7f}\n'
            name = f'road-{entry["event_id"]}-{n}'
            cv2.imwrite(str(output/'images'/split/(name+'.jpg')), canvas)
            (output/'labels'/split/(name+'.txt')).write_text(text)
        records.append(dict(**entry, source=str(source.resolve()),
                            source_sha256=hashlib.sha256(source.read_bytes()).hexdigest(),
                            original_box=best['detection']['box'], copies=copies))
    train_sources = {r['source_sha256'] for r in records if r['split']=='train'}
    val_sources = {r['source_sha256'] for r in records if r['split']=='val'}
    if train_sources & val_sources:
        raise ValueError('A source frame crosses the train/validation split')
    dataset = dict(path=str(output.resolve()), train='images/train', val='images/val', names=names)
    (output/'dataset.yaml').write_text(yaml.safe_dump(dataset, sort_keys=False))
    protocol = dict(seed=4615, items=records, context=context, training='Reviewed object patches plus catalog references',
                    validation='Different road events and catalog identities; patch validation is not full-frame recall',
                    road_split=review['split_policy'], exact_frame_overlap=0,
                    inference_evidence='Unchanged; annotations are supplied only to training and scoring')
    (output/'provenance.json').write_text(json.dumps(protocol, indent=2))
    print(json.dumps(dict(road_train=sum(r['split']=='train' for r in records),
                          road_val=sum(r['split']=='val' for r in records),
                          train_images=len(list((output/'images/train').glob('*.jpg'))),
                          val_images=len(list((output/'images/val').glob('*.jpg'))))))


if __name__ == '__main__':
    p=argparse.ArgumentParser();p.add_argument('evidence',type=Path);p.add_argument('reviews',type=Path)
    p.add_argument('catalog',type=Path);p.add_argument('output',type=Path)
    p.add_argument('--context',type=float,default=1.08);a=p.parse_args()
    if not 1.08<=a.context<=2.5:raise ValueError('Context must be between 1.08 and 2.5')
    build(a.evidence,a.reviews,a.catalog,a.output,a.context)
