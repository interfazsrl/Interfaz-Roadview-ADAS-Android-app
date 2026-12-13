"""Train an image-to-contour network from accepted automatic labels."""
import os
os.environ.update(OMP_NUM_THREADS="2",OPENBLAS_NUM_THREADS="1")
import argparse,json,random,time,zipfile,hashlib
from pathlib import Path
import cv2,numpy as np,torch
from torch import nn
from torch.nn import functional as F
torch.set_num_threads(2)
cv2.setNumThreads(1)
HERE=Path(__file__).resolve().parent

class Block(nn.Sequential):
    def __init__(self,a,b,stride=1):
        super().__init__(nn.Conv2d(a,a,3,stride,1,groups=a,bias=False),nn.BatchNorm2d(a),nn.SiLU(),
                         nn.Conv2d(a,b,1,bias=False),nn.BatchNorm2d(b),nn.SiLU())
class LaneNet(nn.Module):
    def __init__(self):
        super().__init__()
        self.stem=nn.Sequential(nn.Conv2d(3,24,3,2,1),nn.SiLU())
        self.a=nn.Sequential(Block(24,32,2),Block(32,32))
        self.b=nn.Sequential(Block(32,64,2),Block(64,64),Block(64,64))
        self.c=nn.Sequential(Block(64,128,2),Block(128,128),Block(128,128))
        self.upb=Block(192,64);self.upa=Block(96,32)
        self.head=nn.Conv2d(32,2,1)
    def forward(self,x):
        a=self.a(self.stem(x));b=self.b(a);c=self.c(b)
        b=self.upb(torch.cat((b,F.interpolate(c,size=b.shape[-2:],mode="bilinear",align_corners=False)),1))
        a=self.upa(torch.cat((a,F.interpolate(b,size=a.shape[-2:],mode="bilinear",align_corners=False)),1))
        return F.interpolate(self.head(a),size=x.shape[-2:],mode="bilinear",align_corners=False)

class Samples(torch.utils.data.Dataset):
    def __init__(self,files,training):self.files=files;self.training=training
    def __len__(self):return len(self.files)
    def __getitem__(self,i):
        with np.load(self.files[i],allow_pickle=False) as z:
            image=z["image"][:,:,::-1].astype(np.float32)/255
            target=z["target"].astype(np.float32);weight=z["weight"].astype(np.float32)
        if self.training:
            if random.random()<.5:image=image[:,::-1].copy();target=target[:,:,::-1].copy();weight=weight[:,:,::-1].copy()
            image=np.clip(image*random.uniform(.75,1.25)+random.uniform(-.06,.06),0,1)
        return torch.from_numpy(image.transpose(2,0,1).copy()),torch.from_numpy(target.copy()),torch.from_numpy(weight.copy())

def loss_fn(logit,y,w):
    loss=F.binary_cross_entropy_with_logits(logit,y,reduction="none")
    # Positive paint is sparse. Balance each output independently.
    total=logit.sum()*0
    for k in range(2):
        pos=y[:,k]>.5;neg=~pos
        for mask in (pos,neg):
            weights=w[:,k]*mask
            total=total+(loss[:,k]*weights).sum()/weights.sum().clamp(min=1)
    return total

