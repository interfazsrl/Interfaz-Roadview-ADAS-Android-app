"""Compose audited class-row updates from compatible local training checkpoints.

No inference ensemble: the exported network has the same architecture and cost.
Each composed candidate still requires native regression evaluation.
"""
import argparse,hashlib,json,re
from pathlib import Path
from sign_checkpoint import load
import torch
from ultralytics import YOLO

p=argparse.ArgumentParser();p.add_argument('anchor',type=Path);p.add_argument('donor',type=Path)
p.add_argument('base',type=Path);p.add_argument('output',type=Path)
p.add_argument('--rows',default='160,161');p.add_argument('--fraction',type=float,default=1.)
a=p.parse_args();rows=[int(x) for x in a.rows.split(',')]
if not 0<=a.fraction<=1:raise ValueError('Invalid interpolation fraction')
anchor=YOLO(a.anchor).model.float();donor=YOLO(a.donor).model.float();base=load(a.base).model.float()
pattern=re.compile(r'^model\.23\.(?:one2one_)?cv3\.[012]\.2\.(?:weight|bias)$')
state=anchor.state_dict();source=donor.state_dict();original=base.state_dict();changed=[]
with torch.no_grad():
    for key,dest in state.items():
        if pattern.match(key):
            if source[key].shape!=dest.shape:raise ValueError('Class shape mismatch')
            dest[rows]=dest[rows]*(1-a.fraction)+source[key][rows]*a.fraction
            changed.append(key)
    # The anchor's new rejection class is also allowed. Every other original
    # row and every backbone/localization/batch-normalization tensor is exact.
    for key,src in original.items():
        dest=state[key]
        if pattern.match(key):
            keep=[i for i in range(len(base.names)) if i not in rows]
            if not torch.equal(src[keep],dest[keep]):raise ValueError('Unexpected original class change: '+key)
        elif not torch.equal(src,dest):raise ValueError('Unexpected backbone/localization change: '+key)
torch.save(dict(model=anchor.cpu(),train_args={'task':'detect'},version='8.4.234',license='AGPL-3.0'),a.output)
audit=dict(anchor_sha256=hashlib.sha256(a.anchor.read_bytes()).hexdigest(),
           donor_sha256=hashlib.sha256(a.donor.read_bytes()).hexdigest(),
           copied_rows=rows,fraction=a.fraction,changed_tensors=changed,
           original_nonselected_parameters='Exact match',output_sha256=hashlib.sha256(a.output.read_bytes()).hexdigest())
a.output.with_suffix('.audit.json').write_text(json.dumps(audit,indent=2));print(json.dumps(audit))
