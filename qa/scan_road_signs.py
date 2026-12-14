"""Send chronological road frames to the actual Android sign detector over ADB.

No expected labels, sign locations or teacher results are supplied to inference.
Returned highlights are rendered by the native Android detector harness itself.
This is offline sampled-video evaluation, not a live-device FPS measurement.
"""
import argparse, hashlib, json, os, struct, subprocess, time, socket, shlex
from pathlib import Path
import cv2

def read_exact(stream,n):
    data=bytearray()
    while len(data)<n:
        block=stream.read(n-len(data))
        if not block:raise RuntimeError('Android probe ended during image response')
        data.extend(block)
    return bytes(data)

def run(a):
    a.output.mkdir(parents=True,exist_ok=True)
    frames=a.output/'frames';frames.mkdir(exist_ok=True)
    journal=a.output/'detections.jsonl';done=set()
    if journal.exists():
        # A terminated final write must not invalidate previously durable rows.
        good=[]
        for line in journal.read_text(encoding='utf-8',errors='replace').splitlines():
            try:row=json.loads(line)
            except json.JSONDecodeError:continue
            good.append(row);done.add((row['video'],row['time_ms']))
        journal.write_text(''.join(json.dumps(r)+'\n' for r in good),encoding='utf-8')
    adb=[str(a.adb),'-s',a.serial]
    port=a.port
    subprocess.run(adb+['forward',f'tcp:{port}',f'tcp:{port}'],check=True,capture_output=True)
    command='cd /data/local/tmp/roadviewqa && LD_LIBRARY_PATH=. '+shlex.quote('./'+a.probe)+' '+shlex.quote(a.models)+' '+str(port)
    fingerprint=subprocess.run(adb+['shell','cd /data/local/tmp/roadviewqa && sha256sum '+
        ' '.join(shlex.quote(s) for s in (a.probe,a.models+'/signs.param',a.models+'/signs.bin',a.models+'/speed-digits.onnx'))],capture_output=True,text=True,check=True).stdout.strip()
    protocol=dict(engine='Android C++ SignModel + YOLOX vehicle context + SignTimeline',
       model_dir=a.models,sampling_fps=a.fps,start_s=a.start,end_s=a.end,
       warning='Offline chronological sampling. No road passage/curve geometry in this sign-only harness. Not live FPS.',
       highlights='Native rectangles from current-frame detections only. No manual annotation input.',
       videos=[v.name for v in a.videos],artifact_sha256=fingerprint)
    windows=json.loads(a.windows.read_text()) if a.windows else None
    protocol['selected_windows']=windows
    protocol['selection_note']='Regression windows selected from a previous scan; not an unbiased recall estimate.' if windows else 'Continuous scan.'
    (a.output/'protocol.json').write_text(json.dumps(protocol,indent=2),encoding='utf-8')
    with (a.output/'android.log').open('ab') as errors, journal.open('a',encoding='utf-8') as log:
        proc=subprocess.Popen(adb+['shell','-n','-T',command],stdout=errors,stderr=errors)
        time.sleep(1)
        sock=None
        for attempt in range(40):
            try:
                sock=socket.create_connection(('127.0.0.1',port),timeout=2)
                sock.settimeout(120)
                # The forwarded endpoint can accept before Android starts listening.
                time.sleep(.15)
                if proc.poll() is not None:raise RuntimeError('Android listener exited')
                break
            except OSError:
                if sock:sock.close()
                sock=None;time.sleep(.25)
        if sock is None:raise RuntimeError('Android listener unavailable')
        stream=sock.makefile('rwb',buffering=0)
        count=0;started=time.monotonic()
        try:
            for source,video in enumerate(a.videos,1):
                cap=cv2.VideoCapture(str(video));fps=cap.get(cv2.CAP_PROP_FPS)
                if not cap.isOpened() or fps<=0:raise RuntimeError('Cannot open '+str(video))
                duration=cap.get(cv2.CAP_PROP_FRAME_COUNT)/fps
                end=min(duration,a.end if a.end is not None else duration)
                for sample in range(round(a.start*a.fps),int(end*a.fps)):
                    ms=round(sample*1000/a.fps)
                    if a.stop_file and a.stop_file.exists():
                        print('Stopped at requested frame boundary',flush=True);cap.release();return
                    if windows is not None and not any(w['video']==video.name and w['start_ms']<=ms<w['end_ms'] for w in windows):continue
                    if (video.name,ms) in done:continue
                    cap.set(cv2.CAP_PROP_POS_MSEC,ms);ok,frame=cap.read()
                    if not ok:break
                    if frame.shape[1]>1280:
                        frame=cv2.resize(frame,(1280,round(frame.shape[0]*1280/frame.shape[1])),interpolation=cv2.INTER_AREA)
                    ok,jpeg=cv2.imencode('.jpg',frame,[cv2.IMWRITE_JPEG_QUALITY,95])
                    if not ok:raise RuntimeError('JPEG encoding failed')
                    sock.sendall(struct.pack('<IqI',source,ms,jpeg.nbytes)+jpeg.tobytes())
                    line=stream.readline()
                    if not line:raise RuntimeError('Android probe stopped: '+str(proc.poll()))
                    row=json.loads(line);png=read_exact(stream,row.pop('png_bytes'))
                    row['video']=video.name
                    if png:
                        name=f'{video.stem}-{ms:09d}.png';path=frames/name
                        with path.open('wb') as image:
                            image.write(png);image.flush();os.fsync(image.fileno())
                        row['screenshot']='frames/'+name
                        row['screenshot_sha256']=hashlib.sha256(png).hexdigest()
                        # Preserve detector input as evidence, without any annotation.
                        (frames/(path.stem+'-input.jpg')).write_bytes(jpeg.tobytes())
                    log.write(json.dumps(row,separators=(',',':'))+'\n');log.flush()
                    count+=1
                    if count%10==0:os.fsync(log.fileno())
                    if count%50==0:
                        print(json.dumps(dict(processed=count,video=video.name,source_seconds=ms/1000,elapsed_s=round(time.monotonic()-started))),flush=True)
                cap.release()
        finally:
            stream.close();sock.close()
            try:proc.wait(timeout=15)
            except subprocess.TimeoutExpired:proc.terminate();proc.wait(timeout=5)
            log.flush();os.fsync(log.fileno())
            subprocess.run(adb+['forward','--remove',f'tcp:{port}'],capture_output=True)
    print('Completed offline road scan',count,flush=True)

if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('videos',nargs='+',type=Path);p.add_argument('--output',type=Path,required=True)
    p.add_argument('--adb',type=Path,required=True);p.add_argument('--serial',default='emulator-5564')
    p.add_argument('--models',default='models');p.add_argument('--fps',type=float,default=2)
    p.add_argument('--port',type=int,default=18547);p.add_argument('--probe',default='sign-road-stream')
    p.add_argument('--start',type=float,default=60);p.add_argument('--end',type=float)
    p.add_argument('--windows',type=Path,help='Optional timestamp-only regression windows, never labels or boxes')
    p.add_argument('--stop-file',type=Path,help='Stop cleanly after the current response when this file exists')
    run(p.parse_args())
