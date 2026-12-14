"""Train selected classification outputs while preserving localization/backbone.

This is a candidate experiment, not an automatic model promotion. Unchanged
parameters, batch-normalization buffers and unselected output rows are audited.
"""
import argparse, copy, hashlib, json, os, re
from pathlib import Path
from sign_checkpoint import load
import torch
import yaml


def main():
    p=argparse.ArgumentParser();p.add_argument('base',type=Path);p.add_argument('dataset',type=Path)
    p.add_argument('output',type=Path);p.add_argument('--epochs',type=int,default=10)
    p.add_argument('--lr',type=float,default=.0003)
    p.add_argument('--classes',help='Optional comma-separated output rows; other rows remain exact')
    a=p.parse_args()
    a.output=a.output.resolve();a.output.mkdir(parents=True,exist_ok=True)
    model=load(a.base);initial={k:v.detach().float().cpu().clone() for k,v in model.model.state_dict().items()}
    old_classes=len(model.names);data=yaml.safe_load(a.dataset.read_text());classes=len(data['names'])
    selected=set()
    for path in (a.dataset.parent/'labels/train').glob('*.txt'):
        for line in path.read_text().splitlines():
            if line.strip():selected.add(int(line.split()[0]))
    selected.update((0,1,2,3,15,23,28,34,35,36,37,53,54,69,70,71,105,108,160,161))
    if a.classes:selected={int(x) for x in a.classes.split(',')}
    if not selected or min(selected)<0 or max(selected)>=classes:raise ValueError('Invalid selected class rows')
    pattern=re.compile(r'^model\.23\.(?:one2one_)?cv3\.[012]\.2\.(?:weight|bias)$')
    reference={};masks={};best=[-1.]

    def setup(trainer):
        with torch.no_grad():
            for key,dest in trainer.model.state_dict().items():
                src=initial.get(key)
                if src is None:continue
                if src.shape==dest.shape:dest.copy_(src.to(dest))
                elif pattern.match(key) and src.shape[0]==old_classes and dest.shape[0]==classes:
                    dest[:old_classes].copy_(src.to(dest))
                    if key.endswith('weight'):dest[old_classes:].zero_()
                    else:dest[old_classes:].fill_(-7.)
                else:raise ValueError(f'Unexpected shape change: {key}')
            for key,param in trainer.model.named_parameters():
                trainable=bool(pattern.match(key));param.requires_grad_(trainable)
                if trainable:
                    mask=torch.zeros_like(param);mask[list(sorted(selected))]=1
                    masks[key]=mask
                    param.register_hook(lambda grad,m=mask: grad*m)
            if len(masks)!=12:
                raise ValueError('Expected six final classification convolutions and their biases')
            reference.update({k:v.detach().cpu().clone() for k,v in trainer.model.state_dict().items()})
            trainer.ema.enabled=False
            trainer.ema.ema.load_state_dict(trainer.model.state_dict())
        (a.output/'protocol.json').write_text(json.dumps(dict(
            base_sha256=hashlib.sha256(a.base.read_bytes()).hexdigest(),classes=classes,
            trained_classes=sorted(selected),trainable_tensors=list(masks),
            batch_normalization='Frozen running statistics',weight_decay=0,
            validation='Reviewed patch validation; native road regression still required'),indent=2))

    def before_batch(trainer):
        for module in trainer.model.modules():
            if isinstance(module,torch.nn.modules.batchnorm._BatchNorm):module.eval()

    def before_validation(trainer):
        # Evaluate the exact trained weights, not a stale or moving-average copy.
        trainer.ema.ema.load_state_dict(trainer.model.state_dict())

    def checkpoint(trainer):
        # Ultralytics invokes this callback again after its final best-model
        # evaluation. That invocation is not an additional training epoch.
        if trainer.epoch>=trainer.args.epochs:return
        unchanged=0
        for key,dest in trainer.model.state_dict().items():
            if key not in reference:continue
            before=reference[key];after=dest.detach().cpu()
            if key in masks:
                keep=masks[key].detach().cpu()==0
                if not torch.equal(before[keep],after[keep]):raise RuntimeError('Unselected rows changed: '+key)
            else:
                if not torch.equal(before,after):raise RuntimeError('Frozen tensor changed: '+key)
                unchanged+=1
        fitness=float(trainer.fitness or 0)
        record=dict(epoch=trainer.epoch+1,fitness=fitness,frozen_tensors_unchanged=unchanged)
        with (a.output/'audit.jsonl').open('a') as f:f.write(json.dumps(record)+'\n')
        if fitness<best[0]:return
        target=a.output/'candidate-validated.pt';temporary=target.with_suffix('.partial')
        with temporary.open('wb') as f:
            torch.save(dict(model=copy.deepcopy(trainer.model).float().cpu(),epoch=trainer.epoch,
                            train_args=vars(trainer.args),version='8.4.234',license='AGPL-3.0',fitness=fitness),f)
            f.flush();os.fsync(f.fileno())
        os.replace(temporary,target);best[0]=fitness
        print('Saved audited correction candidate',record,flush=True)

    model.add_callback('on_pretrain_routine_end',setup)
    model.add_callback('on_train_batch_start',before_batch)
    model.add_callback('on_train_epoch_end',before_validation)
    model.add_callback('on_fit_epoch_end',checkpoint)
    model.train(data=str(a.dataset.resolve()),epochs=a.epochs,imgsz=320,batch=2,workers=0,
                device=0,amp=False,freeze=23,optimizer='AdamW',lr0=a.lr,lrf=.25,weight_decay=0,
                warmup_epochs=1,patience=6,seed=4615,deterministic=True,cache=False,
                project=str(a.output),name='candidate',exist_ok=True,plots=False,
                fliplr=0,flipud=0,scale=.12,translate=.05,degrees=4,mosaic=0,
                hsv_h=.01,hsv_s=.25,hsv_v=.25,save=True)


if __name__=='__main__':main()
