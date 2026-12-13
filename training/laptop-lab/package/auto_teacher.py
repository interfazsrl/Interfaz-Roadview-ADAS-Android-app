"""Automatic geometric labels from UFLDv2 and independent YOLOP road masks."""
from engine import *
import argparse
from lane_lab import select_sources

UFLD_HASH="36e1f6741644d334cf262da47ee030e62b7e64e85257a7d951519ea08d79c3be"
AUTO_FORMAT="roadview-neural-labels-v1"

class GeometryTeacher:
    def __init__(self,device="auto"):
        self.road=Teacher(device)
        import onnxruntime as rt
        model=HERE/"ufldv2.onnx"
        if digest(model)!=UFLD_HASH:raise ValueError("UFLDv2 model checksum mismatch.")
        self.rt=rt;self.model=str(model)
        providers=["CPUExecutionProvider"]
        if not self.road.cpu:
            index=int(self.road.backend.split()[-1])
            providers=[("DmlExecutionProvider",{"device_id":index}),"CPUExecutionProvider"]
        try:self.session=rt.InferenceSession(str(model),self.road.so,providers=providers)
        except Exception:
            print("Geometry GPU setup unavailable. Using CPU.",flush=True)
            self.session=rt.InferenceSession(str(model),self.road.so,providers=["CPUExecutionProvider"])
        self.backend=self.session.get_providers()[0]
        self.mean=np.array([.485,.456,.406],np.float32)
        self.std=np.array([.229,.224,.225],np.float32)
        print("Geometry inference:",self.backend,flush=True)

    def lanes(self,frame):
        # Official CULane evaluation resize, bottom crop, RGB ImageNet normalization.
        rgb=cv2.cvtColor(frame,cv2.COLOR_BGR2RGB)
        rgb=cv2.resize(rgb,(1600,int(320/.6)),interpolation=cv2.INTER_LINEAR)[-320:]
        x=np.ascontiguousarray(((rgb.astype(np.float32)/255-self.mean)/self.std).transpose(2,0,1)[None])
        try:raw=self.session.run(None,{"input":x})
        except Exception:
            if self.session.get_providers()==["CPUExecutionProvider"]:raise
            print("Geometry GPU inference unavailable. Switching to CPU.",flush=True)
            self.session=self.rt.InferenceSession(self.model,self.road.so,providers=["CPUExecutionProvider"])
            self.backend="CPUExecutionProvider"
            raw=self.session.run(None,{"input":x})
        values=dict(zip([o.name for o in self.session.get_outputs()],raw))
        lines=[]
        for axis,ids in (("row",(1,2)),("col",(0,3))):
            loc=values["loc_"+axis][0];exist=values["exist_"+axis][0]
            anchors=np.linspace(.42,1,loc.shape[1]) if axis=="row" else np.linspace(0,1,loc.shape[1])
            for lane in ids:
                logits=exist[1,:,lane]-exist[0,:,lane]
                valid=logits>1.1
                if valid.sum()<loc.shape[1]*(.5 if axis=="row" else .25):continue
                points=[]
                for k in np.flatnonzero(valid):
                    v=loc[:,k,lane];m=int(v.argmax());lo=max(0,m-1);hi=min(len(v),m+2)
                    scores=np.exp(v[lo:hi]-v[lo:hi].max())
                    z=(np.sum(scores*np.arange(lo,hi))/scores.sum()+.5)/(len(v)-1)
                    point=(z*639,anchors[k]*359) if axis=="row" else (anchors[k]*639,z*359)
                    if 0<=point[0]<640 and 0<=point[1]<360:points.append(point)
                if len(points)<6:continue
                points=np.asarray(points,np.float32)
                points=points[np.argsort(points[:,1])]
                # Keep the actual bends. No global straight-line fitting.
                points=points[np.r_[True,np.diff(points[:,1])>1]]
                if len(points)>=6 and np.ptp(points[:,1])>35:lines.append(points)
        return lines

    @staticmethod
    def raster(lines):
        out=np.zeros((360,640),np.uint8)
        for pts in lines:cv2.polylines(out,[np.rint(pts).astype(np.int32)],False,1,5)
        return out

    def labels(self,frame,next_frame=None):
        first=self.lanes(frame)
        mirror=self.lanes(np.ascontiguousarray(frame[:,::-1]))
        for line in mirror:line[:,0]=639-line[:,0]
        a=self.raster(first);b=self.raster(mirror)
        dil=lambda mask,n:cv2.dilate(mask.astype(np.uint8),np.ones((n,n),np.uint8))
        agreement=(a>0)&(dil(b,17)>0)
        drive,paint=self.road.predict(frame)
        road=np.clip(.5+drive/.8,0,1)
        keep=agreement&(dil(road>.6,21)>0)
        accepted=[]
        for line in first:
            xy=np.rint(line).astype(int);supported=keep[xy[:,1],xy[:,0]]
            if supported.mean()>=.65:accepted.append(line)
        temporal=None
        if next_frame is not None and accepted:
            later=self.raster(self.lanes(next_frame))
            p=np.concatenate(accepted).astype(np.float32)
            g=cv2.cvtColor(frame,cv2.COLOR_BGR2GRAY);n=cv2.cvtColor(next_frame,cv2.COLOR_BGR2GRAY)
            flow,ok,_=cv2.calcOpticalFlowPyrLK(g,n,p,None,winSize=(21,21),maxLevel=3)
            back,ok2,_=cv2.calcOpticalFlowPyrLK(n,g,flow,None,winSize=(21,21),maxLevel=3)
            if back is not None:
                good=(ok.ravel()>0)&(ok2.ravel()>0)&(np.linalg.norm(back-p,axis=1)<1.5)
                coords=np.rint(flow).astype(int);inside=(coords[:,0]>=0)&(coords[:,0]<640)&(coords[:,1]>=0)&(coords[:,1]<360)
                confidence=np.zeros(len(p),bool);ids=np.flatnonzero(good&inside)
                confidence[ids]=dil(later,19)[coords[ids,1],coords[ids,0]]>0
                offset=0;filtered=[]
                for line in accepted:
                    if confidence[offset:offset+len(line)].mean()>=.35:filtered.append(line)
                    offset+=len(line)
                accepted=filtered
                temporal=float(confidence.mean())
            else:accepted=[]
        mask=self.raster(accepted)
        # Ignore unresolved paint. Do not teach missing predictions as background.
        uncertain=(dil((a|b)|(paint>.2),19)>0)&(dil(mask,9)==0)
        negative=(paint<-.22)&(~uncertain)
        positive=mask>0
        target=np.stack((positive.astype(np.float32),road))
        weight=np.stack((np.where(positive,1.,np.where(negative,.08,0.)),np.where((road>.9)|(road<.1),.3,0.))).astype(np.float32)
        target=np.stack([cv2.resize(t,(320,192),interpolation=cv2.INTER_LINEAR) for t in target])
        weight=np.stack([cv2.resize(t,(320,192),interpolation=cv2.INTER_NEAREST) for t in weight])
        return target,weight,accepted,temporal

