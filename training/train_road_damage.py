"""Fine-tune a small, attributed road-damage model; reserve temporal holdouts."""
import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2',YOLO_AUTOINSTALL='false')
from pathlib import Path
import torch, json, hashlib, requests
from safetensors.torch import load_file
from ultralytics import YOLO
from ultralytics.nn.tasks import DetectionModel

if __name__=='__main__':
    torch.set_num_threads(2)
    root=Path(__file__).resolve().parents[1];out=root/'build/windows/road-damage'
    out.mkdir(parents=True,exist_ok=True)
    base=root/'build/windows/potholes/model.safetensors';base.parent.mkdir(parents=True,exist_ok=True)
    expected='e256a706e193e0f4fa1cf01f92326bb0fcfb0ff1819a6d1de8f12e721dfd3a3b'
    if not base.exists():
        response=requests.get('https://huggingface.co/dronefreak/rdd2022-yolov8n/resolve/8f55222cb7a3e4a9945f6f7543d0583032c60a43/model.safetensors',timeout=90)
        response.raise_for_status()
        if hashlib.sha256(response.content).hexdigest()!=expected:raise ValueError('Base checkpoint hash mismatch')
        base.write_bytes(response.content)
    if hashlib.sha256(base.read_bytes()).hexdigest()!=expected:raise ValueError('Base checkpoint hash mismatch')
    model=YOLO('yolov8n.yaml')
    model.model=DetectionModel('yolov8n.yaml',nc=4,verbose=False)
    model.model.load_state_dict(load_file(str(base)),strict=True)
    model.model.names={0:'longitudinal_crack',1:'transverse_crack',2:'degraded_surface',3:'pothole'}
    model.model.args={'imgsz':640,'task':'detect','model':'yolov8n.yaml'}
    model.save(str(out/'initial.pt'))
    # train() only transfers an existing network for a checkpoint-backed YOLO
    # object. Reload our locally created checkpoint instead of a YAML instance.
    model=YOLO(str(out/'initial.pt'))
    device=0 if torch.cuda.is_available() else 'cpu'
    print('Training device',device,flush=True)
    model.train(data=str(out/'dataset/data.yaml'),epochs=30,patience=10,imgsz=640,batch=4,
        device=device,workers=0,project=str(out/'runs'),name='adapted',exist_ok=True,
        optimizer='AdamW',lr0=.0006,lrf=.08,freeze=10,amp=False,cache=False,
        mosaic=.35,close_mosaic=8,mixup=0,scale=.35,translate=.1,degrees=4,
        fliplr=.5,flipud=0,hsv_h=.01,hsv_s=.3,hsv_v=.25,seed=141226,
        plots=False,save=True,save_period=5,verbose=False)
