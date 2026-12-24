package com.interfaz.roadview;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.function.Consumer;

/** One read-only pass. All Surface, EGL and DVR operations run on the same worker. */
final class Cc4Scanner implements AutoCloseable {
    interface Listener {
        void started(int channel);
        void done(Result result);
        void finished();
    }

    static final class Result {
        final int channel,frames,fresh,green,blank,repeatedTimes;
        final long elapsedMs;
        final String status,signals;
        final Bitmap preview;
        Result(int channel,Samples samples,long elapsedMs,String status,String signals){
            this.channel=channel;this.elapsedMs=elapsedMs;this.status=status;this.signals=signals;
            frames=samples.frames;fresh=samples.seen.size();green=samples.green;blank=samples.blank;
            repeatedTimes=samples.repeatedTimes;preview=samples.preview;
        }
        boolean live(){return "Live".equals(status);}
    }

    private static final int WIDTH=1280,HEIGHT=720;
    private final Context app;
    private final Listener listener;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final CameraSource.PreviewFactory factory;
    private final long timeoutMs;
    private Handler capture;
    private volatile boolean closed,complete;
    private int[] channels;
    private int next;
    private Probe active;

    Cc4Scanner(Context context,Listener listener){this(context,listener,null,6500);}
    Cc4Scanner(Context context,Listener listener,CameraSource.PreviewFactory factory,long timeoutMs){
        this.app=context.getApplicationContext();this.listener=listener;
        this.factory=factory;this.timeoutMs=timeoutMs;
    }

    void start(){start(5,0,1,2,3,7);}
    synchronized void start(int... requested){
        if(closed || capture!=null)return;
        if(requested==null || requested.length==0 || requested.length>12)
            throw new IllegalArgumentException("Expected 1 to 12 DVR channels");
        int[] order=requested.clone();
        HashSet<Integer> unique=new HashSet<>();
        for(int channel:order)if(!Cc4Dvr.selectable(channel) || !unique.add(channel))
            throw new IllegalArgumentException("Invalid or repeated DVR channel "+channel);
        channels=order;
        HandlerThread thread=new HandlerThread("RoadView camera check");
        thread.start();
        capture=new Handler(thread.getLooper());
        capture.post(this::advance);
    }

    private void advance(){
        if(closed)return;
        if(next==channels.length){
            complete=true;
            capture.getLooper().quitSafely();
            main.post(()->{if(!closed)listener.finished();});
            return;
        }
        active=new Probe(channels[next++]);
        active.open();
    }
    @Override public synchronized void close(){
        if(closed)return;
        closed=true;
        main.removeCallbacksAndMessages(null);
        if(capture!=null && !complete)capture.postAtFrontOfQueue(()->{
            if(active!=null)active.release();
            capture.getLooper().quitSafely();
        });
    }

    private final class Probe {
        final int channel;
        final Samples samples=new Samples();
        final long start=SystemClock.elapsedRealtime();
        final Runnable timeout=()->finish(samples.timeoutStatus());
        CameraTexture texture;
        Cc4Dvr dvr;
        Runnable stop;
        Probe(int channel){this.channel=channel;}
        void open(){
            main.post(()->{if(!closed)listener.started(channel);});
            capture.postDelayed(timeout,timeoutMs);
            try{
                texture=new CameraTexture(WIDTH,HEIGHT,capture,this::frame);
                if(closed)return;
                Consumer<String> failure=reason->{if(!closed && !complete)capture.post(()->finish(reason));};
                if(factory!=null)stop=factory.open(channel,texture.surface(),failure);
                else{
                    dvr=new Cc4Dvr(app,capture);
                    stop=dvr::close;
                    dvr.start(channel,texture.surface(),failure);
                }
            }catch(RuntimeException e){finish("Cannot open preview");}
        }
        void frame(){
            if(closed || active!=this)return;
            try{
                long timestamp=texture.latch();
                if(samples.observe(texture.read(LensSettings.ORIGINAL),timestamp,SystemClock.elapsedRealtime()))
                    finish("Live");
            }catch(RuntimeException e){finish("Preview unavailable");}
        }
        void finish(String status){
            if(closed || active!=this)return;
            Result result=new Result(channel,samples,SystemClock.elapsedRealtime()-start,status,
                    dvr==null?"unavailable":dvr.signals());
            release();
            main.post(()->{
                if(closed)return;
                listener.done(result);
                if(!closed)capture.post(Cc4Scanner.this::advance);
            });
        }
        void release(){
            active=null;
            capture.removeCallbacks(timeout);
            // Cc4Dvr retains its ownership guard until the matching stop is acknowledged.
            try{if(stop!=null)stop.run();}catch(RuntimeException e){Log.w("RoadView","Stop DVR check",e);}
            try{if(texture!=null)texture.close();}catch(RuntimeException e){Log.w("RoadView","Release check texture",e);}
        }
    }

    static final class Samples {
        final HashSet<Long> seen=new HashSet<>();
        int frames,green,blank,repeatedTimes;
        long lastTimestamp,firstFresh;
        Bitmap preview;
        String timeoutStatus(){
            if(frames==0)return "No frames";
            if(!seen.isEmpty())return seen.size()==1?"Still image":"Unstable image";
            return green>blank?"Green signal":"Blank image";
        }
        // Timestamp reuse is diagnostic only. Check the same 40 x 24 RGB grid
        // as the live preview, counting distinct images rather than callbacks.
        boolean observe(ByteBuffer rgba,long timestamp,long now){
            if(frames++>0 && timestamp==lastTimestamp)repeatedTimes++;
            lastTimestamp=timestamp;
            int greens=0,min=255,max=0;
            long key=1;
            for(int y=HEIGHT/48;y<HEIGHT;y+=HEIGHT/24)for(int x=WIDTH/80;x<WIDTH;x+=WIDTH/40){
                int rgb=rgb(rgba,x,y),r=rgb>>16,g=(rgb>>8)&255,b=rgb&255;
                if(r<=14 && b<=14 && g>=95)greens++;
                int light=(r+2*g+b)/4;
                min=Math.min(min,light);max=Math.max(max,light);
                key=key*1099511628211L^rgb;
            }
            if(greens>40*24*9/10){green++;return false;}
            if(max-min<8){blank++;return false;}
            if(!seen.add(key))return false;
            if(seen.size()==1)firstFresh=now;
            boolean live=seen.size()>=3 && now-firstFresh>=300;
            if(preview==null || live){
                int[] pixels=new int[WIDTH*HEIGHT/16];
                int i=0;
                for(int y=2;y<HEIGHT;y+=4)for(int x=2;x<WIDTH;x+=4)
                    pixels[i++]=0xff000000|rgb(rgba,x,y);
                preview=Bitmap.createBitmap(pixels,WIDTH/4,HEIGHT/4,Bitmap.Config.ARGB_8888);
            }
            return live;
        }
        private static int rgb(ByteBuffer frame,int x,int y){
            int p=(y*WIDTH+x)*4;
            return ((frame.get(p)&255)<<16)|((frame.get(p+1)&255)<<8)|(frame.get(p+2)&255);
        }
    }
}
