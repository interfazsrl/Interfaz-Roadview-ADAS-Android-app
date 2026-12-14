"""Extract fixed, unannotated source frames for a before/after geometry replay."""
from pathlib import Path
import cv2,json,os,subprocess
root=Path(__file__).resolve().parents[1];out=root/'build/windows/lane-alignment';out.mkdir(parents=True,exist_ok=True)
cap=cv2.VideoCapture(str(root/'traffic-videos/valea-oltului.mp4'))
times=[2555,2557,2559,2561,2563,2565,2567,2569,2571,2573,1202,1204,1206,1208,1047,1049,1519,1521]
for sec in times:
    cap.set(cv2.CAP_PROP_POS_MSEC,sec*1000);ok,im=cap.read()
    if not ok:raise RuntimeError(sec)
    cv2.imwrite(str(out/f'{sec}.jpg'),cv2.resize(im,(1280,720)))
cap.release()
adb=[str(Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/platform-tools/adb.exe'),'-s','emulator-5564']
(out/'inputs.txt').write_text(''.join(f'/data/local/tmp/roadviewqa/lane-alignment/{s}.jpg\n' for s in times),newline='\n')
subprocess.run(adb+['push',str(out),'/data/local/tmp/roadviewqa/'],check=True,capture_output=True)
subprocess.run(adb+['push',str(root/'build/windows/qa/lane_alignment_baseline-x86_64'),'/data/local/tmp/roadviewqa/alignment-before'],check=True,capture_output=True)
with (out/'before.csv').open('wb') as f:
    subprocess.run(adb+['shell','cd /data/local/tmp/roadviewqa && chmod 755 alignment-before && LD_LIBRARY_PATH=. ./alignment-before lane-alignment/inputs.txt'],stdout=f,check=True)
subprocess.run(adb+['pull','/data/local/tmp/roadviewqa/lane-alignment',str(out/'before')],check=True,capture_output=True)
print('Baseline saved',len(times),flush=True)
