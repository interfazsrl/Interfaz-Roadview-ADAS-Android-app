"""Load only the recorded public checkpoint with an explicit torch type allowlist."""
import hashlib, importlib, os
os.environ.update(OMP_NUM_THREADS='2', MKL_NUM_THREADS='2', YOLO_AUTOINSTALL='false')
import torch
torch.set_num_threads(2)

def load(path):
    expected='990eb25834ede9b146d71d88f02ebc79d5087b874811ad117d24db2478bb1e04'
    if hashlib.sha256(path.read_bytes()).hexdigest()!=expected:
        raise ValueError('Public base checkpoint hash mismatch')
    allowed=[]
    for name in torch.serialization.get_unsafe_globals_in_checkpoint(path):
        if not name.startswith(('torch.nn.modules.','ultralytics.nn.modules.','ultralytics.nn.tasks.')):
            raise ValueError(name)
        module,key=name.rsplit('.',1)
        allowed.append(getattr(importlib.import_module(module),key))
    from ultralytics import YOLO
    original=torch.load
    def safe(*args,**kwargs):
        kwargs['weights_only']=True
        return original(*args,**kwargs)
    with torch.serialization.safe_globals(allowed):
        torch.load=safe
        try:return YOLO(path)
        finally:torch.load=original

if __name__=='__main__':
    from pathlib import Path
    import json,sys
    model=load(Path(sys.argv[1]))
    print(json.dumps(model.names,indent=2))
    Path(sys.argv[1]).with_suffix('.names.json').write_text(json.dumps(model.names,indent=2))
