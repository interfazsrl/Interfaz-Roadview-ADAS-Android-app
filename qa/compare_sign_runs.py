"""Compare detector outputs without treating detection presence as accuracy."""
import argparse,json,collections
from pathlib import Path
def read(path):
    rows=[]
    for line in path.read_text(encoding='utf-8',errors='replace').splitlines():
        try:rows.append(json.loads(line))
        except json.JSONDecodeError:pass
    return rows
def summary(rows):
    return dict(rows=len(rows),images=len({r['id'] for r in rows}),
        first_scan_images_with_detection=len({r['id'] for r in rows if r['pass']==1 and r['signs']}),
        within_eight_scans_images_with_detection=len({r['id'] for r in rows if r['signs']}),
        detections_by_kind=dict(collections.Counter(s['kind'] for r in rows for s in r['signs'])))
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('baseline',type=Path);p.add_argument('candidate',type=Path);p.add_argument('output',type=Path);a=p.parse_args()
    b=read(a.baseline);c=read(a.candidate)
    bs={r['id'] for r in b if r['signs']};cs={r['id'] for r in c if r['signs']}
    result=dict(baseline=summary(b),candidate=summary(c),gained_image_ids=sorted(cs-bs),lost_image_ids=sorted(bs-cs),
                caveat='Presence of any detection is not accuracy. Repeated still-image inference is not real-time video recall.')
    a.output.write_text(json.dumps(result,indent=2));print(json.dumps(result,indent=2))
