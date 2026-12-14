"""Summarize actual native detections; never invent or move a detection box.

Track grouping is evaluation bookkeeping only. Screenshots are immutable native
outputs. A review can exclude a mistake/duplicate, never add a detection.
"""
import argparse, collections, hashlib, html, json, math
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

KINDS=['None','Speed limit','Give way','Priority','STOP','No overtaking','End of no overtaking',
       'Railway','Crossing ahead','Pedestrian crossing','End of speed limit','End of priority',
       'End of restrictions','Radar','Curve left','Curve right']

def center(b):return (b[0]+b[2]/2,b[1]+b[3]/2)
def stamp(ms):
    s=ms/1000;return f'{int(s//3600):02}:{int(s%3600//60):02}:{s%60:06.3f}'
def read(path):
    rows=[]
    for line in path.read_text(encoding='utf-8',errors='replace').splitlines():
        try:rows.append(json.loads(line))
        except json.JSONDecodeError:pass
    return sorted(rows,key=lambda x:(x['video'],x['time_ms']))
def group(rows):
    tracks=[];active=[];video=None
    for row in rows:
        if row['video']!=video:active=[];video=row['video']
        active=[t for t in active if row['time_ms']-t['last_ms']<=3500]
        used=set()
        for detection_index,s in enumerate(sorted(row['signs'],key=lambda x:-x['confidence'])):
            candidates=[];c=center(s['box'])
            for t in active:
                if t['id'] in used or t['kind']!=s['kind']:continue
                b=t['last_box'];p=center(b);distance=math.dist(c,p)
                ratio=max(s['box'][3]/max(b[3],1e-6),b[3]/max(s['box'][3],1e-6))
                # Nearby same-class signs remain independent if both are seen.
                gate=max(.055,min(.30,2.2*max(b[3],s['box'][3])))
                if distance<gate and ratio<4.2:
                    candidates.append((distance/gate+.15*abs(math.log(ratio)),t))
            if candidates:t=min(candidates,key=lambda x:x[0])[1]
            else:
                t=dict(id=f'{Path(video).stem}-{row["time_ms"]:09d}-{detection_index:02d}',
                       video=video,kind=s['kind'],first_ms=row['time_ms'],observations=[],last_box=s['box'])
                tracks.append(t);active.append(t)
            t['last_ms']=row['time_ms'];t['last_box']=s['box'];used.add(t['id'])
            confirmed=any(b['kind']==s['kind'] and b['value']==s['value'] for b in row['badges'])
            t['observations'].append(dict(time_ms=row['time_ms'],detection=s,screenshot=row['screenshot'],
                                         sha256=row['screenshot_sha256'],badge_visible=confirmed))
    for t in tracks:
        t['frames']=len({o['time_ms'] for o in t['observations']})
        t['values']=dict(collections.Counter(o['detection']['value'] for o in t['observations']))
        t['badge_visible']=any(o['badge_visible'] for o in t['observations'])
        # Select a clearly visible detection, not a manually specified location.
        t['best']=max(t['observations'],key=lambda o:o['detection']['confidence']*math.sqrt(o['detection']['box'][2]*o['detection']['box'][3]))
        t['eligible']=t['frames']>=2 and t['last_ms']-t['first_ms']>=120
        t['label']=KINDS[t['kind']]+(' '+str(t['best']['detection']['value']) if t['best']['detection']['value'] else '')
    return tracks

