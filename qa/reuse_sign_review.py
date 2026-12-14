"""Reuse a visual review only for an identical input and matching prediction.

This never changes detections or screenshots. New/unmatched objects remain
unreviewed. At most one new track can inherit each reviewed physical sign.
"""
import argparse,hashlib,json
from collections import defaultdict
from pathlib import Path
from score_sign_native_targets import iou

p=argparse.ArgumentParser();p.add_argument('reviewed',type=Path);p.add_argument('candidate',type=Path)
a=p.parse_args()
old=json.loads((a.reviewed/'events.json').read_text())
new=json.loads((a.candidate/'events.json').read_text())
refs=defaultdict(list)
for event in old:
    if event['review']!='accepted':continue
    for obs in event['observations']:
        refs[(event['video'],obs['time_ms'])].append((event,obs))
cache={}
def input_hash(folder,obs):
    path=folder/(obs['screenshot'][:-4]+'-input.jpg')
    if path not in cache:cache[path]=hashlib.sha256(path.read_bytes()).hexdigest()
    return cache[path]
matches={}
for event in new:
    counts=defaultdict(int)
    for obs in event['observations']:
        for original,ref in refs[(event['video'],obs['time_ms'])]:
            x=obs['detection'];y=ref['detection']
            if x['kind']!=y['kind'] or x['value']!=y['value'] or iou(x['box'],y['box'])<.5:continue
            if input_hash(a.candidate,obs)!=input_hash(a.reviewed,ref):continue
            counts[original['id']]+=1
    if counts:matches[event['id']]=dict(counts)
# Ambiguous tracks are left for visual review. Inherit each physical identity once.
reverse=defaultdict(list)
for event,choices in matches.items():
    if len(choices)==1:
        source,count=next(iter(choices.items()));reverse[source].append((count,event))
review={};audit=[]
for source,choices in reverse.items():
    for i,(count,event) in enumerate(sorted(choices,reverse=True)):
        review[event]='accepted' if i==0 else 'duplicate of reviewed physical sign'
        audit.append(dict(event=event,source_event=source,matching_observations=count,
                          exact_input_sha256_match=True,status=review[event]))
target=a.candidate/'review.json'
existing=json.loads(target.read_text()) if target.exists() else {}
for event,status in review.items():existing.setdefault(event,status)
target.write_text(json.dumps(existing,indent=2))
(a.candidate/'review-transfer.json').write_text(json.dumps(audit,indent=2))
print(json.dumps(dict(inherited_accepted=sum(v=='accepted' for v in review.values()),
                     inherited_duplicate=sum(v!='accepted' for v in review.values()),
                     remaining=len(new)-len(existing))))
