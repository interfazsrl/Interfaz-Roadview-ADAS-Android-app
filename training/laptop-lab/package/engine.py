"""Interfaz RoadView Lane Lab. Offline sampling, independent lane masks and weak labels."""
import os
os.environ.update(OPENBLAS_NUM_THREADS="1", OMP_NUM_THREADS="1", MKL_NUM_THREADS="1")
import ctypes as ct
import hashlib
import json
import math
import sys
import time
from pathlib import Path

import cv2
import numpy as np
cv2.setNumThreads(1)
HERE = Path(__file__).resolve().parent
HASH = "cd66a3e0087a7258ae07768cc02cb742eed93865727ae4c9baf969b8fa190696"
VERS = "lab-v1"
WIDTH, HEIGHT = 640, 360
VIDEO_EXT = {".mp4", ".m4v", ".mov", ".mkv", ".avi", ".ts", ".webm"}
# Repository checkout first; standalone packages may use an adjacent folder.
_project_videos = (HERE.parents[2] if len(HERE.parents)>2 else HERE) / "traffic-videos"
DEFAULT = Path(os.environ.get("ROADVIEW_VIDEOS", str(
    _project_videos if _project_videos.is_dir() else HERE / "traffic-videos")))


def atomic_json(path, obj):
    temp = path.with_suffix(".json.tmp")
    temp.write_text(json.dumps(obj, ensure_ascii=False, indent=2), encoding="utf-8")
    temp.replace(path)


