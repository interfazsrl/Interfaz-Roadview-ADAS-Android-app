"""Second adaptation stage: road-scale holes, damage and reviewed hard negatives."""
import os
os.environ.update(OMP_NUM_THREADS='2',MKL_NUM_THREADS='2',YOLO_AUTOINSTALL='false')
from pathlib import Path
import torch
from ultralytics import YOLO
from prepare_road_damage import prepare_private
if __name__=='__main__':
    torch.set_num_threads(2);prepare_private()
    root=Path(__file__).resolve().parents[1];out=root/'build/windows/road-damage'
    model=YOLO(out/'runs/adapted/weights/best.pt')
    model.train(data=str(out/'dataset/balanced.yaml'),epochs=20,patience=8,imgsz=640,batch=4,
        device=0 if torch.cuda.is_available() else 'cpu',workers=0,project=str(out/'runs'),name='road-refined',exist_ok=True,
        optimizer='AdamW',lr0=.0002,lrf=.10,freeze=6,amp=False,cache=False,mosaic=.15,close_mosaic=6,
        mixup=0,scale=.25,translate=.08,degrees=3,fliplr=.5,flipud=0,hsv_h=.01,hsv_s=.25,hsv_v=.25,
        seed=141227,plots=False,save=True,save_period=5,verbose=False)
