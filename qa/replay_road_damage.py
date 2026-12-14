"""Run actual Android pothole inference and optical-flow icons on a road clip.

No annotations are provided to the detector or renderer. This is serialized
native replay, not an end-to-end live camera throughput measurement.
"""
import os,subprocess,cv2,socket,time,argparse,json,csv
import numpy as np
from pathlib import Path
cv2.setNumThreads(2)
root=Path(__file__).resolve().parents[1]
p=argparse.ArgumentParser();p.add_argument('--start',type=float,default=2848);p.add_argument('--seconds',type=float,default=92);p.add_argument('--name',default='final-road');args=p.parse_args()
out=root/'build/windows/road-damage/replay'/args.name;out.mkdir(parents=True,exist_ok=True)
adb=[str(Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/platform-tools/adb.exe'),'-s','emulator-5564']
base='/data/local/tmp/roadviewqa';remote=base+'/damage-stream.csv'
subprocess.run(adb+['push',str(root/'build/windows/qa/road_damage_stream-x86_64'),base+'/damage-stream'],check=True,capture_output=True)
subprocess.run(adb+['shell',f'chmod 755 {base}/damage-stream'],check=True)
subprocess.run(adb+['forward','tcp:8782','tcp:8782'],check=True)
cap=cv2.VideoCapture(str(root/'traffic-videos/valea-oltului.mp4'));fps=cap.get(cv2.CAP_PROP_FPS)
cap.set(cv2.CAP_PROP_POS_MSEC,args.start*1000)
writer=cv2.VideoWriter(str(out/'native-potholes.mp4'),cv2.VideoWriter_fourcc(*'mp4v'),30,(640,360))
proc=None;count=0
try:
    with (out/'native.log').open('wb') as log:
        proc=subprocess.Popen(adb+['shell','-n','-T',f'cd {base} && LD_LIBRARY_PATH=. ./damage-stream damage-model {remote} 8782'],stdout=log,stderr=log)
        time.sleep(2);sock=socket.create_connection(('127.0.0.1',8782),timeout=30);sock.settimeout(60);stream=sock.makefile('rwb',buffering=0)
        for i in range(round(args.seconds*fps)):
            ok,im=cap.read()
            if not ok:break
            if i!=round(count*fps/30):continue
            sock.sendall(cv2.resize(im,(1280,720)).tobytes())
            data=bytearray()
            while len(data)<640*360*3:
                chunk=stream.read(640*360*3-len(data))
                if not chunk:raise RuntimeError('Native renderer ended early; exit='+str(proc.poll()))
                data.extend(chunk)
            rendered=np.frombuffer(data,dtype=np.uint8).reshape(360,640,3);writer.write(rendered)
            if count%15==0:cv2.imwrite(str(out/f'{args.start+count/30:.2f}.jpg'),rendered)
            count+=1
        sock.shutdown(socket.SHUT_WR);stream.close();sock.close();proc.wait(timeout=30)
        if proc.returncode:raise RuntimeError(proc.returncode)
    subprocess.run(adb+['pull',remote,str(out/'native.csv')],check=True,capture_output=True)
finally:
    cap.release();writer.release()
    if proc is not None and proc.poll() is None:proc.terminate();proc.wait(timeout=10)
    subprocess.run(adb+['forward','--remove','tcp:8782'],check=False)
rows=list(csv.DictReader((out/'native.csv').open()));frames={int(r['frame']):r for r in rows}
times=[float(r['inference_ms']) for r in frames.values() if float(r['inference_ms'])>0]
report=dict(frames=count,seconds=count/30,inference_frames=len(times),raw_pothole_boxes=sum(int(r['label'])==3 for r in rows),displayed_frames=sum(int(r['displayed'])>0 for r in frames.values()),inference_ms_median=float(np.median(times)),inference_ms_p95=float(np.percentile(times,95)))
(out/'summary.json').write_text(json.dumps(report,indent=2));print(report,flush=True)