def train(work,epochs=12,batch=8):
    random.seed(711);np.random.seed(711);torch.manual_seed(711)
    sources=sorted((work/"auto-neural").glob("*/video.json"))
    train_files=[];valid_files=[]
    for source in sources:
        for path in sorted(source.parent.glob("*.npz")):
            with np.load(path,allow_pickle=False) as z:hold=bool(z["holdout"])
            (valid_files if hold else train_files).append(path)
    if len(train_files)<16 or len(valid_files)<4:
        raise ValueError(f"Need at least 16 training and 4 held-out samples. Found {len(train_files)} and {len(valid_files)}. Run Auto-Labels on longer footage.")
    device="cuda" if torch.cuda.is_available() else "cpu"
    if device=="cuda" and torch.cuda.get_device_properties(0).total_memory<=4*1024**3 and batch>2:
        print(f"Limiting batch {batch} to 2 on a GPU with at most 4 GB VRAM.",flush=True)
        batch=2
    print(f"Neural training on {device}. {len(train_files)} train / {len(valid_files)} held out.",flush=True)
    model=LaneNet().to(device);optimizer=torch.optim.AdamW(model.parameters(),lr=.001,weight_decay=.0001)
    out=work/"neural-exports"/time.strftime("%Y%m%d-%H%M%S");out.mkdir(parents=True)
    training=torch.utils.data.DataLoader(Samples(train_files,True),batch_size=batch,shuffle=True,num_workers=0)
    validation=torch.utils.data.DataLoader(Samples(valid_files,False),batch_size=batch,num_workers=0)
    best=float("inf");history=[];t0=time.monotonic()
    for epoch in range(epochs):
        model.train();sum_loss=0
        for x,y,w in training:
            x,y,w=x.to(device),y.to(device),w.to(device)
            optimizer.zero_grad(set_to_none=True);loss=loss_fn(model(x),y,w);loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(),3);optimizer.step();sum_loss+=float(loss.detach())
        model.eval();val=0
        with torch.no_grad():
            for x,y,w in validation:val+=float(loss_fn(model(x.to(device)),y.to(device),w.to(device)))
        val/=len(validation)
        history.append({"epoch":epoch+1,"train_loss":sum_loss/len(training),"validation_loss":val})
        if val<best:
            best=val;torch.save(model.state_dict(),out/"lane-net.pt")
        print(f"Epoch {epoch+1}/{epochs} validation loss {val:.4f} | elapsed {(time.monotonic()-t0)/60:.1f}min",flush=True)
    model.load_state_dict(torch.load(out/"lane-net.pt",map_location=device,weights_only=True));model.cpu().eval()
    dummy=torch.zeros(1,3,192,320)
    torch.onnx.export(model,dummy,str(out/"lane-net.onnx"),input_names=["image"],output_names=["logits"],opset_version=17,dynamo=False)
    import onnxruntime as ort
    options=ort.SessionOptions();options.intra_op_num_threads=2
    session=ort.InferenceSession(str(out/"lane-net.onnx"),options,providers=["CPUExecutionProvider"])
    x,y,w=Samples(valid_files,False)[0]
    with torch.no_grad():ref=model(x[None]).numpy()
    actual=session.run(None,{"image":x[None].numpy()})[0]
    error=float(np.abs(ref-actual).max())
    if error>1e-3:raise RuntimeError("ONNX verification failed.")
    # Save real outputs for inspecting the candidate before Android integration.
    for i,path in enumerate(valid_files[:12]):
        x,y,w=Samples([path],False)[0]
        pred=session.run(None,{"image":x[None].numpy()})[0][0]
        frame=np.uint8(np.clip(x.numpy().transpose(1,2,0)[:,:,::-1]*255,0,255)).copy()
        frame[pred[0]>0]=np.uint8(frame[pred[0]>0]*.4+np.array([0,160,150]))
        cv2.imwrite(str(out/f"validation-{i:02d}.jpg"),frame)
    report={"format":"roadview-neural-v1","input":"RGB float32 [0,1], NCHW 1x3x192x320",
      "outputs":["lane geometry logits","drivable surface logits"],"training_samples":len(train_files),
      "validation_samples":len(valid_files),"validation":"Temporal holdout against automatic labels, not human ground truth",
      "model_parameters":sum(p.numel() for p in model.parameters()),"history":history,"onnx_max_error":error,
      "status":"candidate_requires_independent_evaluation","android_auto_install":False,
      "source_videos":[json.loads(p.read_text()) for p in sources]}
    (out/"report.json").write_text(json.dumps(report,indent=2),encoding="utf-8")
    bundle=out.with_suffix(".zip")
    with zipfile.ZipFile(bundle,"w",zipfile.ZIP_DEFLATED) as z:
        for p in out.iterdir():z.write(p,p.name)
    print("Neural candidate exported to",bundle,flush=True)
    return out

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--workspace",type=Path,default=HERE/"Workspace")
    p.add_argument("--epochs",type=int,default=12);p.add_argument("--batch",type=int,default=8)
    a=p.parse_args()
    if a.epochs<1 or a.batch<1:p.error("Positive epoch and batch counts required.")
    train(a.workspace,a.epochs,a.batch)