def prepare(inputs,work,device="auto",step=5,skip=60,limit=2000):
    root=work/"auto-neural";root.mkdir(parents=True,exist_ok=True)
    teacher=GeometryTeacher(device)
    model_id=UFLD_HASH+HASH
    for path in inputs:
        key=video_id(path);dest=root/key;dest.mkdir(exist_ok=True)
        meta=read_json(dest/"video.json",{})
        if meta and meta.get("teacher_id")!=model_id:raise ValueError("Incompatible cache. Select a new workspace.")
        cap=cv2.VideoCapture(str(path),cv2.CAP_FFMPEG,[cv2.CAP_PROP_N_THREADS,2])
        fps=cap.get(cv2.CAP_PROP_FPS);count=int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
        if not cap.isOpened() or fps<=0:raise ValueError("Cannot read "+str(path))
        duration=count/fps;start=skip if duration>skip+30 else 0
        meta={"format":AUTO_FORMAT,"teacher_id":model_id,"video_id":key,"name":path.name,
              "duration":duration,"fps":fps,"holdout_from":duration*.8,
              "note":"Automatic labels. Temporal and mirror agreement are not ground truth."}
        atomic_json(dest/"video.json",meta)
        indexes=np.arange(round(start*fps),count,max(1,round(step*fps)),dtype=int)
        if limit and len(indexes)>limit:indexes=indexes[np.linspace(0,len(indexes)-1,limit,dtype=int)]
        t0=time.monotonic();done=0;processed=0
        try:
            for ordinal,index in enumerate(indexes):
                name=dest/f"{index:010d}.npz"
                if name.exists() or name.with_suffix(".skip").exists():continue
                # A ten-second buffer separates training and temporal validation.
                sec=index/fps
                if abs(sec-duration*.8)<10:continue
                cap.set(cv2.CAP_PROP_POS_FRAMES,int(index));ok,image=cap.read()
                if not ok:continue
                image=cv2.resize(image,(640,360),interpolation=cv2.INTER_AREA)
                cap.set(cv2.CAP_PROP_POS_FRAMES,min(count-1,int(index+fps*.2)));ok,later=cap.read()
                later=cv2.resize(later,(640,360),interpolation=cv2.INTER_AREA) if ok else None
                targets,weights,lines,temporal=teacher.labels(image,later)
                processed+=1
                if not lines:
                    name.with_suffix(".skip").write_text("Uncertain teacher geometry. Not used for training.");print(f"{path.name} {ordinal+1}/{len(indexes)} skipped uncertain geometry",flush=True);continue
                frame=cv2.resize(image,(320,192),interpolation=cv2.INTER_AREA)
                temp=name.with_suffix(".npz.tmp")
                with temp.open("wb") as stream:
                    np.savez_compressed(stream,image=frame,target=targets.astype(np.float16),
                        weight=weights.astype(np.float16),holdout=sec>=duration*.8,seconds=sec)
                temp.replace(name)
                drawing=image.copy()
                for line in lines:cv2.polylines(drawing,[np.rint(line).astype(np.int32)],False,(0,220,255),2,cv2.LINE_AA)
                if ordinal%20==0:cv2.imwrite(str(dest/f"preview-{index:010d}.jpg"),drawing)
                done+=1;rate=(time.monotonic()-t0)/max(1,processed)
                print(f"{path.name} {ordinal+1}/{len(indexes)} saved {len(lines)} contours | {rate:.1f}s/sample | estimated remaining {(len(indexes)-ordinal-1)*rate/60:.1f}min",flush=True)
        finally:cap.release()
    return root

if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("videos",nargs="*",type=Path);p.add_argument("--workspace",type=Path,default=HERE/"Workspace")
    p.add_argument("--step",type=float,default=5);p.add_argument("--skip",type=float,default=60)
    p.add_argument("--limit",type=int,default=2000);p.add_argument("--device",default="auto")
    a=p.parse_args()
    if a.step<.25 or a.skip<0 or a.limit<0:p.error("Invalid sampling limits.")
    prepare(select_sources(a.videos),a.workspace,a.device,a.step,a.skip,a.limit)
