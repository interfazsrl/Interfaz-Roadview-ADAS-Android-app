"""Conservative weight interpolation; a candidate still needs road evaluation."""
import argparse,copy,os
from pathlib import Path
from sign_checkpoint import load
import torch
from ultralytics import YOLO
p=argparse.ArgumentParser();p.add_argument('base',type=Path);p.add_argument('trained',type=Path);p.add_argument('output',type=Path);p.add_argument('--fraction',type=float,default=.25);a=p.parse_args()
base=load(a.base).model.float();candidate=YOLO(a.trained).model.float()
old=base.state_dict();new=candidate.state_dict();alpha=a.fraction
assert 0<=alpha<=1
with torch.no_grad():
    for key,dest in new.items():
        src=old.get(key)
        if src is None:continue
        if src.shape==dest.shape:
            if dest.is_floating_point():dest.mul_(alpha).add_(src,alpha=1-alpha)
            else:dest.copy_(src)
        elif src.ndim==dest.ndim and src.shape[1:]==dest.shape[1:] and src.shape[0]==171 and dest.shape[0]==175:
            dest[:171].mul_(alpha).add_(src,alpha=1-alpha)
temporary=a.output.with_suffix('.partial')
with temporary.open('wb') as stream:
    torch.save(dict(model=candidate.cpu(),train_args={'task':'detect'},version='8.4.234',license='AGPL-3.0',
                    blend_fraction=alpha),stream);stream.flush();os.fsync(stream.fileno())
os.replace(temporary,a.output);print('Saved interpolated candidate',a.output)
