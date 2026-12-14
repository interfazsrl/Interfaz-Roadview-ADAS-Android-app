"""Fine detail adaptation after the road-scale stage, with fixed holdouts."""
import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2',YOLO_AUTOINSTALL='false')
from pathlib import Path
import torch
from ultralytics import YOLO
if __name__=='__main__':
    torch.set_num_threads(2)
    root=Path(__file__).resolve().parents[1];out=root/'build/windows/road-damage'
    model=YOLO(out/'runs/road-refined/weights/best.pt')
    model.train(data=str(out/'dataset/balanced.yaml'),epochs=12,patience=6,imgsz=960,batch=2,
        device=0 if torch.cuda.is_available() else 'cpu',workers=0,project=str(out/'runs'),name='road-detail',exist_ok=True,
        optimizer='AdamW',lr0=.0001,lrf=.1,freeze=6,amp=False,cache=False,mosaic=0,close_mosaic=0,
        mixup=0,scale=.12,translate=.04,degrees=2,fliplr=.5,flipud=0,hsv_h=.01,hsv_s=.2,hsv_v=.2,
        seed=141228,plots=False,save=True,save_period=3,verbose=False)
