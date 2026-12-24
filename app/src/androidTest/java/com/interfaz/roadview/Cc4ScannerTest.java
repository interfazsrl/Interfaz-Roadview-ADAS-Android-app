package com.interfaz.roadview;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Emulator test. A Canvas replaces the DVR producer, retaining real EGL sampling. */
final class Cc4ScannerTest implements Cc4Scanner.Listener {
    private final CountDownLatch finished=new CountDownLatch(1);
    private final List<Cc4Scanner.Result> results=new ArrayList<>();
    private final List<Integer> starts=new ArrayList<>();
    private int opened,released;
    private boolean wrongThread,overlap;

    private void thread(){wrongThread|=Looper.myLooper()!=Looper.getMainLooper();}
    @Override public void started(int channel){thread();starts.add(channel);}
    @Override public void done(Cc4Scanner.Result result){thread();results.add(result);}
    @Override public void finished(){thread();finished.countDown();}
    private static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}

    private Runnable produce(int channel,Surface surface,Consumer<String> failure){
        overlap|=opened++!=released;
        Handler producer=new Handler(Looper.myLooper());
        if(channel==3){
            failure.accept("Unavailable");
            producer.postDelayed(()->failure.accept("Late failure"),200);
        }else if(channel!=7){
            producer.post(new Runnable(){
                int step;
                @Override public void run(){
                    Canvas canvas=surface.lockCanvas(null);
                    try{
                        canvas.drawColor(channel==1?Color.GREEN:Color.BLACK);
                        if(channel==0 || channel==5){
                            canvas.clipRect(0,0,canvas.getWidth()/2,canvas.getHeight());
                            int value=channel==5?30+step*20:150;
                            canvas.drawColor(Color.rgb(value,value,value));
                        }
                    }finally{surface.unlockCanvasAndPost(canvas);}
                    if(++step<10)producer.postDelayed(this,110);
                }
            });
        }
        return ()->{released++;if(channel!=3)producer.removeCallbacksAndMessages(null);};
    }

    private static void timestamps(){
        Cc4Scanner.Samples samples=new Cc4Scanner.Samples();
        ByteBuffer frame=ByteBuffer.allocate(1280*720*4);
        int[] values={50,100,50,150,200};
        for(int i=0;i<values.length;i++){
            int value=values[i];
            for(int y=15;y<720;y+=30)for(int x=16;x<640;x+=32)
                frame.putInt((y*1280+x)*4,value*0x01010100|255);
            check(samples.observe(frame,123L,i*80L)==(i==4),"Repeated timestamp or duplicate at "+i);
        }
        check(samples.repeatedTimes==4 && samples.seen.size()==4,"Distinct pixels with repeated timestamps");
    }

    private static void cancel(Context context)throws Exception{
        Cc4ScannerTest t=new Cc4ScannerTest();
        CountDownLatch open=new CountDownLatch(1),stop=new CountDownLatch(1);
        Cc4Scanner scanner=new Cc4Scanner(context,t,(channel,surface,failure)->{
            open.countDown();
            return ()->{failure.accept("Late");stop.countDown();};
        },1500);
        try{
            for(int[] bad:new int[][]{{},{5,5},{-1},{12}}){
                try{scanner.start(bad);throw new AssertionError("Invalid channel list accepted");}
                catch(IllegalArgumentException expected){}
            }
            scanner.start(7);
            check(open.await(4,TimeUnit.SECONDS),"Single probe did not start");
        }finally{scanner.close();scanner.close();}
        check(stop.await(3,TimeUnit.SECONDS),"Close did not release the active preview");
        check(!t.finished.await(200,TimeUnit.MILLISECONDS) && t.results.isEmpty(),"Callbacks after cancel");
    }

    static String run(Context context)throws Exception{
        timestamps();
        Cc4ScannerTest t=new Cc4ScannerTest();
        try(Cc4Scanner scanner=new Cc4Scanner(context,t,t::produce,1500)){
            scanner.start();
            check(t.finished.await(16,TimeUnit.SECONDS),"Scanner timeout");
        }
        check(!t.wrongThread && !t.overlap && t.opened==6 && t.released==6,"Preview ownership or callback thread");
        int[] order={5,0,1,2,3,7};
        String[] statuses={"Live","Still image","Green signal","Blank image","Unavailable","No frames"};
        check(t.starts.size()==6 && t.results.size()==6,"Missing scanner result");
        for(int i=0;i<6;i++){
            Cc4Scanner.Result r=t.results.get(i);
            check(t.starts.get(i)==order[i] && r.channel==order[i],"Unexpected scan order");
            check(statuses[i].equals(r.status) && r.live()==(i==0),"DVR "+r.channel+" reported "+r.status);
            if(i<2)check(r.preview!=null && r.preview.getWidth()*9==r.preview.getHeight()*16
                    && !r.preview.isMutable(),"Expected immutable thumbnail");
            else check(r.preview==null,"Unexpected thumbnail");
        }
        check(t.results.get(0).fresh>=3 && t.results.get(0).elapsedMs>=300,"Premature live result");
        check(t.results.get(1).fresh==1 && t.results.get(2).green>0 && t.results.get(3).blank>0,
                "Unexpected frame counters");
        cancel(context);
        return "DVR scan passed for six inputs, timestamps, timeouts, ownership and cancellation";
    }
}
