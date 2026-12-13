"""Typed road boundaries in 640 x 360 video coordinates, independent of paint proposals."""
import json
import os
import tempfile
import uuid
from contextlib import contextmanager
from pathlib import Path

import cv2
import numpy as np

WIDTH, HEIGHT = 640, 360
KINDS = ("solid", "dashed", "curb")
FORMAT = "roadview-contours-v1"


def vertices(points):
    pts = np.asarray(points, np.float32)
    if pts.ndim != 2 or pts.shape[1] != 2 or not (2 <= len(pts) <= 1024) or not np.isfinite(pts).all():
        raise ValueError("Draw a line with at least two distinct points.")
    if (pts < 0).any() or (pts > [WIDTH - 1, HEIGHT - 1]).any():
        raise ValueError("Contour outside the video.")
    keep = np.r_[True, np.linalg.norm(np.diff(pts, axis=0), axis=1) > .25]
    pts = pts[keep]
    if len(pts) < 2 or cv2.arcLength(pts, False) < 5:
        raise ValueError("Draw a longer line.")
    return pts


def stored(pts):
    return np.round(vertices(pts).astype(float), 2).tolist()


def sample(points, count=None):
    pts = vertices(points)
    dist = np.r_[0., np.linalg.norm(np.diff(pts, axis=0), axis=1).cumsum()]
    if count is None:
        count = int(np.clip(np.ceil(dist[-1] / 7) + 1, 5, 96))
    along = np.linspace(0, dist[-1], count)
    return np.column_stack([np.interp(along, dist, pts[:, k]) for k in (0, 1)]).astype(np.float32)


class Video:
    def __init__(self, path):
        self.cap = cv2.VideoCapture(str(path), cv2.CAP_FFMPEG, [cv2.CAP_PROP_N_THREADS, 2])
        if not self.cap.isOpened():
            self.cap.release()
            self.cap = cv2.VideoCapture(str(path))
        self.frames = int(self.cap.get(cv2.CAP_PROP_FRAME_COUNT))
        self.fps = float(self.cap.get(cv2.CAP_PROP_FPS))
        if not self.cap.isOpened() or self.frames < 1 or not 0 < self.fps <= 300:
            self.close()
            raise ValueError("Cannot open a seekable video.")
        self.at = -1

    def read(self, index):
        index = int(index)
        if not 0 <= index < self.frames:
            raise IndexError(index)
        if self.at + 1 != index:
            if not self.cap.set(cv2.CAP_PROP_POS_FRAMES, index):
                raise OSError(f"Could not seek to frame {index}.")
        ok, image = self.cap.read()
        if not ok:
            self.at = -2
            raise OSError(f"Could not decode frame {index}.")
        self.at = index
        return cv2.resize(image, (WIDTH, HEIGHT), interpolation=cv2.INTER_AREA)

    def grayscale(self, first, last):
        if first <= last:
            for i in range(first, last + 1):
                yield i, cv2.cvtColor(self.read(i), cv2.COLOR_BGR2GRAY)
        else:
            end = first
            while end >= last:
                start = max(last, end - 23)
                block = [(i, cv2.cvtColor(self.read(i), cv2.COLOR_BGR2GRAY))
                         for i in range(start, end + 1)]
                yield from reversed(block)
                end = start - 1

    def close(self):
        self.cap.release()


