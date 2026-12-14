"""Feed every source frame to native Lanes and retain its actual rendering."""
import os,subprocess,cv2,json,socket,time,argparse
from pathlib import Path
root=Path(__file__).resolve().parents[1]
parser=argparse.ArgumentParser();parser.add_argument('--output',default='build/windows/qa/road-corrections/lane-road');parser.add_argument('--curves',action='store_true');args=parser.parse_args()
out=root/args.output;out.mkdir(parents=True,exist_ok=True)
adb=[str(Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/platform-tools/adb.exe'),'-s','emulator-5564']
subprocess.run(adb+['push',str(root/'build/windows/qa/lane_stability-x86_64'),'/data/local/tmp/roadviewqa/lane-stability'],check=True,capture_output=True)
subprocess.run(adb+['shell','cd /data/local/tmp/roadviewqa && chmod 755 lane-stability && mkdir -p qa'],check=True)
subprocess.run(adb+['forward','tcp:8781','tcp:8781'],check=True)
cap=cv2.VideoCapture(str(root/'traffic-videos/valea-oltului.mp4'));fps=cap.get(cv2.CAP_PROP_FPS)
windows=[('curve-left',300,10),('curve-right',1690,10)] if args.curves else [('curve-dashes',2555,20),('left-dash',1202,8)]
for name,start,seconds in windows:
    cap.set(cv2.CAP_PROP_POS_MSEC,start*1000);count=0
    writer=cv2.VideoWriter(str(out/(name+'.mp4')),cv2.VideoWriter_fourcc(*'mp4v'),fps,(640,360))
    with (out/(name+'.log')).open('wb') as log:
        proc=subprocess.Popen(adb+['shell','-n','-T',f'cd /data/local/tmp/roadviewqa && LD_LIBRARY_PATH=. ./lane-stability {name} {fps} 8781'],stdout=log,stderr=log)
        time.sleep(1);sock=socket.create_connection(('127.0.0.1',8781),timeout=30);sock.settimeout(30);stream=sock.makefile('rwb',buffering=0)
        try:
            for i in range(round(fps*seconds)):
                ok,im=cap.read()
                if not ok:break
                sock.sendall(cv2.resize(im,(640,360)).tobytes())
                data=bytearray()
                while len(data)<640*360*3:
                    chunk=stream.read(640*360*3-len(data))
                    if not chunk:raise RuntimeError('Native renderer ended early')
                    data.extend(chunk)
                import numpy as np
                rendered=np.frombuffer(data,dtype=np.uint8).reshape(360,640,3);writer.write(rendered)
                if i%round(fps*2)==0:cv2.imwrite(str(out/f'{name}-{i:04}.jpg'),rendered)
                count+=1
            sock.shutdown(socket.SHUT_WR);stream.close();sock.close();proc.wait(timeout=30)
            if proc.returncode:raise RuntimeError(proc.returncode)
        finally:
            writer.release()
            if proc.poll() is None:proc.terminate();proc.wait(timeout=10)
    subprocess.run(adb+['pull',f'/data/local/tmp/roadviewqa/qa/{name}.csv',str(out/(name+'.csv'))],check=True,capture_output=True)
    print(name,count,'source frames',flush=True)
cap.release()
subprocess.run(adb+['forward','--remove','tcp:8781'],check=True)
