"""Keep reviewed class-head updates in the original network architecture.

This is a candidate construction step, not an automatic promotion decision.
All original parameters outside the selected output rows must remain exact.
"""
import argparse, hashlib, json, re
from pathlib import Path
import torch
from ultralytics import YOLO
from sign_checkpoint import load

p=argparse.ArgumentParser()
p.add_argument('base',type=Path);p.add_argument('trained',type=Path)
p.add_argument('output',type=Path);p.add_argument('--classes',default='160,161')
a=p.parse_args();rows=[int(x) for x in a.classes.split(',')]
base=load(a.base).model.float();donor=YOLO(a.trained).model.float()
pattern=re.compile(r'^model\.23\.(?:one2one_)?cv3\.[012]\.2\.(?:weight|bias)$')
state=base.state_dict();source=donor.state_dict();changed=[]
with torch.no_grad():
    for key,dest in state.items():
        if pattern.match(key):
            unchanged=dest.clone()
            dest[rows]=source[key][rows]
            keep=[i for i in range(len(base.names)) if i not in rows]
            assert torch.equal(dest[keep],unchanged[keep]),key
            changed.append(key)
if len(changed)!=12:raise ValueError('Unexpected classifier architecture')
a.output.parent.mkdir(exist_ok=True,parents=True)
torch.save(dict(model=base.cpu(),train_args={'task':'detect'},version='8.4.234',license='AGPL-3.0'),a.output)
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
audit=dict(base_sha256=sha(a.base),trained_sha256=sha(a.trained),
           output_sha256=sha(a.output),classes=len(base.names),updated_rows=rows,
           changed_tensors=changed,nonselected_parameters='Exact original tensors',
           note='No newly added class channels and no inference ensemble. Native regression evaluation is still required.')
a.output.with_suffix('.audit.json').write_text(json.dumps(audit,indent=2))
print(json.dumps(audit))