def report(folder,contacts=False):
    rows=read(folder/'detections.jsonl');tracks=group(rows)
    review=json.loads((folder/'review.json').read_text()) if (folder/'review.json').exists() else {}
    for t in tracks:t['review']=review.get(t['id'],'unreviewed')
    (folder/'events.json').write_text(json.dumps(tracks,indent=2),encoding='utf-8')
    eligible=tracks
    approved=[t for t in tracks if t['review']=='accepted']
    summary=dict(processed_frames=len(rows),frames_with_detections=sum(bool(r['signs']) for r in rows),
                 automatic_tracks=len(tracks),multiple_frame_tracks=sum(t['eligible'] for t in tracks),
                 reviewed_accepted_distinct_signs=len(approved),
                 reviewed_rejected=sum(t['review'] not in ('accepted','unreviewed') for t in tracks),
                 by_video=dict(collections.Counter(t['video'] for t in eligible)),
                 by_kind=dict(collections.Counter(KINDS[t['kind']] for t in eligible)))
    (folder/'summary.json').write_text(json.dumps(summary,indent=2),encoding='utf-8')
    cards=[];accepted_cards=[]
    for t in eligible:
        best=t['best'];path=folder/best['screenshot']
        if not path.exists():continue
        status=t['review'];url=html.escape(best['screenshot']);index=len(cards)+1
        card=f'<article id="{t["id"]}"><h3>{index}. {html.escape(t["label"])}</h3><p>{t["video"]} · {stamp(best["time_ms"])} · {t["frames"]} distinct frames · {status}</p><a href="{url}"><img loading="lazy" src="{url}"></a><p>Badge visible in sequence: {t["badge_visible"]}. <a href="{url[:-4]}-input.jpg">Unannotated detector input</a></p><details><summary>Evidence</summary><code>{html.escape(t["id"])}</code><p>Native screenshot SHA-256: {best["sha256"]}</p><p>Raw values in this track: {t["values"]}</p></details></article>'
        cards.append(card)
        if status=='accepted':accepted_cards.append(card)
    doc='''<!doctype html><meta charset="utf-8"><title>RoadView road sign evidence</title><style>body{background:#101820;color:#eef6fa;font:16px system-ui;max-width:1200px;margin:32px auto;padding:20px}article{background:#1b2a34;padding:18px;margin:20px 0;border-radius:12px}img{width:100%;height:auto}a{color:#33e5c4}code{overflow-wrap:anywhere}pre{white-space:pre-wrap}</style><h1>RoadView road sign evidence</h1><p>Chronological recorded-road tests using the actual Android sign detector. Highlights are generated from its current-frame output, never from expected labels or manually placed boxes. The screenshots are native QA-rendered detector frames, not captures of the complete application UI.</p><p>These are offline sampled-video results, not a claim about real-time CC4/phone speed. The sign-only harness tests recognition and confirmation; it does not validate intersection, railway or curve passage. Automatic tracks are candidates for review, not a measured precision/recall score.</p>'''
    header=doc+'<pre>'+html.escape(json.dumps(summary,indent=2))+'</pre>'
    (folder/'index.html').write_text(header+'<p><a href="accepted.html">Reviewed accepted signs</a></p>'+''.join(cards),encoding='utf-8')
    (folder/'accepted.html').write_text(header+'<p>One card per reviewed physical sign. An unchanged frame may also contain a different, incorrect detection; these are not erased. <a href="index.html">Inspect all candidates, mistakes and duplicates</a>.</p>'+''.join(accepted_cards),encoding='utf-8')
    if contacts:
        out=folder/'contact-sheets';out.mkdir(exist_ok=True)
        font=ImageFont.truetype('C:/Windows/Fonts/arial.ttf',15)
        for start in range(0,len(eligible),30):
            canvas=Image.new('RGB',(1500,6*190),'#17242b');draw=ImageDraw.Draw(canvas)
            for local,t in enumerate(eligible[start:start+30]):
                best=t['best'];source=folder/best['screenshot']
                if not source.exists():continue
                with Image.open(source) as im:
                    im=im.convert('RGB');w,h=im.size;b=best['detection']['box']
                    cx,cy=center(b);radius=max(b[2]*w,b[3]*h)*1.1
                    crop=im.crop((max(0,int(cx*w-radius)),max(0,int(cy*h-radius)),min(w,int(cx*w+radius)),min(h,int(cy*h+radius))))
                    crop.thumbnail((142,130));im.thumbnail((150,100))
                    x=(local%5)*300;y=(local//5)*190
                    canvas.paste(crop,(x,y+40));canvas.paste(im,(x+148,y+55))
                    draw.text((x+4,y),f'{start+local+1}: {t["label"]}',font=font,fill='white')
                    draw.text((x+4,y+19),f'{t["video"][:10]} {stamp(best["time_ms"])}',font=font,fill='#55edd0')
            canvas.save(out/f'review-{start//30+1:02}.jpg',quality=92)
    print(json.dumps(summary),flush=True)

if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('folder',type=Path);p.add_argument('--contacts',action='store_true');a=p.parse_args();report(a.folder,a.contacts)