def advance(prev, curr, pts):
    # A boundary moves primarily across its normal. Paint can flow down its
    # tangent as the car advances without the boundary changing shape.
    small_a = cv2.resize(prev, (80, 45), interpolation=cv2.INTER_AREA)
    small_b = cv2.resize(curr, (80, 45), interpolation=cv2.INTER_AREA)
    delta = cv2.absdiff(small_a, small_b)
    if np.median(delta) > 30 and delta.mean() > 44:
        return None
    t = np.gradient(pts, axis=0)
    t /= np.maximum(.001, np.linalg.norm(t, axis=1, keepdims=True))
    normal = np.column_stack([-t[:, 1], t[:, 0]])
    # Forward/backward optical flow supplies a local prior for repetitive stripes.
    flow, ok, _ = cv2.calcOpticalFlowPyrLK(prev, curr, pts, None, winSize=(19, 19), maxLevel=2)
    if flow is None:
        return None
    back, ok2, _ = cv2.calcOpticalFlowPyrLK(curr, prev, flow, None, winSize=(19, 19), maxLevel=2)
    if back is None:
        return None
    normal_flow = ((flow - pts) * normal).sum(axis=1)
    reliable = (ok.ravel() > 0) & (ok2.ravel() > 0) & (np.linalg.norm(back - pts, axis=1) <= 1.25)
    reliable &= np.isfinite(normal_flow) & (np.abs(normal_flow) <= 18)
    prior = np.zeros(len(pts), np.float32)
    if reliable.any():
        ids = np.arange(len(pts))
        prior[:] = np.interp(ids, ids[reliable], normal_flow[reliable])
    offsets = np.arange(-8, 9, dtype=np.float32)
    shifts = np.arange(-7, 8, dtype=np.float32)
    grid = (pts[:, None, None, :] + normal[:, None, None, :] * offsets[None, None, :, None]
            + t[:, None, None, :] * np.array([-3, 0, 3], np.float32)[None, :, None, None])

    def profiles(gray, grid):
        coords = grid.reshape(len(pts), -1, 2).astype(np.float32)
        return cv2.remap(gray, coords, None, cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE).astype(np.float32)

    old = profiles(prev, grid)
    shifted = grid[:, None] + normal[:, None, None, None, :] * (prior[:, None] + shifts)[..., None, None, None]
    new = profiles(curr, shifted).reshape(len(pts), len(shifts), -1)
    costs = np.mean(np.abs((new - new.mean(axis=2, keepdims=True))
                           - (old - old.mean(axis=1, keepdims=True))[:, None]), axis=2)
    best = np.argmin(costs + .45 * np.abs(shifts)[None], axis=1)
    quality = costs[np.arange(len(pts)), best]
    profile_ok = (old.std(axis=1) >= 6) & (quality < np.maximum(6, .65 * old.std(axis=1)))
    good = profile_ok | (reliable & (quality < 17))
    if good.sum() < max(3, .40 * len(pts)):
        return None
    # Require distributed support. Do not copy one tiny visible tip through an occlusion.
    ii = np.flatnonzero(good)
    if ii[-1] - ii[0] < .54 * (len(pts) - 1):
        return None
    normal_shift = np.where(profile_ok, prior + shifts[best], prior)
    normal_shift = np.interp(np.arange(len(pts)), ii, normal_shift[ii])
    pad = np.pad(normal_shift, 1, mode="edge")
    normal_shift = np.median(np.stack([pad[:-2], pad[1:-1], pad[2:]]), axis=0)
    moved = pts + normal * normal_shift.astype(np.float32)[:, None]
    if np.mean((moved[:, 0] < 0) | (moved[:, 0] > WIDTH-1) | (moved[:, 1] < 0) | (moved[:, 1] > HEIGHT-1)) > .2:
        return None
    moved = np.clip(moved, [0, 0], [WIDTH-1, HEIGHT-1]).astype(np.float32)
    if cv2.arcLength(moved, False) < 5:
        return None
    return moved


def follow(video, start, end, points, cancel, progress):
    pts = sample(points)
    result = {}
    seq = video.grayscale(start, end)
    _, prev = next(seq)
    for i, current in seq:
        if cancel():
            raise InterruptedError("Propagation cancelled.")
        pts = advance(prev, current, pts)
        if pts is None:
            break
        result[i] = pts
        prev = current
        progress(i)
    return result


def blend_between_keys(a, b, weight, key_a, key_b):
    # For longitudinal markings, compare at the same image row. On bends,
    # matching vertices by arc length can cut a corner or shorten the tip.
    def ascending(path):
        p = np.asarray(path)
        p = p if p[-1,1]>=p[0,1] else p[::-1]
        if p[-1,1]-p[0,1]<28 or np.any(np.diff(p[:,1]) <= .05):
            return None
        return p
    pa,pb,ka,kb=map(ascending,(a,b,key_a,key_b))
    if any(p is None for p in (pa,pb,ka,kb)):
        return (1-weight)*a+weight*b
    wanted=(1-weight)*ka[[0,-1],1]+weight*kb[[0,-1],1]
    top=max(wanted[0],min(pa[0,1],pb[0,1])-12)
    bottom=min(wanted[1],max(pa[-1,1],pb[-1,1])+12)
    if bottom-top<20:return (1-weight)*a+weight*b
    ys=np.linspace(top,bottom,len(a))
    def x_at(p):
        yp,xp=p[:,1],p[:,0]
        xs=np.interp(ys,yp,xp)
        for tip,inner,mask in [(0,min(3,len(p)-1),ys<yp[0]),(-1,max(-4,-len(p)),ys>yp[-1])]:
            slope=(xp[tip]-xp[inner])/(yp[tip]-yp[inner])
            xs[mask]=xp[tip]+(ys[mask]-yp[tip])*np.clip(slope,-4,4)
        return xs
    xa,xb=x_at(pa),x_at(pb)
    va=(ys>=pa[0,1]-12)&(ys<=pa[-1,1]+12)
    vb=(ys>=pb[0,1]-12)&(ys<=pb[-1,1]+12)
    xs=np.where(~va,xb,np.where(~vb,xa,(1-weight)*xa+weight*xb))
    path=np.column_stack([np.clip(xs,0,WIDTH-1),ys])
    return path if a[-1,1]>=a[0,1] else path[::-1]


