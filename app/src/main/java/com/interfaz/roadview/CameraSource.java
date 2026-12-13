package com.interfaz.roadview;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.SystemClock;
import android.util.*;
import android.view.Display;
import java.util.Collections;
import java.util.Arrays;

final class CameraSource implements Source {
    private final CameraManager cameras;
    private final Display display;
    private final Handler loop;
    private final Sink sink;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private boolean closed,streaming,waiting;
    private int cycle,failures,validFrames;
    private long lastFrame,lastTimestamp,firstRepeated;
    private final Runnable watchdog=this::watch;
    private final Runnable retry=this::attempt;
    private void watch(){
        if(closed || waiting)return;
        final long elapsed=SystemClock.elapsedRealtime()-lastFrame;
        if(elapsed>(streaming?2600:6500)){recover("No camera frames for "+elapsed+" ms",null);return;}
        loop.postDelayed(watchdog,650);
    }
    private void attempt(){
        if(closed)return;
        waiting=false;
        try{open();}
        catch(SecurityException e){close();sink.status("Camera permission is required.");}
        catch(Exception e){recover("Camera unavailable",e);}
    }
    private boolean current(int id){ return id==cycle && !closed && !waiting; }
    private void recover(String why,Exception error){
        if(closed || waiting)return;
        Log.w("RoadView",why,error);
        waiting=true;
        disconnect();
        sink.reset();
        int delay=Math.min(12000,450<<Math.min(failures++,5));
        sink.status("Reconnecting camera  /  "+failures);
        loop.postDelayed(retry,delay);
    }
    private CameraCharacteristics info;
    private int sensor;
    CameraSource(Context context, Display display, Handler handler, Sink sink) {
        this.display=display;
        this.sink=sink;
        cameras=context.getSystemService(CameraManager.class);
        loop=handler;
    }
    // Prefer the primary back-facing logical camera at its native 1x zoom.
    private String mainCamera() throws CameraAccessException {
        String best=null;
        double bestScore=Double.POSITIVE_INFINITY;
        for(String id:cameras.getCameraIdList()) {
            CameraCharacteristics c=cameras.getCameraCharacteristics(id);
            if(!Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK).equals(c.get(CameraCharacteristics.LENS_FACING))) continue;
            StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(map==null || map.getOutputSizes(ImageFormat.YUV_420_888)==null)continue;
            double score="0".equals(id)?-100:0;
            float[] f=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            SizeF size=c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            if(f!=null && f.length>0 && size!=null && size.getWidth()>0) {
                double error=100;
                for(float lens:f)error=Math.min(error,Math.abs(lens*36/size.getWidth()-26));
                score+=error;
            }
            if(score<bestScore){best=id;bestScore=score;info=c;}
        }
        return best;
    }
    private double cost(Size size){
        int w=size.getWidth(),h=size.getHeight();
        return Math.abs(w-1280)+Math.abs(h-720)+1600*Math.abs((double)w/h-16./9.)+(w>1920?3000:0);
    }
    @Override public void start(){attempt();}
    @SuppressLint("MissingPermission")
    private void open() throws Exception {
        int sessionId=++cycle;
        streaming=false;
        validFrames=0;lastTimestamp=-1;firstRepeated=0;
        lastFrame=SystemClock.elapsedRealtime();
        loop.postDelayed(watchdog,650);
        String id=mainCamera();
        if(id==null)throw new IllegalStateException("Rear camera unavailable. Open a video or retry.");
        StreamConfigurationMap map=info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes=map.getOutputSizes(ImageFormat.YUV_420_888);
        Size size=Arrays.stream(sizes).min((a,b)->Double.compare(cost(a),cost(b))).orElse(null);
        if(size==null)throw new IllegalStateException("No supported camera resolution");
        Integer angle=info.get(CameraCharacteristics.SENSOR_ORIENTATION);
        sensor=angle==null?90:angle;
        Log.i("RoadView","Camera "+id+" "+size+" sensor "+sensor);
        reader=ImageReader.newInstance(size.getWidth(),size.getHeight(),ImageFormat.YUV_420_888,3);
        reader.setOnImageAvailableListener(r->{
            if(!current(sessionId) || r!=reader)return;
            try(Image img=r.acquireLatestImage()){
                if(img!=null) {
                    int rot=(sensor-display.getRotation()*90+360)%360;
                    long now=SystemClock.elapsedRealtime(),ts=img.getTimestamp();
                    if(ts>0 && ts==lastTimestamp){
                        if(firstRepeated==0)firstRepeated=now;
                        if(now-firstRepeated>2600){
                            loop.post(()->{if(current(sessionId))recover("Stalled camera timestamps",null);});return;
                        }
                    }else firstRepeated=0;
                    boolean resumed=!streaming && failures>0;
                    streaming=true;lastFrame=now;
                    if(++validFrames>=45)failures=0;
                    if(resumed){Log.i("RoadView","Camera resumed after retry");sink.status(null);}
                    lastTimestamp=ts;
                    // Use camera monotonic time when available, tolerate vendor zero timestamps.
                    sink.frame(img,rot,ts>0?ts/1000000L:now);
                }
            } catch(RuntimeException e){recover("Camera frame unavailable",e);}
        },loop);
        cameras.openCamera(id,new CameraDevice.StateCallback(){
            @Override public void onOpened(CameraDevice device){
                if(!current(sessionId)){device.close();return;}
                camera=device;
                try {
                    device.createCaptureSession(Collections.singletonList(reader.getSurface()),new CameraCaptureSession.StateCallback(){
                        public void onConfigured(CameraCaptureSession active){
                            if(!current(sessionId)){active.close();return;}
                            session=active;
                            try { begin(); }
                            catch(Exception e){recover("Cannot start camera",e);}
                        }
                        public void onConfigureFailed(CameraCaptureSession s){
                            if(current(sessionId))recover("Camera format unavailable",null);
                        }
                    },loop);
                } catch(Exception e){recover("Cannot open camera",e);}
            }
            @Override public void onDisconnected(CameraDevice d){
                d.close();if(current(sessionId))recover("Camera disconnected",null);
            }
            @Override public void onError(CameraDevice d,int code){
                d.close();if(current(sessionId))recover("Camera unavailable ("+code+")",null);
            }
        },loop);
    }
    private void begin() throws CameraAccessException {
        CaptureRequest.Builder request=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        request.addTarget(reader.getSurface());
        int[] focus=info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        if(focus!=null)for(int mode:focus)if(mode==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO){
            request.set(CaptureRequest.CONTROL_AF_MODE,mode);break;
        }
        Range<Integer>[] rates=info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if(rates!=null){
            Range<Integer> chosen=null;
            for(Range<Integer> r:rates)if(r.getUpper()==30 &&
                (chosen==null || r.getLower()>chosen.getLower()))chosen=r;
            if(chosen!=null)request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,chosen);
        }
        session.setRepeatingRequest(request.build(),null,loop);
    }
    void renderFailed(){
        final int id=cycle;
        loop.post(()->{if(current(id))recover("Repeated render errors",null);});
    }
    private void disconnect(){
        ++cycle;
        loop.removeCallbacks(watchdog);
        loop.removeCallbacks(retry);
        CameraCaptureSession s=session;session=null;
        CameraDevice device=camera;camera=null;
        ImageReader old=reader;reader=null;
        if(old!=null)try{old.setOnImageAvailableListener(null,null);}catch(RuntimeException ignored){}
        if(s!=null)try{s.close();}catch(RuntimeException ignored){}
        if(device!=null)try{device.close();}catch(RuntimeException ignored){}
        if(old!=null)try{old.close();}catch(RuntimeException ignored){}
    }
    @Override public void close(){
        if(closed)return;
        closed=true;
        disconnect();
    }
}
