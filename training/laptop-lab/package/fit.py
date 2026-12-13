"""Fit a RoadView 0.4 compatible ten-coefficient candidate. No APK is changed."""
from engine import *
from contours import documents, write_dataset
import re
import zipfile
from datetime import datetime


def baseline():
    source=(HERE/"native/lane_weights.h").read_text(encoding="ascii")
    w=np.array([float(v.rstrip("f")) for v in source.split("laneModel[10]={")[1].split("}")[0].split(",")])
    if len(w)!=10 or not np.isfinite(w).all():
        raise ValueError("Invalid reference model.")
    return w


def collect(work,contour_docs=()):
    # Only hand-drawn continuous paint supplies extra paint votes. Dashed
    # contours include unpainted gaps. Curbs are a separate semantic class.
    solids={}
    for doc in contour_docs:
        for track in doc["tracks"].values():
            if track["kind"]=="solid":
                for index,pts in track["keys"].items():
                    solids.setdefault((doc["video_id"],int(index)),[]).append(pts)
    groups={"auto":[],"manual":[],"later":[],"checked_later":[]}
    stats={}
    seen=set()
    suggestions=[]
    for manifest in sorted((work/"cache").glob("*/video.json")):
        root=manifest.parent
        meta=read_json(manifest,{})
        if meta.get("format")!=VERS: continue
        key=root.name
        stats[key]={"frames":0,"with_paint":0,"held_out":0,"excluded_crossings":0,
                    "reviewed":0,"rows":0,"duplicates":0}
        counts=stats[key]
        for path in sorted(root.glob("*.npz")):
            with np.load(path,allow_pickle=False) as a:
                sig=a["signature"].tobytes()
                if sig in seen:
                    counts["duplicates"]+=1
                    continue
                seen.add(sig)
                later=bool(a["holdout"])
                # The original 48 reviewed training frames end at 2140 s.
                # Omit any overlap from the automatic validation metric.
                if later and key=="827eeb1b1b5f52ee53a0" and float(a["seconds"])<=2140:
                    continue
                cross=bool(a["cross"])
                raw=a["raw"]
                labels=a["labels"]
                reviewed=read_json(path.with_suffix(".json"),{})
                if raw.shape!=(len(labels),14) or not np.isfinite(raw).all():
                    raise ValueError("Damaged sample: "+str(path))
                counts["frames"]+=1
                counts["held_out"]+=int(later)
                counts["excluded_crossings"]+=int(cross)
                counts["reviewed"]+=int(bool(reviewed))
                if not reviewed and not later and len(raw):
                    suggestions.append((float(a["score"]),path,float(a["seconds"])))
                if reviewed.get("skip"): continue
                if cross: labels[:]=-1
                manual=np.zeros(len(labels),bool)
                strokes=solids.get((key,int(path.stem)),[])
                if strokes and len(raw):
                    mask=np.zeros((HEIGHT,WIDTH),np.uint8)
                    for pts in strokes:
                        cv2.polylines(mask,[np.rint(pts).astype(np.int32)],False,1,5)
                    xy=np.rint(raw[:,1:3]*[WIDTH,HEIGHT]).astype(int)
                    near=mask[xy[:,1].clip(0,HEIGHT-1),xy[:,0].clip(0,WIDTH-1)]>0
                    labels[near]=1
                    manual[near]=True
                for i,v in reviewed.get("edits",{}).items():
                    i=int(i)
                    if 0<=i<len(labels) and v in (-1,0,1):
                        labels[i]=v
                        manual[i]=True
                counts["with_paint"]+=int(np.any(labels==1) and not later)
                for hand in (False,True):
                    name=("checked_later" if hand else "later") if later else ("manual" if hand else "auto")
                    for y in (0,1):
                        ids=np.flatnonzero((labels==y)&(manual==hand))
                        if not len(ids): continue
                        cap=56 if hand else 28
                        ids=ids[np.linspace(0,len(ids)-1,min(cap,len(ids)),dtype=int)]
                        rows=np.column_stack([raw[ids,4:14],labels[ids]])
                        groups[name].append(rows)
                        if not later: counts["rows"]+=len(ids)
    groups={k:(np.concatenate(v).astype(np.float64) if v else np.empty((0,11))) for k,v in groups.items()}
    return groups,stats,suggestions


