"""Candidate-only classifier correction; no new localization weights."""
import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2',YOLO_AUTOINSTALL='false')
import re,torch,json,hashlib
from pathlib import Path
from ultralytics import YOLO
torch.set_num_threads(2)
p=Path(__file__).resolve().parents[1]/'build/windows/sign-training'
base=YOLO(p/'selected/candidate.pt')
donor=YOLO(p/'road-corrections/candidate-validated.pt')
state=base.model.state_dict();source=donor.model.state_dict();changed=[]
with torch.no_grad():
    for key,dest in state.items():
        if re.match(r'^model\.23\.(?:one2one_)?cv3\.[012]\.2\.(?:weight|bias)$',key):
            dest[71]=source[key][71];changed.append(key)
out=p/'end-passing';out.mkdir(exist_ok=True)
base.save(str(out/'candidate.pt'))
(out/'audit.json').write_text(json.dumps({'updated_rows':[71],'changed_tensors':changed,'other_parameters':'Unchanged from selected 0.4.6 model'},indent=2))
print(base.export(format='ncnn',imgsz=320,quantize=16,device='cpu',batch=1,end2end=False,nms=False,verbose=False))
