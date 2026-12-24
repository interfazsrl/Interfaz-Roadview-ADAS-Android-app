package com.interfaz.roadview;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.media.Image;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.EnumMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Emulator only. Drive the real camera handler and EGL readback with a synthetic DVR. */
final class FrontFeedTest implements Source.Sink {
    private final LinkedBlockingQueue<Integer> samples=new LinkedBlockingQueue<>();
    private final AtomicInteger opens=new AtomicInteger(),closes=new AtomicInteger();
    private final CountDownLatch opened=new CountDownLatch(1),released=new CountDownLatch(1);
    private Surface target;
    private int channel,previous=-1;
    private volatile String status;

    @Override public int texture(ByteBuffer rgba,int width,int height,int rotation,long ms){
        // Uniform frames make one pixel enough to model CameraHealth's duplicate result.
        int red=rgba.get(4*((height/2)*width+width/2))&255;
        int result=red==previous?-4:1;
        previous=red;
        samples.add(red);
        return result;
    }
    @Override public int frame(Image image,int rotation,long ms){return -1;}
    @Override public void status(String text){status=text;}
    @Override public void reset(){}
    @Override public void progress(long position,long duration,boolean paused){}

    private void send(int value)throws InterruptedException{
        if(closes.get()!=0 || opens.get()!=1)throw new AssertionError("Unexpected reconnect during DVR startup");
        Canvas canvas=target.lockCanvas(null);
        try{canvas.drawColor(Color.rgb(value,value,value));}
        finally{target.unlockCanvasAndPost(canvas);}
        Integer actual=samples.poll(2,TimeUnit.SECONDS);
        if(actual==null || Math.abs(actual-value)>2)
            throw new AssertionError("Expected "+value+", received "+actual+" ("+status+")");
    }

    static String run(Context context)throws Exception{
        EnumMap<Cc4Input,Integer> initial=CameraAssignments.read(context);
        EnumMap<Cc4Input,Integer> choices=new EnumMap<>(initial);
        try{
            choices.remove(Cc4Input.FRONT);
            CameraAssignments.save(context,choices);
            checkFeed(context,5);
            choices.put(Cc4Input.FRONT,0);
            CameraAssignments.save(context,choices);
            checkFeed(context,0);
            return "Front DVR startup passed for default 5 and assigned 0 with 3 s of duplicate frames each";
        }finally{CameraAssignments.save(context,initial);}
    }

    private static void checkFeed(Context context,int expected)throws Exception{
        FrontFeedTest test=new FrontFeedTest();
        HandlerThread worker=new HandlerThread("Front feed test");
        worker.start();
        try{
            CameraSource source=new CameraSource(context,null,new Handler(worker.getLooper()),test,true,
                    Cc4Input.FRONT,(channel,surface,failed)->{
                if(test.opens.incrementAndGet()==1){
                    test.channel=channel;
                    test.target=surface;
                    test.opened.countDown();
                }
                return ()->{test.closes.incrementAndGet();test.released.countDown();};
            });
            try{
                source.start();
                if(!test.opened.await(5,TimeUnit.SECONDS) || test.channel!=expected)
                    throw new AssertionError("Expected DVR "+expected+", got "+test.channel);
                test.send(0);
                // Longer than the 2.2 s live stall threshold, shorter than startup grace.
                long until=SystemClock.elapsedRealtime()+3000;
                do{SystemClock.sleep(120);test.send(0);}while(SystemClock.elapsedRealtime()<until);
                for(int value:new int[]{32,96,160,224,64,128})test.send(value);
            }finally{source.close();}
            if(!test.released.await(3,TimeUnit.SECONDS) || test.opens.get()!=1 || test.closes.get()!=1)
                throw new AssertionError("DVR preview did not keep one session through startup");
        }finally{worker.quitSafely();worker.join(3000);}
    }
}
