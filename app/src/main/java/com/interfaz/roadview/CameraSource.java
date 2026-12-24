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
import android.os.Looper;
import android.os.SystemClock;
import android.util.*;
import android.view.Display;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Arrays;

final class CameraSource implements Source {
    private final CameraManager cameras;
    private final Context app;
    private final Cc4Input selected;
    private final String phoneId;
    private final int setupChannel;
    private final boolean setup;
    private String phoneLabel;
    private boolean selfie;
    interface PreviewFactory {
        Runnable open(int channel,Surface surface,java.util.function.Consumer<String> failure);
    }
    private final PreviewFactory previewFactory;
    private Runnable closePreview;
    private final CameraAssignments assignments;
    private Cc4Input route;
    private Cc4Dvr dvr;
    private FrontPreview shared;
    private Size fixedSize;
    private String fixedId;
    private boolean useAndroidFallback,phoneYuv,canRetryYuv;
    private volatile LensSettings framing;
    private LensSettings applied;
    void setFraming(LensSettings value){framing=value;}
    // Called while the render worker owns the buffer. The next readback
    // cannot update applied until that worker returns it.
    boolean wideSide(){
        return (selected==Cc4Input.LEFT || selected==Cc4Input.RIGHT)
                && applied.fullFrame && applied.zoom<=1.1f;
    }
    private final Display display;
    private final Handler loop,frames;
    private final HandlerThread capture;
    private final boolean cc4;
    private final Sink sink;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private final Object readerLock=new Object();
    private CameraTexture texture;
    private Surface target;
    private volatile boolean closed,waiting;
    private volatile int cycle;
    private boolean streaming,busy,pending;
    private int failures,validFrames,badFrames,pendingOpens;
    private int duplicates,greenFrames,repeatedTimes;
    private long openedAt;
    private boolean front(){
        return route==Cc4Input.FRONT;
    }
    // A black placeholder is a renderable frame. Give the decoder its full
    // startup window until multiple distinct frames have reached the display.
    static boolean warmingUp(int fresh,long uptime){
        return fresh<3 && uptime<6500;
    }
    static boolean exhausted(int fresh,int retries){
        return fresh<45 && retries>=2;
    }
    private int channel(){
        return setup?setupChannel:assignments.resolve(route);
    }
    private String routeName(){
        if(!cc4 && phoneLabel!=null)return phoneLabel;
        if(setupChannel>=0)return "DVR "+setupChannel;
        return route.channel<0?route.label:route.label+"  \u00b7  DVR "+channel();
    }
    private void report(String state){
        if(setup || route==null || (route!=Cc4Input.AVM_FRONT && !front()))return;
        String signals=dvr!=null?dvr.signals():"unavailable";
        String text=routeName()+"  \u00b7  AR "+Cc4Input.formatName(assignments.front)
                +"\nDVR signal at start  \u00b7  "+signals
                +"\n"+state+"  \u00b7  "+validFrames+" fresh  /  "+duplicates+" duplicate"
                +"\n"+greenFrames+" green  /  "+repeatedTimes+" repeated timestamps";
        sink.cameraDetails(route,text);
    }
    private long lastTimestamp,latchedAt,submittedAt;
    private volatile long lastFrame;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private volatile boolean stale;
    // The camera provider can spend several seconds draining a dead device.
    // Flag the stale image independently of both capture and rendering.
    private final Runnable freshness=new Runnable(){
        @Override public void run(){
            if(closed)return;
            if(!waiting && lastFrame>0 && !stale && SystemClock.elapsedRealtime()-lastFrame>1250){
                stale=true;
                sink.cameraInterrupted("Camera interrupted");
            }
            ui.postDelayed(this,250);
        }
    };
    private final Runnable watchdog=this::watch;
    private final Runnable retry=this::attempt;
    private void watch(){
        if(closed || waiting)return;
        long now=SystemClock.elapsedRealtime(),elapsed=now-lastFrame;
        if(elapsed>(streaming?2200:6500) && !(front() && warmingUp(validFrames,now-openedAt))){
            Log.w("RoadView","Last input "+(now-latchedAt)+" ms ago, render busy="+busy);
            String reason=busy?"Preview render stalled":badFrames>=5 && greenFrames>0?"Invalid green camera frames":
                    duplicates>0 && now-latchedAt<1250?"Repeated image":"No fresh frame";
            recover(reason,null);return;
        }
        loop.postDelayed(watchdog,400);
    }
    private void attempt(){
        if(closed)return;
        waiting=false;
        try{open();}
        catch(SecurityException e){
            if(route!=null && route!=Cc4Input.ANDROID)recover("Camera access denied.",e);
            else{sink.status("Camera permission is required.");close();}
        }
        catch(Exception e){recover("Camera unavailable",e);}
    }
    private boolean current(int id){ return id==cycle && !closed && !waiting; }
    private void recover(String why,Exception error){
        if(closed || waiting)return;
        Log.w("RoadView",route+": "+why,error);
        waiting=true;
        boolean hadFrames=streaming;
        // A test is tied to one input. A failed manual selection must remain
        // visible so the user can reconnect that device or pick another one.
        // Allow one format retry on the same camera if PRIVATE did not work.
        if((setup || phoneId!=null) && !(canRetryYuv && !hadFrames && failures==0)){
            sink.cameraInterrupted(why+(setup?"":"  \u00b7  Tap Camera to retry"));
            close();
            return;
        }
        // Some Camera2 implementations list PRIVATE streams but cannot configure
        // or sample them. Fall back once per phone session, preserving the crop.
        if(!cc4 && canRetryYuv){
            phoneYuv=true;
            Log.i("RoadView","Retrying phone preview with YUV");
        }
        report(why);
        sink.cameraInterrupted("Reconnecting camera");
        disconnect();
        frames.post(()->{if(!closed)sink.reset();});
        if(route!=Cc4Input.ANDROID && (!hadFrames || (front() && exhausted(validFrames,failures)))){
            // Never replace a manually selected view with a different camera.
            if(selected!=Cc4Input.AUTO){
                sink.status(routeName()+"\n"+why+"  \u00b7  Tap the source to retry");
                return;
            }
            useAndroidFallback=true;
        }
        if(hadFrames && selected==Cc4Input.AUTO && useAndroidFallback && validFrames>=45)
            useAndroidFallback=false;
        int delay=Math.min(12000,450<<Math.min(failures++,5));
        sink.status(useAndroidFallback?"Opening Android camera":front()?routeName()+"\n"+why+"  \u00b7  Retry "+failures:
                "Reconnecting camera  /  "+failures);
        loop.postDelayed(retry,delay);
    }
    private CameraCharacteristics info;
    private int sensor;
    CameraSource(Context context, Display display, Handler handler, Sink sink,boolean cc4,Cc4Input selected) {
        this(context,display,handler,sink,cc4,selected,null);
    }
    CameraSource(Context context,Display display,Handler handler,Sink sink,boolean cc4,Cc4Input selected,
                 PreviewFactory previewFactory){
        this(context,display,handler,sink,cc4,selected,previewFactory,
                cc4?null:PhoneCameras.selected(context),-1,null);
    }
    // The setup editor opens the chosen physical input without changing the
    // active profile. It owns this source from start() until close().
    static CameraSource forSetup(Context context,Display display,Handler handler,Sink sink,
                                 String phoneId,int dvrChannel,LensSettings initial){
        boolean dvr=dvrChannel>=0;
        if(initial==null || (dvr?!Cc4Dvr.selectable(dvrChannel):phoneId==null))
            throw new IllegalArgumentException("Select a camera for preview");
        return new CameraSource(context,display,handler,sink,dvr,
                dvr?Cc4Input.FRONT:Cc4Input.ANDROID,null,dvr?null:phoneId,dvrChannel,initial);
    }
    private CameraSource(Context context,Display display,Handler handler,Sink sink,boolean cc4,Cc4Input selected,
                         PreviewFactory previewFactory,String phoneId,int setupChannel,LensSettings initial){
        this.app=context.getApplicationContext();
        this.previewFactory=previewFactory;
        this.phoneId=phoneId;
        this.setupChannel=setupChannel;
        setup=initial!=null;
        assignments=cc4 && !setup?new CameraAssignments(app):null;
        this.selected=cc4?selected:Cc4Input.ANDROID;
        applied=framing=setup?initial:cc4?LensSettings.load(context,selected):LensSettings.loadPhone(context,phoneId);
        this.display=display;
        this.sink=sink;
        cameras=context.getSystemService(CameraManager.class);
        this.cc4=cc4;frames=handler;
        capture=new HandlerThread("RoadView camera");
        capture.start();
        loop=new Handler(capture.getLooper());
    }
    // Auto prefers the primary rear camera at its native 1x zoom. A saved
    // manual ID must match exactly, including front and external cameras.
    private String mainCamera() throws CameraAccessException {
        String best=null;
        double bestScore=Double.POSITIVE_INFINITY;
        for(String id:cameras.getCameraIdList()) {
            if(phoneId!=null && !phoneId.equals(id))continue;
            CameraCharacteristics c=cameras.getCameraCharacteristics(id);
            if(phoneId==null && !Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK)
                    .equals(c.get(CameraCharacteristics.LENS_FACING)))continue;
            StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(!PhoneCameras.supports(map,!cc4))continue;
            if(phoneId!=null){info=c;return id;}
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
    private static boolean available(Size[] sizes){return sizes!=null && sizes.length>0;}
    private double cost(Size size){
        int w=size.getWidth(),h=size.getHeight();
        return Math.abs(w-1280)+Math.abs(h-720)+1600*Math.abs((double)w/h-16./9.)+(w>1920?3000:0);
    }
    @Override public void start(){if(cc4)ui.post(freshness);loop.post(retry);}
    private void openPreview(int id){
        sensor=0;
        texture=new CameraTexture(1280,720,loop,()->textureFrame(id,1280,720));
        target=texture.surface();
        Log.i("RoadView","CC4 "+routeName()+" 1280x720 texture");
        java.util.function.Consumer<String> failed=reason->{
            if(current(id))recover(reason,null);
        };
        if(route==Cc4Input.SHARED){
            shared=new FrontPreview(app,loop,target,failed);
            shared.start();
        }else if(previewFactory!=null){
            closePreview=previewFactory.open(channel(),target,failed);
        }else{
            dvr=new Cc4Dvr(app,loop);
            dvr.start(channel(),target,failed);
        }
    }
    @SuppressLint("MissingPermission")
    private void open() throws Exception {
        int sessionId=++cycle;
        streaming=busy=pending=false;badFrames=0;
        validFrames=0;lastTimestamp=-1;canRetryYuv=false;
        stale=false;
        duplicates=greenFrames=repeatedTimes=0;
        openedAt=latchedAt=lastFrame=SystemClock.elapsedRealtime();
        submittedAt=0;
        loop.postDelayed(watchdog,400);
        route=selected==Cc4Input.AUTO && !useAndroidFallback?assignments.automatic(Cc4Input.cockpitVersion(app)):
                useAndroidFallback?Cc4Input.ANDROID:selected;
        report("Opening");
        if(route!=Cc4Input.ANDROID){openPreview(sessionId);return;}
        String id=mainCamera();
        if(id==null && phoneId!=null){recover("Selected camera unavailable",null);return;}
        if(id==null)throw new IllegalStateException("Rear camera unavailable.");
        if(!cc4){
            phoneLabel=PhoneCameras.label(id,info);
            selfie=Integer.valueOf(CameraCharacteristics.LENS_FACING_FRONT)
                    .equals(info.get(CameraCharacteristics.LENS_FACING));
        }
        if(fixedId!=null && !fixedId.equals(id))throw new IllegalStateException("Waiting for camera "+fixedId);
        StreamConfigurationMap map=info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        // CC4's CPU YUV planes can be displaced by 48 chroma rows. A provider
        // restart must reopen the same texture, never rotate through YUV or 4:3.
        Size[] textures=map.getOutputSizes(SurfaceTexture.class);
        Size[] yuv=cc4?null:map.getOutputSizes(ImageFormat.YUV_420_888);
        boolean useTexture=cc4 || (available(textures) && (!phoneYuv || !available(yuv)));
        canRetryYuv=useTexture && available(yuv);
        Size[] sizes=useTexture?textures:yuv;
        if(sizes==null || sizes.length==0)throw new IllegalStateException("No supported camera resolution");
        Size size=Arrays.stream(sizes).min((a,b)->Double.compare(cost(a),cost(b))).get();
        if(cc4){
            if(fixedSize==null){fixedSize=size;fixedId=id;}
            size=fixedSize;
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
            reader.setOnImageAvailableListener(new PhoneFrames(sessionId),frames);
            target=reader.getSurface();
        }
        cameras.openCamera(id,new CameraDevice.StateCallback(){
            boolean opening=true;
            private void openFinished(){
                if(opening){opening=false;--pendingOpens;}
                if(closed && pendingOpens==0)capture.quitSafely();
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
    private int rotation(){
        return route==Cc4Input.ANDROID?PhoneCameras.rotation(sensor,display.getRotation(),selfie):0;
    }
    // The YUV callback and native plane reader share the render worker. Keep
    // timestamp state local to the reader, independent of a reconnect in progress.
    private final class PhoneFrames implements ImageReader.OnImageAvailableListener {
        private final int id;
        private long previous=-1,firstRepeated;
        PhoneFrames(int id){this.id=id;}
        @Override public void onImageAvailable(ImageReader input){
            synchronized(readerLock){read(input);}
        }
        private void read(ImageReader input){
            if(!current(id))return;
            try(Image img=input.acquireLatestImage()){
                if(img==null || !current(id))return;
                long now=SystemClock.elapsedRealtime(),ts=img.getTimestamp();
                if(ts>0 && ts==previous){
                    if(firstRepeated==0)firstRepeated=now;
                    if(now-firstRepeated>2600){loop.post(()->{if(current(id))recover("Stalled camera timestamps",null);});return;}
                }else firstRepeated=0;
                previous=ts;
                int rot=rotation();
                LensSettings crop=framing;
                if(crop.zoom>1)img.setCropRect(crop.yuvCrop(img.getCropRect(),rot));
                if(applied!=crop){applied=crop;sink.reset();}
                int result=sink.frame(img,rot,ts<=0?now:ts/1000000L);
                loop.post(()->presented(id,result));
            }catch(RuntimeException e){loop.post(()->{if(current(id))recover("Camera frame unavailable",e);});}
        }
    }

    // At most one buffer is borrowed by the render worker. During inference
    // pressure, acquire the latest texture instead of queuing historical frames.
    private void textureFrame(int id,int width,int height){
        if(!current(id))return;
        try{
            long ts=texture.latch();
            if(shared!=null)shared.request();
            if(!current(id))return;
            if(ts>0 && ts==lastTimestamp){
                // A DVR producer may reuse a presentation timestamp. Native
                // CameraHealth checks the actual pixels before reporting life.
                if(route.channel<0)return;
                ++repeatedTimes;
            }
            lastTimestamp=ts;
            latchedAt=SystemClock.elapsedRealtime();
            pending=true;
            if(!busy)readLatest(id,width,height);
        }catch(RuntimeException e){recover("Preview texture unavailable",e);}
    }
    private void readLatest(int id,int width,int height){
        pending=false;
        try{
            LensSettings currentFrame=framing;
            int rot=rotation();
            ByteBuffer rgba=texture.read(currentFrame,rot);
            if(applied!=currentFrame){
                applied=currentFrame;
                frames.post(()->{if(current(id))sink.reset();});
            }
            submittedAt=latchedAt;
            submitTexture(id,rgba,width,height,rot);
        }catch(RuntimeException e){recover("Preview readback unavailable",e);}
    }
    void submitTexture(int id,ByteBuffer rgba,int width,int height){
        submitTexture(id,rgba,width,height,rotation());
    }
    private void submitTexture(int id,ByteBuffer rgba,int width,int height,int rot){
        if(!current(id) || busy)return;
        long now=submittedAt>0?submittedAt:SystemClock.elapsedRealtime();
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
                if(current(id) && pending)readLatest(id,width,height);
            });
        });
    }
    private void presented(int id,int result){
        if(!current(id))return;
        if(result==-4){++duplicates;return;}
        if(result<=0){
            if(result==-3)++greenFrames;
            if(++badFrames>=5 && !(front() && result==-3 && warmingUp(validFrames,SystemClock.elapsedRealtime()-openedAt)))
                recover(result==-3?"Invalid green camera frames":"Repeated render errors",null);
            return;
        }
        badFrames=0;lastFrame=SystemClock.elapsedRealtime();
        if(!streaming){
            if(failures>0)Log.i("RoadView","Camera resumed after retry");
            Log.i("RoadView","First frame: "+route.label);
            sink.cameraRoute(routeName());
        }
        if(stale || (!streaming && failures>0)){stale=false;sink.status(null);}
        streaming=true;
        if(++validFrames>=45)failures=0;
        if(validFrames==1 || validFrames==3 || validFrames%45==0)report("Receiving");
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
        if(shared!=null){shared.close();shared=null;}
        if(closePreview!=null){closePreview.run();closePreview=null;}
        if(dvr!=null){dvr.close();dvr=null;}
        if(old!=null)try{old.setOnImageAvailableListener(null,null);}catch(RuntimeException ignored){}
        if(s!=null)try{s.close();}catch(RuntimeException ignored){}
        if(device!=null)try{device.close();}catch(RuntimeException ignored){}
        if(previous!=null)try{previous.close();}catch(RuntimeException e){Log.w("RoadView","Release preview",e);}
        // Do not queue teardown on a frame handler that the editor may have
        // stopped. Wait for any borrowed planes to be returned first.
        if(old!=null)synchronized(readerLock){old.close();}
    }
    // Called after close() on the rendering worker. The capture queue owns
    // disconnect(), so a scan must wait for that queue, not just the worker.
    synchronized void afterRelease(Runnable ready){
        if(!loop.post(()->ui.post(ready)))ui.post(ready);
    }
    @Override public synchronized void close(){
        if(closed)return;
        closed=true;
        ui.removeCallbacks(freshness);
        loop.post(()->{
            disconnect();
            // A late onOpened still needs its handler to close the stale device.
            if(pendingOpens==0)capture.quitSafely();
            else loop.postDelayed(capture::quitSafely,8000);
        });
    }
}
