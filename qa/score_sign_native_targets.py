"""Score reviewed targets against real native output; never supply labels to inference.

Targets are selected examples, not exhaustive frame annotations. Unmatched
detections therefore remain unscored and must not be reported as false positives.
"""
import argparse,json
from collections import defaultdict
from pathlib import Path
from compare_sign_runs import read


def kind(label):
    speeds={55:10,56:20,57:25,58:30,59:40,60:50,61:60,62:70,63:80,64:90,65:100,66:110,67:120,172:5,173:35,174:130}
    if label in speeds:return (1,speeds[label])
    return ({34:2,23:3,36:3,35:4,53:5,71:6,28:7,15:8,108:9,70:10,37:11,69:12,171:13,161:14,160:15}.get(label,0),0)


def iou(a,b):
    area=max(0,min(a[0]+a[2],b[0]+b[2])-max(a[0],b[0]))*max(0,min(a[1]+a[3],b[1]+b[3])-max(a[1],b[1]))
    return area/max(1e-8,a[2]*a[3]+b[2]*b[3]-area)


def score(targets,rows):
    by_id=defaultdict(list)
    for row in rows:by_id[row['id']].append(row)
    results=[]
    for target in targets:
        scans=by_id[target['id']]
        if not scans:raise ValueError(f'Missing inference for {target["id"]}')
        expected=kind(target['label']);correct=[];wrong=[]
        for row in scans:
            hits=[s for s in row['signs'] if iou(s['box'],target['box'])>=.3]
            for s in hits:
                # End-speed target values are not provided in this patch set.
                matches=s['kind']==expected[0] and (expected[0]!=1 or s['value']==expected[1])
                (correct if matches else wrong).append(dict(scan=row['pass'],sign=s))
        if expected[0]==0:state='correctly_ignored' if not wrong else 'false_display_class'
        else:state='correct' if correct else ('wrong_class' if wrong else 'missed')
        results.append(dict(**target,state=state,correct_scans=len({x['scan'] for x in correct}),wrong_scans=len({x['scan'] for x in wrong}),correct=correct,wrong=wrong))
    summary={k:sum(r['state']==k for r in results) for k in ('correct','missed','wrong_class','correctly_ignored','false_display_class')}
    summary['targets']=len(results)
    summary['targets_with_any_wrong_scan']=sum(r['wrong_scans']>0 for r in results)
    summary['positive_targets']=sum(kind(r['label'])[0]!=0 for r in results)
    summary['negative_targets']=len(results)-summary['positive_targets']
    summary['first_scan_correct_targets']=sum(any(x['scan']==1 for x in r['correct']) for r in results)
    summary['first_scan_wrong_targets']=sum(any(x['scan']==1 for x in r['wrong']) for r in results)
    return dict(summary=summary,targets=results,caveat='Reviewed targets in unaltered full frames. Eight still-image scans, not live-video recall. Selected targets are not an exhaustive annotation of every sign in each frame.')


if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('targets',type=Path);p.add_argument('detections',type=Path);p.add_argument('output',type=Path);a=p.parse_args()
    result=score(json.loads(a.targets.read_text()),read(a.detections));a.output.write_text(json.dumps(result,indent=2));print(json.dumps(result['summary']))