def fit(seed,auto,edits):
    # Balance the two classes within trusted and weak examples separately.
    # The share of automatic labels is bounded even for very long recordings.
    batches=[]; weights=[]
    for table,weight in [(seed,1.),(auto,.45),(edits,min(.9,len(edits)/320))]:
        for label in (0,1):
            rows=table[table[:,-1]==label]
            if not len(rows): continue
            batches.append(rows)
            weights.extend([weight/len(rows)]*len(rows))
    table=np.concatenate(batches)
    x,y=table[:,:-1],table[:,-1]
    weights=np.array(weights)
    for label in (0,1):
        mask=y==label
        weights[mask]*=.5/weights[mask].sum()
    reg=np.diag([.00001]+[.008]*9)
    w=np.zeros(10)
    for _ in range(40):
        p=1/(1+np.exp(-np.clip(x@w,-30,30)))
        h=x.T@((weights*p*(1-p))[:,None]*x)+reg
        step=np.linalg.solve(h,x.T@(weights*(p-y))+reg@w)
        w-=step
        if np.max(np.abs(step))<1e-7: break
    if not np.isfinite(w).all(): raise ValueError("Numerical error")
    # Match the original rejection floor on the original *training* negatives.
    # No held-out example participates in this calibration.
    bg=seed[seed[:,-1]==0,:-1]
    rank=int(((bg@baseline())<0).sum())
    if 0<rank<len(bg):
        sorted_scores=np.sort(bg@w)
        w[0]-=max(0.,float((sorted_scores[rank-1]+sorted_scores[rank])/2))
    return w


def evaluate(table,w):
    gt=table[:,-1]==1
    pred=table[:,:-1]@w>=0
    return {"paint":int(gt.sum()),"kept":int(pred[gt].sum()),
            "other":int((~gt).sum()),"rejected":int((~pred[~gt]).sum()),
            "paint_recall":round(float(pred[gt].mean()),5) if gt.any() else None,
            "background_rejection":round(float((~pred[~gt]).mean()),5) if (~gt).any() else None}


def train(work):
    work.mkdir(parents=True,exist_ok=True)
    contour_docs=list(documents(work))
    groups,stats,suggestions=collect(work,contour_docs)
    auto,manual=groups["auto"],groups["manual"]
    with np.load(HERE/"reviewed.npz",allow_pickle=False) as a:
        seed,validation=a["train"],a["check"]
    mix=np.concatenate([auto,manual])
    n=sum(v["frames"] for v in stats.values())
    ntrain=sum(v["frames"]-v["held_out"] for v in stats.values())
    print(f"\n{n} unique sampled frames | {ntrain} train | {n-ntrain} held out")
    print(f"New training points: {len(auto)} automatic, {len(manual)} corrected.")
    if ntrain<12 or min((mix[:,-1]==k).sum() for k in (0,1))<36:
        raise ValueError("Too few examples. Add footage or correct samples in Review and run Fit again.")
    w0=baseline(); w=fit(seed,auto,manual)
    report={"format":"roadview-ranker-v1","target":"RoadView 0.4.0 / PaintPaths / 10 features",
            "videos":stats,"reference_frames":48,"reviewed_check_frames":16,
            "teacher_sha256":HASH,"reference_check":"16 manually reviewed later frames of the same Bucharest recording",
            "counts":{k:{"paint":int(v[:,-1].sum()),"background":int((v[:,-1]==0).sum())}
                      for k,v in groups.items()},
            "note":"Point checks only. Automatic agreement is not ground truth. Evaluate independent trips before deployment."}
    for name,table in (("manual_reference_check",validation),("auto_temporal_check",groups["later"]),
                       ("edited_temporal_check",groups["checked_later"])):
        report[name]={"original":evaluate(table,w0),"candidate":evaluate(table,w)}
    metric=report["manual_reference_check"]
    for tag,result in metric.items():
        print(f"Reviewed points / {tag}: paint {result['kept']}/{result['paint']} | background rejected {result['rejected']}/{result['other']}")
    before,after=metric["original"],metric["candidate"]
    report["regression_on_reference"]=any(after[k]<before[k] for k in ("kept","rejected"))
    if report["regression_on_reference"]:
        print("REVIEW REQUIRED: at least one reference count dropped. Do not deploy this candidate.")
    else:
        print("Reference counts held. Full-clip testing is still required.")
    report["baseline"]=w0.tolist()
    report["candidate"]=w.tolist()
    report["contour_tracks"]={d["video_id"]:len(d["tracks"]) for d in contour_docs}
    folder=work/"results"/datetime.now().strftime("%Y%m%d-%H%M%S-%f")
    folder.mkdir(parents=True)
    header=folder/"lane_weights.h"
    header.write_text("#pragma once\n// RoadView Lane Lab candidate. Test on independent clips before integration.\nnamespace rv {\ninline constexpr bool laneModelEnabled=true;\ninline constexpr float laneModel[10]={"+",".join("%.9ef"%c for c in w)+"};\n}\n",encoding="ascii")
    atomic_json(folder/"report.json",report)
    train_rows=folder/"features.npz"
    np.savez_compressed(train_rows,**groups)
    zip_path=folder/"RoadView-candidate.zip"
    with zipfile.ZipFile(zip_path,"w",compression=zipfile.ZIP_DEFLATED) as z:
        for f in [header,folder/"report.json",train_rows]:
            z.write(f,f.name)
        if contour_docs:
            write_dataset(z,contour_docs)
    (work/"latest.txt").write_text(str(zip_path.resolve()),encoding="utf-8")
    print("Handoff (no video or images):",zip_path)
    return report,zip_path