def read_json(path, default):
    return json.loads(path.read_text(encoding="utf-8")) if path.is_file() else default


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def video_id(path):
    n = path.stat().st_size
    h = hashlib.sha256(str(n).encode())
    with path.open("rb") as f:
        for pos in (0, n//3, 2*n//3, max(0,n-262144)):
            f.seek(pos)
            h.update(f.read(262144))
    return h.hexdigest()[:20]


class Scanner:
    def __init__(self):
        path = HERE / "lane_scan.dll" if os.name=="nt" else HERE.parent/"build/lane_scan.so"
        self.lib = ct.CDLL(str(path))
        self.scan = self.lib.extract_rv
        self.scan.argtypes = [ct.c_int,ct.c_int,ct.c_void_p,ct.c_void_p,ct.c_void_p,ct.c_int,ct.c_void_p,ct.POINTER(ct.c_int)]
        self.scan.restype = ct.c_int
        self.buf = np.empty((26000,14),np.float32)

    def __call__(self, frame):
        assert frame.shape==(360,640,3) and frame.dtype==np.uint8
        gray=cv2.cvtColor(frame,cv2.COLOR_BGR2GRAY)
        rgba=cv2.cvtColor(frame,cv2.COLOR_BGR2RGBA)
        paths=np.full((12,360),-1,np.float32)
        cross=ct.c_int()
        n=self.scan(640,360,gray.ctypes.data,rgba.ctypes.data,self.buf.ctypes.data,
                    len(self.buf),paths.ctypes.data,ct.byref(cross))
        if n<0:
            raise ValueError("Invalid native scanner result: "+str(n))
        data=self.buf[:n].copy()
        return data,paths,bool(cross.value)


class Teacher:
    def __init__(self, device):
        import onnxruntime as ort
        model=HERE/"yolop-640-640.onnx"
        if digest(model)!=HASH:
            raise RuntimeError("Missing or damaged YOLOP model. Extract the original ZIP again.")
        so=ort.SessionOptions()
        so.intra_op_num_threads=2
        so.inter_op_num_threads=1
        so.enable_mem_pattern=False
        so.execution_mode=ort.ExecutionMode.ORT_SEQUENTIAL
        self.ort=ort
        self.model=str(model)
        self.so=so
        self.canvas=np.full((640,640,3),114,np.uint8)
        self.mean=np.array([.485,.456,.406],np.float32)
        self.std=np.array([.229,.224,.225],np.float32)
        self.cpu=device=="cpu" or "DmlExecutionProvider" not in ort.get_available_providers()
        adapter=0
        if not self.cpu and os.name=="nt":
            adapter=ct.CDLL(str(HERE/"lane_scan.dll")).preferred_adapter()
        adapters=([int(device)] if device.isdigit() else [adapter]) if not self.cpu else []
        self.session=None
        for index in adapters:
            try:
                session=ort.InferenceSession(self.model,so,providers=[
                    ("DmlExecutionProvider",{"device_id":index}),"CPUExecutionProvider"])
                if session.get_providers()[0]!="DmlExecutionProvider":
                    continue
                self.session=session
                self.backend=f"DirectML adapter {index}"
                break
            except Exception as error:
                print("GPU unavailable:",str(error)[:200])
        if self.session is None:
            self.on_cpu()
        print("Mask inference:",self.backend)

    def on_cpu(self):
        self.session=self.ort.InferenceSession(self.model,self.so,providers=["CPUExecutionProvider"])
        self.cpu=True
        self.backend="CPU"

    def predict(self, frame):
        self.canvas[140:500,:,:]=frame[:,:,::-1]
        x=(self.canvas.astype(np.float32)/255-self.mean)/self.std
        x=np.ascontiguousarray(x.transpose(2,0,1)[None])
        try:
            drive,paint=self.session.run(["drive_area_seg","lane_line_seg"],{"images":x})
        except Exception:
            if self.cpu:
                raise
            print("DirectML could not run this network. Switching to CPU.")
            self.on_cpu()
            drive,paint=self.session.run(["drive_area_seg","lane_line_seg"],{"images":x})
        return [(z[0,1,140:500]-z[0,0,140:500]) for z in (drive,paint)]


def infer(teacher, scanner, frame):
    raw,paths,cross=scanner(frame)
    raw=raw[((raw[:,1]-.5)*raw[:,0])>=0]
    a,l=teacher.predict(frame)
    b,r=teacher.predict(frame[:,::-1])
    b,r=b[:,::-1],r[:,::-1]
    def dilate(mask,w,h):
        return cv2.dilate(mask.astype(np.uint8),np.ones((h,w),np.uint8)).astype(bool)
    road=dilate((a>.22)&(b>.22),45,17)
    either_road=dilate((a>-.1)|(b>-.1),53,21)
    first=dilate(l>.28,5,3)
    second=dilate(r>.28,5,3)
    consensus=first&second
    nearby=dilate((l>-.15)|(r>-.15),27,15)
    # Do not mark a missing prediction on asphalt as a negative example.
    nosurface=(~either_road)&(~nearby)
    mask=consensus & road
    x=np.rint(raw[:,1]*640).astype(int)
    y=np.rint(raw[:,2]*360).astype(int)
    # The neural teacher marks some curbs. Keep only centered bright stripes
    # with supported pavement. Skip tiny isolated components and uncertain edges.
    count,ids,stats,_=cv2.connectedComponentsWithStats(mask.astype(np.uint8),8)
    ok=(stats[:,4]>=35)&(stats[:,3]>=9)
    ok[0]=False
    mask=ok[ids]
    pos=mask[y,x]&(y>=203)&(raw[:,7]>.15)&(raw[:,8]<1.65)&(raw[:,11]>.34)
    neg=nosurface[y,x]&(y<280)&((y<211)|(raw[:,11]<.42))&(raw[:,7]<.8)
    if cross:
        pos[:]=False
        neg[:]=False
    labels=np.where(pos,1,np.where(neg,0,-1)).astype(np.int8)
    # Rank visual disagreements for optional correction. The active app's
    # geometry does not provide the training labels.
    pixels=np.zeros_like(mask,dtype=np.uint8)
    k,j=np.where((paths>=0)&(paths<640))
    pixels[j,np.minimum(639,paths[k,j].astype(int))]=1
    misses=(mask&(~dilate(pixels,17,7))).sum()
    suspect=(pixels.astype(bool)&(~nearby)).sum()
    flip=np.count_nonzero(first^second)
    score=float(min(misses,3500)/600+min(suspect,250)/50+min(flip,2500)/1800)
    overlay=np.zeros((360,640),dtype=np.uint8)
    overlay[mask]=1
    overlay[dilate(pixels,3,3)]=2
    return raw,labels,overlay,score,cross


def analyze(path, directory, teacher, scanner, step=5.0, skip=60, limit=0):
    cap=cv2.VideoCapture(str(path), cv2.CAP_FFMPEG, [cv2.CAP_PROP_N_THREADS,2])
    if not cap.isOpened():
        cap=cv2.VideoCapture(str(path))
    if not cap.isOpened():
        raise ValueError("Cannot open video "+path.name)
    try:
        fps=cap.get(cv2.CAP_PROP_FPS)
        n=int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
        w=cap.get(cv2.CAP_PROP_FRAME_WIDTH)
        h=cap.get(cv2.CAP_PROP_FRAME_HEIGHT)
        if not (0<fps<=300 and n>0 and h>0 and 1.25<=w/h<=2.5):
            raise ValueError("Expected a seekable landscape driving video: "+path.name)
        duration=n/fps
        start=skip if duration>skip+30 else 0
        key=video_id(path)
        out=directory/key
        out.mkdir(parents=True,exist_ok=True)
        manifest=out/"video.json"
        meta={"format":VERS,"id":key,"name":path.name,"source_path":str(path.resolve()),"duration":duration,
              "step":step,"skip":start,"holdout_from":round(.8*duration,3)}
        atomic_json(manifest,meta)
        frames=range(round(start*fps),n,max(1,round(step*fps)))
        if limit: frames=frames[:limit]
        t0=time.monotonic()
        print(f"\n{path.name} | {duration/60:.1f} min | {len(frames)} samples | start {start:g}s")
        added=0
        failed=0
        seen=set()
        last_thumb=None
        for i,idx in enumerate(frames):
            rec=out/f"{idx:010d}.npz"
            if rec.is_file():
                continue
            if not cap.set(cv2.CAP_PROP_POS_FRAMES,idx):
                failed+=1
                continue
            ok,img=cap.read()
            if not ok:
                failed+=1
                continue
            small=cv2.resize(img,(640,360),interpolation=cv2.INTER_AREA)
            thumb=cv2.resize(cv2.cvtColor(small[180:],cv2.COLOR_BGR2GRAY),(32,12),interpolation=cv2.INTER_AREA)
            signature=hashlib.sha256(thumb.tobytes()).digest()[:12]
            if signature in seen or (last_thumb is not None and cv2.absdiff(thumb,last_thumb).mean()<2.0):
                continue
            seen.add(signature)
            last_thumb=thumb
            raw,labels,overlay,score,cross=infer(teacher,scanner,small)
            jpeg=cv2.imencode(".jpg",small,[cv2.IMWRITE_JPEG_QUALITY,87])[1]
            mask=cv2.imencode(".png",overlay)[1]
            part=rec.with_suffix(".tmp")
            with part.open("wb") as stream:
                np.savez_compressed(stream,raw=raw,labels=labels,overlay=mask,jpeg=jpeg,
                                    score=score,cross=cross,seconds=idx/fps,holdout=idx>=.8*n,
                                    signature=np.frombuffer(signature,np.uint8))
            part.replace(rec)
            added+=1
            if added==1 or added%20==0 or i+1==len(frames):
                eta=(time.monotonic()-t0)*(len(frames)-i-1)/added
                print(f"  {i+1}/{len(frames)} | {added} new | approx. {eta/60:.1f} min left",flush=True)
        print(f"Cached {added} new frames, {failed} read failures. Existing samples are reused.")
        if failed and not added and not any(out.glob("*.npz")):
            raise ValueError("Video seek failed on every sample.")
        return key
    finally:
        cap.release()
