package com.interfaz.roadview;

import android.graphics.Bitmap;
import android.media.Image;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import java.nio.ByteBuffer;
import java.util.List;

/** Probe one public Camera2 source at a time using the same path as live preview. */
final class PhoneScanner implements AutoCloseable {
    interface Listener {
        void started(String id);
        void result(String id,Bitmap first,String status);
        void finished();
    }
    private final RoadView host;
    private final List<String> ids;
    private final Listener listener;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final HandlerThread thread=new HandlerThread("RoadView phone scan");
    private Handler frames;
    private volatile Probe current;
    private boolean closed;
    private int index;
    PhoneScanner(RoadView host,List<String> ids,Listener listener){
        this.host=host;this.ids=ids;this.listener=listener;
    }
    void start(){
        thread.start();frames=new Handler(thread.getLooper());next();
    }
    private void next(){
        if(closed)return;
        if(index==ids.size()){close();listener.finished();return;}
        current=new Probe(ids.get(index++));
        current.open();
    }
    @Override public void close(){
        if(closed)return;
        closed=true;ui.removeCallbacksAndMessages(null);
        Probe old=current;current=null;
        if(old!=null && old.source!=null)old.source.close();
        thread.quitSafely();
    }
    private final class Probe implements Source.Sink {
        final String id;
        CameraSource source;
        volatile String status="No frames";
        boolean captured;
        final Runnable timeout=()->finish(null);
        Probe(String id){this.id=id;}
        void open(){
            listener.started(id);
            ui.postDelayed(timeout,6500);
            try{
                source=CameraSource.forSetup(host,host.getWindowManager().getDefaultDisplay(),frames,
                        this,id,-1,LensSettings.ORIGINAL);
                source.start();
            }catch(RuntimeException e){status="Camera unavailable";finish(null);}
        }
        private int accept(Bitmap frame){
            int min=255,max=0;
            for(int y=0;y<frame.getHeight();y+=6)for(int x=0;x<frame.getWidth();x+=6){
                int c=frame.getPixel(x,y);
                int light=((c>>16&255)+2*(c>>8&255)+(c&255))/4;
                min=Math.min(min,light);max=Math.max(max,light);
            }
            if(max-min<5){
                status="Blank image";frame.recycle();return 1;
            }
            captured=true;ui.post(()->finish(frame));return 1;
        }
        @Override public int texture(ByteBuffer rgba,int w,int h,int rotation,long ms){
            return captured || current!=this?1:accept(CameraFrame.rgba(rgba,w,h,rotation,320));
        }
        @Override public int frame(Image image,int rotation,long ms){
            return captured || current!=this?1:accept(CameraFrame.yuv(image,rotation,320));
        }
        @Override public void status(String message){
            if(message!=null)status="Preview unavailable";
        }
        @Override public void reset(){}
        @Override public void progress(long position,long duration,boolean paused){}
        private void finish(Bitmap frame){
            if(current!=this || closed)return;
            current=null;ui.removeCallbacks(timeout);
            if(source!=null)source.close();
            listener.result(id,frame,frame==null?status:"Frame received");
            ui.postDelayed(PhoneScanner.this::next,250);
        }
    }
}
