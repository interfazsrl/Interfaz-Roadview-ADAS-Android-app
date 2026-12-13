"""Train and inspect an offline RoadView lane candidate on Windows."""
from engine import *
from fit import train
import argparse


def select_sources(sources):
    if not sources:
        if DEFAULT.is_dir() and any(p.suffix.lower() in VIDEO_EXT for p in DEFAULT.iterdir()):
            sources=[DEFAULT]
        else:
            import tkinter as tk
            from tkinter import filedialog
            root=tk.Tk()
            root.withdraw()
            selected=filedialog.askdirectory(title="Choose the driving video folder")
            root.destroy()
            if not selected:
                raise ValueError("No folder selected. You can also drop a video onto Start.cmd.")
            sources=[Path(selected)]
    found=[]
    for source in sources:
        source=source.expanduser().resolve()
        if source.is_dir():
            found.extend(sorted(p for p in source.iterdir() if p.is_file() and p.suffix.lower() in VIDEO_EXT))
        elif source.is_file() and source.suffix.lower() in VIDEO_EXT:
            found.append(source)
        else:
            print("Unsupported video or missing file:",source)
    found=list(dict.fromkeys(found))
    if not found:
        raise ValueError("No supported video files in the selected folder.")
    return found


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("action",choices=["train","fit","review","verify","contours"])
    p.add_argument("videos",nargs="*",type=Path)
    p.add_argument("--step",default=5.,type=float,help="Seconds between samples")
    p.add_argument("--skip",default=60.,type=float,help="Intro skip in seconds for long videos")
    p.add_argument("--device",default="auto",help="auto, cpu, or DirectML adapter index")
    p.add_argument("--workspace",type=Path,default=HERE/"Workspace")
    p.add_argument("--limit",type=int,default=0,help="Optional maximum samples per file")
    args=p.parse_intermixed_args()
    if not (.25<=args.step<=3600 and 0<=args.skip<=86400 and args.limit>=0):
        p.error("Check step, skip and limit.")
    if args.device not in ("cpu","auto") and not args.device.isdigit():
        p.error("Use auto, cpu or an adapter number.")
    work=args.workspace.resolve()
    print("INTERFAZ    /    ROADVIEW LANE LAB    1.3")
    print("Local files only. Workspace:",work,flush=True)
    if args.action=="contours":
        from contour_editor import run_editor
        if len(args.videos)>1:
            p.error("Open one video at a time in the contour editor.")
        run_editor(work,args.videos[0] if args.videos else None)
        return
    if args.action=="review":
        from review import review
        review(work)
        return
    if args.action in ("train","verify"):
        if args.action=="train":
            inputs=select_sources(args.videos)
            print("Video files:",len(inputs))
            for src in inputs: print("  ",src.name)
        scanner=Scanner()
        teacher=Teacher(args.device)
        if args.action=="verify":
            img=np.full((360,640,3),90,np.uint8)
            cv2.line(img,(145,350),(290,201),(240,240,240),7)
            raw,labels,ov,score,cross=infer(teacher,scanner,img)
            if len(raw)<10 or len(labels)!=len(raw) or ov.shape!=(360,640):
                raise ValueError("Self-test failed.")
            print("OK. Native candidates:",len(raw),"| runtime:",teacher.backend)
            return
        successful=0
        skipped=[]
        for path in inputs:
            try:
                analyze(path,work/"cache",teacher,scanner,args.step,args.skip,args.limit)
                successful+=1
            except (ValueError,cv2.error) as exc:
                print("Skipped:",str(exc))
                skipped.append(path.name)
        if skipped:
            print("Unreadable files:",", ".join(skipped))
        if not successful:
            raise RuntimeError("No readable videos.")
        del teacher,scanner
    if not (work/"cache").is_dir():
        raise ValueError("No cached samples. Run Start.cmd first.")
    report,zip_path=train(work)
    print("Optional: use Review.cmd to correct difficult samples and fit again.")
    if os.name=="nt":
        os.startfile(str(zip_path.parent))


if __name__=="__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\nStopped. Run the same command to continue from the cache.")
        sys.exit(130)
    except Exception as e:
        print("\nERROR:",type(e).__name__,str(e))
        sys.exit(1)
