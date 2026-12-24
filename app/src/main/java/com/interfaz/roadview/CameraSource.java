package com.interfaz.roadview;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.*;
import android.view.Display;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Arrays;

final class CameraSource implements Source {
    private final CameraManager cameras;
    private final Display display;
    private final Handler loop,frames;
    private final HandlerThread capture;
    private final boolean cc4;
    private final Sink sink;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private CameraTexture texture;
    private Surface target;
    private volatile boolean closed,waiting;
    private volatile int cycle;
    private boolean streaming,busy,pending;
    private int failures,validFrames,streamIndex,badFrames,pendingOpens;
    private long lastFrame,lastTimestamp,firstRepeated;
    private final Runnable watchdog=this::watch;
    private final Runnable retry=this::attempt;
    private void watch(){
        if(closed || waiting)return;
        final long elapsed=SystemClock.elapsedRealtime()-lastFrame;
        if(elapsed>(streaming?2600:6500)){recover("No fresh camera frame for "+elapsed+" ms",null);return;}
        loop.postDelayed(watchdog,400);
    }
    private void attempt(){
        if(closed)return;
        waiting=false;
        try{open();}
        catch(SecurityException e){sink.status("Camera permission is required.");close();}
        catch(Exception e){recover("Camera unavailable",e);}
    }
    private boolean current(int id){ return id==cycle && !closed && !waiting; }
    private void recover(String why,Exception error){
        if(closed || waiting)return;
        Log.w("RoadView",why,error);
        waiting=true;
        disconnect();
        if(cc4)streamIndex=(streamIndex+1)%4;
        frames.post(()->{if(!closed)sink.reset();});
        int delay=Math.min(12000,450<<Math.min(failures++,5));
        sink.status("Reconnecting camera  /  "+failures);
        loop.postDelayed(retry,delay);
    }
    private CameraCharacteristics info;
    private int sensor;
    CameraSource(Context context, Display display, Handler handler, Sink sink,boolean cc4) {
        this.display=display;
        this.sink=sink;
        cameras=context.getSystemService(CameraManager.class);
        this.cc4=cc4;frames=handler;
        if(cc4){
            capture=new HandlerThread("RoadView camera");
            capture.start();
            loop=new Handler(capture.getLooper());
        }else{capture=null;loop=frames;}
    }
    // Prefer the primary back-facing logical camera at its native 1x zoom.
    private String mainCamera() throws CameraAccessException {
        String best=null;
        double bestScore=Double.POSITIVE_INFINITY;
        for(String id:cameras.getCameraIdList()) {
            CameraCharacteristics c=cameras.getCameraCharacteristics(id);
            if(!Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK).equals(c.get(CameraCharacteristics.LENS_FACING))) continue;
            StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(map==null || (map.getOutputSizes(ImageFormat.YUV_420_888)==null &&
                    (!cc4 || map.getOutputSizes(SurfaceTexture.class)==null)))continue;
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
    @Override public void start(){loop.post(retry);}
    @SuppressLint("MissingPermission")
    private void open() throws Exception {
        int sessionId=++cycle;
        streaming=busy=pending=false;badFrames=0;
        validFrames=0;lastTimestamp=-1;firstRepeated=0;
        lastFrame=SystemClock.elapsedRealtime();
        loop.postDelayed(watchdog,400);
        String id=mainCamera();
        if(id==null)throw new IllegalStateException("Rear camera unavailable.");
        StreamConfigurationMap map=info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        // The CC4 advertises both preview textures and CPU YUV. Try the other
        // stream first on failure, then a smaller supported size for each.
        boolean useTexture=cc4 && (streamIndex&1)==0;
        Size[] sizes=useTexture?map.getOutputSizes(SurfaceTexture.class):map.getOutputSizes(ImageFormat.YUV_420_888);
        if(sizes==null || sizes.length==0)throw new IllegalStateException("No supported camera resolution");
        Size size=Arrays.stream(sizes).min((a,b)->Double.compare(cost(a),cost(b))).get();
        if(cc4 && streamIndex>=2){
            int width=size.getWidth();
            size=Arrays.stream(sizes).filter(s->s.getWidth()<width && s.getWidth()>=640 && s.getHeight()>=480)
                    .min((a,b)->Double.compare(cost(a),cost(b))).orElse(size);
        }
        Integer angle=info.get(CameraCharacteristics.SENSOR_ORIENTATION);
        sensor=angle==null?90:angle;
        int width=size.getWidth(),height=size.getHeight();
        Log.i("RoadView","Camera "+id+" "+size+" sensor "+sensor+(useTexture?" texture":" YUV"));
        if(useTexture){
            texture=new CameraTexture(width,height,loop,()->textureFrame(sessionId,width,height));
            target=texture.surface();
        }else{
            reader=ImageReader.newInstance(width,height,ImageFormat.YUV_420_888,3);
            reader.setOnImageAvailableListener(r->yuvFrame(sessionId,r),frames);
            target=reader.getSurface();
        }
        cameras.openCamera(id,new CameraDevice.StateCallback(){
            boolean opening=true;
            private void openFinished(){
                if(opening){opening=false;--pendingOpens;}
                if(closed && capture!=null && pendingOpens==0)capture.quitSafely();
            }
            @Override public void onOpened(CameraDevice device){
                openFinished();
                if(!current(sessionId)){device.close();return;}
                camera=device;
                try {
                    device.createCaptureSession(Collections.singletonList(target),new CameraCaptureSession.StateCallback(){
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
                openFinished();
                d.close();if(current(sessionId))recover("Camera disconnected",null);
            }
            @Override public void onError(CameraDevice d,int code){
                openFinished();
                d.close();if(current(sessionId))recover("Camera unavailable ("+code+")",null);
            }
        },loop);
        ++pendingOpens;
    }
    private int rotation(){return (sensor-display.getRotation()*90+360)%360;}
    private void yuvFrame(int id,ImageReader input){
        if(!current(id))return;
        try(Image img=input.acquireLatestImage()){
            if(img==null || !current(id))return;
            long now=SystemClock.elapsedRealtime(),ts=img.getTimestamp();
            if(!cc4){
                if(ts>0 && ts==lastTimestamp){
                    if(firstRepeated==0)firstRepeated=now;
                    if(now-firstRepeated>2600){loop.post(()->{if(current(id))recover("Stalled camera timestamps",null);});return;}
                }else firstRepeated=0;
                lastTimestamp=ts;
            }
            int result=sink.frame(img,rotation(),cc4 || ts<=0?now:ts/1000000L);
            loop.post(()->presented(id,result));
        }catch(RuntimeException e){loop.post(()->{if(current(id))recover("Camera frame unavailable",e);});}
    }

    // At most one buffer is borrowed by the render worker. During inference
    // pressure, acquire the latest texture instead of queuing historical frames.
    private void textureFrame(int id,int width,int height){
        if(!current(id))return;
        if(busy){pending=true;return;}
        try{
            submitTexture(id,texture.read(),width,height);
        }catch(RuntimeException e){recover("Preview texture unavailable",e);}
    }
    void submitTexture(int id,ByteBuffer rgba,int width,int height){
        if(!current(id) || busy)return;
        int rot=rotation();
        long now=SystemClock.elapsedRealtime();
        busy=true;
        frames.post(()->{
            if(!current(id))return;
            int rendered;
            try{rendered=sink.texture(rgba,width,height,rot,now);}
            catch(RuntimeException error){Log.w("RoadView","Preview unavailable",error);rendered=-1;}
            int result=rendered;
            loop.post(()->{
                if(!current(id))return;
                busy=false;
                presented(id,result);
                if(pending){pending=false;textureFrame(id,width,height);}
            });
        });
    }
    private void presented(int id,int result){
        if(!current(id))return;
        if(result==-4)return; // A duplicate must not feed the watchdog.
        if(result<=0){
            if(++badFrames>=5)recover(result==-3?"Invalid green camera frames":"Repeated render errors",null);
            return;
        }
        badFrames=0;lastFrame=SystemClock.elapsedRealtime();
        if(!streaming && failures>0){Log.i("RoadView","Camera resumed after retry");sink.status(null);}
        streaming=true;
        if(++validFrames>=45)failures=0;
    }
    private void begin() throws CameraAccessException {
        CaptureRequest.Builder request=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        request.addTarget(target);
        // CC4 AHD input runs near 25 fps even with 30 advertised. Keep the
        // vendor preview defaults instead of imposing a fixed frame rate.
        if(!cc4)configurePhone(request);
        session.setRepeatingRequest(request.build(),null,loop);
    }
    private void configurePhone(CaptureRequest.Builder request){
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
    }
    private void disconnect(){
        ++cycle;
        loop.removeCallbacks(watchdog);
        loop.removeCallbacks(retry);
        CameraCaptureSession s=session;session=null;
        CameraDevice device=camera;camera=null;
        ImageReader old=reader;reader=null;
        CameraTexture previous=texture;texture=null;target=null;
        if(old!=null)try{old.setOnImageAvailableListener(null,null);}catch(RuntimeException ignored){}
        if(s!=null)try{s.close();}catch(RuntimeException ignored){}
        if(device!=null)try{device.close();}catch(RuntimeException ignored){}
        if(previous!=null)try{previous.close();}catch(RuntimeException e){Log.w("RoadView","Release preview",e);}
        // No ImageReader.close while JNI may still be reading its planes.
        if(old!=null && !frames.post(old::close))old.close();
    }
    @Override public void close(){
        if(closed)return;
        closed=true;
        if(capture==null)disconnect();
        else loop.post(()->{
            disconnect();
            // A late onOpened still needs its handler to close the stale device.
            if(pendingOpens==0)capture.quitSafely();
            else loop.postDelayed(capture::quitSafely,8000);
        });
    }
}
