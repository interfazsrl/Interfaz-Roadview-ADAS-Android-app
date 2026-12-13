"""Run automatic labels and neural fitting with one consistent workspace."""
import argparse,os,subprocess,sys
from pathlib import Path
from auto_teacher import HERE,prepare,select_sources

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("videos",nargs="*",type=Path)
    p.add_argument("--workspace",type=Path,default=HERE/"Workspace")
    p.add_argument("--step",type=float,default=5)
    p.add_argument("--skip",type=float,default=60)
    p.add_argument("--limit",type=int,default=2000)
    p.add_argument("--device",default="auto")
    p.add_argument("--epochs",type=int,default=30)
    p.add_argument("--batch",type=int,default=8)
    a=p.parse_args()
    if a.step<.25 or a.skip<0 or a.limit<0 or a.epochs<1 or a.batch<1:p.error("Invalid sampling or training limits.")
    sources=select_sources(a.videos)
    if not sources:raise SystemExit("No videos selected.")
    prepare(sources,a.workspace.resolve(),a.device,a.step,a.skip,a.limit)
    subprocess.run([sys.executable,str(HERE/"setup_neural.py")],check=True)
    py=HERE/".neural"/("Scripts/python.exe" if os.name=="nt" else "bin/python")
    subprocess.run([str(py),"-B","-u",str(HERE/"neural_train.py"),"--workspace",str(a.workspace.resolve()),
        "--epochs",str(a.epochs),"--batch",str(a.batch)],check=True)
if __name__=="__main__":main()