def propagate(video, start, end, points, end_points=None, cancel=lambda: False, progress=lambda i: None):
    forward = follow(video, start, end, points, cancel, progress)
    refs = [start]
    if end_points is not None:
        backward = follow(video, end, start, end_points, cancel, progress)
        refs.append(end)
        forward.pop(end, None)
        backward.pop(start, None)
        # Keep unsupported gaps empty; a scene cut must never be bridged.
        for i, other in backward.items():
            first = forward.get(i)
            if first is None:
                forward[i] = other
                continue
            count = max(len(first), len(other))
            a, b = sample(first, count), sample(other, count)
            if np.linalg.norm(a-b[::-1],axis=1).mean() < np.linalg.norm(a-b,axis=1).mean():
                b = b[::-1]
            # Compare distance across the boundary, allowing the two annotations
            # to cover different lengths of the same stripe.
            d = np.linalg.norm(a[:, None] - b[None], axis=2)
            if max(np.median(d.min(axis=0)), np.median(d.min(axis=1))) > 16:
                del forward[i]
                continue
            w = (i-start)/(end-start)
            forward[i] = blend_between_keys(a,b,w,points,end_points)
    return {"start": start, "end": end, "anchors": refs,
            "frames": {str(i):stored(v) for i,v in sorted(forward.items())}}


def new_doc(key, video):
    return {"format":FORMAT, "video_id":key, "coordinates":[WIDTH,HEIGHT],
            "frame_count":video.frames, "fps":video.fps, "tracks":{}, "revision":0}


def new_track(doc, kind):
    if kind not in KINDS:
        raise ValueError(kind)
    key = uuid.uuid4().hex[:12]
    doc["tracks"][key] = {"kind":kind, "keys":{}, "spans":[]}
    return key


def put_key(track, i, points):
    track["keys"][str(i)] = stored(points)
    track["spans"] = [s for s in track["spans"] if not (min(s["start"],s["end"]) <= i <= max(s["start"],s["end"]))]


def at_frame(track, i):
    key = str(i)
    if key in track["keys"]:
        return track["keys"][key], "manual"
    for span in reversed(track["spans"]):
        if key in span["frames"]:
            return span["frames"][key], "propagated"
    return None, None


def install_span(track, span):
    a,b = sorted((span["start"],span["end"]))
    cleaned = []
    for old in track["spans"]:
        # Drop earlier predictions in this interval, including newly unsupported frames.
        frames = {k:v for k,v in old["frames"].items() if not a <= int(k) <= b}
        if frames:
            cleaned.append(dict(old, frames=frames))
    track["spans"] = cleaned + ([span] if span["frames"] else [])


@contextmanager
def save_lock(path):
    with path.with_suffix(".lock").open("a+b") as f:
        if os.name == "nt":
            import msvcrt
            if f.tell() == 0:
                f.write(b"x"); f.flush()
            f.seek(0)
            msvcrt.locking(f.fileno(), msvcrt.LK_LOCK, 1)
        else:
            import fcntl
            fcntl.flock(f, fcntl.LOCK_EX)
        try:
            yield
        finally:
            if os.name == "nt":
                f.seek(0); msvcrt.locking(f.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                fcntl.flock(f, fcntl.LOCK_UN)


def save(path, doc):
    path.parent.mkdir(parents=True, exist_ok=True)
    with save_lock(path):
        old = json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}
        rev = doc["revision"]
        if old.get("revision", 0) != rev:
            raise ValueError("Another editor saved this video. Reopen it before making further changes.")
        snap = dict(doc, revision=rev+1)
        with tempfile.NamedTemporaryFile(dir=path.parent, delete=False, mode="w", encoding="utf-8") as f:
            tmp=Path(f.name)
            try:
                json.dump(snap, f, separators=(",", ":"), allow_nan=False)
            except BaseException:
                f.close(); tmp.unlink(missing_ok=True); raise
        try:
            os.replace(tmp,path)
        finally:
            tmp.unlink(missing_ok=True)
        doc["revision"] = rev+1


def documents(work):
    for path in sorted((work/"contours").glob("*.json")):
        d=json.loads(path.read_text(encoding="utf-8"))
        if d["format"] != FORMAT or d["video_id"] != path.stem or d["coordinates"] != [WIDTH,HEIGHT]:
            raise ValueError(f"Unrecognized contour annotations in {path.name}.")
        yield d


def write_dataset(archive, docs):
    # Export every typed vertex, even if the native scanner found zero candidates.
    with archive.open("contours.jsonl","w") as out:
        for doc in docs:
            for tid,track in doc["tracks"].items():
                frames=set(track["keys"])
                for span in track["spans"]:
                    frames.update(span["frames"])
                split_at=.8*doc["frame_count"]
                for frame in sorted(map(int,frames)):
                    pts,source=at_frame(track,frame)
                    # Keep time partitions independent if a span crosses the 80% boundary.
                    anchors=[frame] if source=="manual" else next(s["anchors"] for s in reversed(track["spans"]) if str(frame) in s["frames"])
                    partition="holdout" if frame>=split_at else "train"
                    if any((a>=split_at)!=(frame>=split_at) for a in anchors):
                        partition="excluded"
                    item={"video_id":doc["video_id"],"frame":frame,"fps":doc["fps"],"size":doc["coordinates"],
                          "track_id":tid,"kind":track["kind"],"source":source,"anchors":anchors,
                          "split":partition,"points":pts}
                    out.write((json.dumps(item,separators=(",",":"))+"\n").encode())

