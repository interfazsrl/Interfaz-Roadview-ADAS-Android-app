"""Fine-tune a reviewed YOLO dataset; do not promote the result automatically."""
import argparse,copy,os
from pathlib import Path
from sign_checkpoint import load
import torch,yaml

def main():
    p=argparse.ArgumentParser();p.add_argument('base',type=Path);p.add_argument('dataset',type=Path)
    p.add_argument('output',type=Path);p.add_argument('--epochs',type=int,default=12)
    p.add_argument('--freeze',type=int,default=20);p.add_argument('--lr',type=float,default=.00005)
    a=p.parse_args();a.output=a.output.resolve();a.output.mkdir(exist_ok=True,parents=True)
    data=yaml.safe_load(a.dataset.read_text(encoding='utf-8'));classes=len(data['names'])
    model=load(a.base);old=model.model.state_dict();old_classes=len(model.names)
    def preserve_head(trainer):
        with torch.no_grad():
            for name,dest in trainer.model.state_dict().items():
                src=old.get(name)
                if src is None or src.shape==dest.shape:continue
                if src.ndim==dest.ndim and src.shape[1:]==dest.shape[1:] and src.shape[0]==old_classes and dest.shape[0]==classes:
                    dest[:old_classes].copy_(src.to(dest.device,dest.dtype))
    best=[-1.]
    def checkpoint(trainer):
        fitness=float(trainer.fitness or 0)
        if fitness<best[0]:return
        target=a.output/'candidate-validated.pt';temporary=target.with_suffix('.partial')
        with temporary.open('wb') as stream:
            torch.save(dict(model=copy.deepcopy(trainer.ema.ema).float().cpu(),epoch=trainer.epoch,
                            train_args=vars(trainer.args),version='8.4.234',license='AGPL-3.0',fitness=fitness),stream)
            stream.flush();os.fsync(stream.fileno())
        os.replace(temporary,target);best[0]=fitness
        print('Saved durable candidate at epoch',trainer.epoch+1,flush=True)
    model.add_callback('on_pretrain_routine_end',preserve_head)
    model.add_callback('on_fit_epoch_end',checkpoint)
    model.train(data=str(a.dataset.resolve()),epochs=a.epochs,imgsz=320,batch=2,workers=0,
                device=0,amp=False,freeze=a.freeze,optimizer='AdamW',lr0=a.lr,lrf=.2,
                warmup_epochs=1,patience=8,seed=4614,deterministic=True,cache=False,
                project=str(a.output),name='candidate',exist_ok=True,plots=True,
                fliplr=0,flipud=0,scale=.25,translate=.1,degrees=8,mosaic=.3,close_mosaic=4,
                hsv_h=.015,hsv_s=.35,hsv_v=.35,save=True)
if __name__=='__main__':main()
