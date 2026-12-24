package com.interfaz.roadview;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Exercise the real external texture, shader and RGBA readback without opening a camera. */
final class LensTest {
    private static final int W=512,H=288;
    private static final LensSettings ORIGINAL=new LensSettings(0,0,0,0,0,0);

    private static void checkFrame(LensSettings s,float zoom,float x,float y){
        if(!(Math.abs(s.zoom-zoom)<.001f && Math.abs(s.focusX-x)<.001f && Math.abs(s.focusY-y)<.001f))
            throw new AssertionError("Unexpected framing "+s.zoom+"x at "+s.focusX+","+s.focusY);
    }

    private static void settings(Context app){
        // Isolate both legacy settings and new camera-specific controls.
        String file="lens-instrumentation";
        Context context=new ContextWrapper(app){
            @Override public SharedPreferences getSharedPreferences(String name,int mode){
                return app.getSharedPreferences(file,Context.MODE_PRIVATE);
            }
        };
        try{
            context.getSharedPreferences("settings",0).edit().clear().putInt("fisheye.RIGHT",39).apply();
            if(LensSettings.load(context,Cc4Input.RIGHT).correction!=39)
                throw new AssertionError("Previous lens strength was lost");
            LensSettings defaults=LensSettings.load(context,Cc4Input.LEFT);
            if(!defaults.fullFrame)throw new AssertionError("Fresh 360 camera must retain the full view");
            checkFrame(defaults,1,.5f,.5f);
            Cc4Input[] cameras={Cc4Input.AVM_FRONT,Cc4Input.AVM_REAR,Cc4Input.LEFT,Cc4Input.RIGHT};
            for(int i=0;i<cameras.length;i++)
                new LensSettings(60+i,10+i,20+i,30+i,40+i,50+i,i%2==0).save(context,cameras[i]);
            for(int i=0;i<cameras.length;i++){
                LensSettings s=LensSettings.load(context,cameras[i]);
                if(s.correction!=60+i || s.center!=10+i || s.topLeft!=20+i || s.topRight!=30+i
                        || s.bottomLeft!=40+i || s.bottomRight!=50+i || s.fullFrame!=(i%2==0))
                    throw new AssertionError("Independent settings lost for "+cameras[i]);
            }
            // Untouched inputs keep their old defaults. A deliberate optical
            // adjustment is now supported for every source.
            for(Cc4Input input:Cc4Input.values())if(!input.surround()){
                LensSettings s=LensSettings.load(context,input);
                if(s.correction!=0 || s.center!=0 || s.topLeft!=0 || s.topRight!=0 ||
                        s.bottomLeft!=0 || s.bottomRight!=0)
                    throw new AssertionError("Unexpected initial lens transform on "+input);
            }
            LensSettings custom=new LensSettings(90,60,10,20,30,40);
            custom.framed(2,.625f,.375f).save(context,Cc4Input.FRONT);
            checkFrame(LensSettings.load(context,Cc4Input.REAR),1,.5f,.5f);
            custom.framed(4,.25f,.75f).save(context,Cc4Input.REAR);
            checkFrame(LensSettings.load(context,Cc4Input.FRONT),2,.625f,.375f);
            checkFrame(LensSettings.load(context,Cc4Input.REAR),4,.25f,.75f);
            custom.framed(3,.45f,.65f).save(context,Cc4Input.ANDROID);
            checkFrame(LensSettings.loadPhone(context),1,.5f,.5f);
            custom.framed(2,.625f,.375f).savePhone(context);
            LensSettings phone=LensSettings.loadPhone(context);
            checkFrame(phone,2,.625f,.375f);
            checkFrame(LensSettings.load(context,Cc4Input.ANDROID),3,.45f,.65f);
            if(!phone.fullFrame || phone.correction!=90 || phone.center!=60 || phone.topLeft!=10
                    || phone.topRight!=20 || phone.bottomLeft!=30 || phone.bottomRight!=40)
                throw new AssertionError("Phone Auto optics");
            LensSettings local=new LensSettings(72,40,3,7,9,13,false).framed(3,.45f,.65f);
            local.savePhone(context,"0");
            LensSettings explicit=LensSettings.loadPhone(context,"0");
            checkFrame(explicit,3,.45f,.65f);
            if(explicit.fullFrame || explicit.correction!=72 || explicit.bottomLeft!=9
                    || LensSettings.loadPhone(context,"1").correction!=0 || PhoneCameras.selected(context)!=null)
                throw new AssertionError("Explicit phone optics affected a different input");
            ORIGINAL.savePhone(context);
            checkFrame(LensSettings.loadPhone(context),1,.5f,.5f);
            if(LensSettings.loadChannel(context,5).correction!=90)
                throw new AssertionError("ADAS lens correction was not saved");
            local.saveChannel(context,9);
            CameraAssignments.save(context,java.util.Collections.singletonMap(Cc4Input.FRONT,9));
            LensSettings remapped=LensSettings.load(context,Cc4Input.FRONT);
            checkFrame(remapped,3,.45f,.65f);
            if(remapped.correction!=72 || remapped.fullFrame || remapped.bottomRight!=13)
                throw new AssertionError("DVR optics lost on remap");
            ORIGINAL.save(context,Cc4Input.FRONT);
            checkFrame(LensSettings.loadChannel(context,9),1,.5f,.5f);
            CameraAssignments.save(context,java.util.Collections.emptyMap());
            checkFrame(LensSettings.load(context,Cc4Input.FRONT),2,.625f,.375f);
        }finally{
            context.getSharedPreferences("settings",0).edit().commit();
            app.deleteSharedPreferences(file);
        }
    }

    // Encode the input coordinates as red and green so that tests measure where
    // the GPU actually sampled, independently of the projection formula.
    private static void postChart(Surface surface){
        int[] data=new int[W*H];
        for(int y=0;y<H;y++)for(int x=0;x<W;x++)
            data[y*W+x]=Color.rgb(255*x/(W-1),255*y/(H-1),73);
        Bitmap chart=Bitmap.createBitmap(data,W,H,Bitmap.Config.ARGB_8888);
        chart.setDensity(Bitmap.DENSITY_NONE);
        Canvas canvas=surface.lockCanvas(null);
        try{canvas.drawBitmap(chart,0,0,null);}
        finally{surface.unlockCanvasAndPost(canvas);chart.recycle();}
    }

    private static int channel(ByteBuffer image,int x,int y,int c){
        return image.get((y*W+x)*4+c)&255;
    }

    private static void checkChart(ByteBuffer image,float zoom,float focusX,float focusY){
        for(int y=7;y<H;y+=31)for(int x=5;x<W;x+=37){
            float red=255*(focusX+((x+.5f)/W-.5f)/zoom);
            float green=255*(focusY+((y+.5f)/H-.5f)/zoom);
            if(Math.abs(channel(image,x,y,0)-red)>3 ||
                    Math.abs(channel(image,x,y,1)-green)>3 ||
                    Math.abs(channel(image,x,y,2)-73)>3)
                throw new AssertionError("Unexpected "+zoom+"x sampling at "+x+","+y+
                        " for focus "+focusX+","+focusY);
        }
    }

    private static void framing(CameraTexture texture){
        LensSettings zoomed=ORIGINAL.framed(2,.5f,.5f);
        checkChart(texture.read(zoomed),2,.5f,.5f);
        checkChart(texture.read(zoomed.framed(2,.625f,.375f)),2,.625f,.375f);
        LensSettings edge=zoomed.framed(2,-1,2);
        checkFrame(edge,2,.25f,.75f);
        checkChart(texture.read(edge),2,.25f,.75f);
        LensSettings max=edge.framed(9,1,0);
        checkFrame(max,4,.875f,.125f);
        checkChart(texture.read(max),4,.875f,.125f);
        LensSettings reset=max.framed(1,.875f,.125f);
        checkFrame(reset,1,.5f,.5f);
        checkChart(texture.read(reset),1,.5f,.5f);
        checkFrame(reset.framed(.2f,0,1),1,.5f,.5f);
        checkFrame(zoomed,2,.5f,.5f);
        checkFrame(ORIGINAL,1,.5f,.5f);

        // Display-space focus maps to the same sensor rectangle in both
        // PRIVATE and YUV, including a producer crop with non-zero offsets.
        LensSettings phone=ORIGINAL.framed(2,.625f,.375f);
        float[][] expected={{.625f,.375f},{.375f,.375f},{.375f,.625f},{.625f,.625f}};
        for(int i=0;i<4;i++){
            float x=expected[i][0],y=expected[i][1];
            checkChart(texture.read(phone,i*90),2,x,y);
            Rect rect=phone.yuvCrop(new Rect(6,10,W+6,H+10),i*90);
            if(rect.width()!=W/2 || rect.height()!=H/2 || rect.centerX()!=6+x*W || rect.centerY()!=10+y*H)
                throw new AssertionError("YUV framing at "+i*90+" degrees: "+rect);
            Rect bounds=new Rect(5,7,1282,721);
            Rect edgeCrop=max.yuvCrop(bounds,i*90);
            if(!bounds.contains(edgeCrop) || ((edgeCrop.left|edgeCrop.right|edgeCrop.top|edgeCrop.bottom)&1)!=0)
                throw new AssertionError("Invalid chroma alignment "+edgeCrop);
        }
    }

    // Sample the radius in gradient units, measured near the selected corner.
    private static int corner(ByteBuffer image,int index){
        int x=(index&1)==0?W/8:W-1-W/8;
        int y=(index&2)==0?H/8:H-1-H/8;
        int r=channel(image,x,y,0),g=channel(image,x,y,1);
        return (x<W/2?255-r:r)+(y<H/2?255-g:g);
    }

    private static int centerWidth(ByteBuffer image){
        return channel(image,W*3/5,H/2,0)-channel(image,W*2/5,H/2,0);
    }

    private static void checkSpan(ByteBuffer image){
        if(channel(image,0,H/2,0)>4 || channel(image,W-1,H/2,0)<251 ||
                channel(image,W/2,0,1)>4 || channel(image,W/2,H-1,1)<251)
            throw new AssertionError("Full frame cropped the outer view");
    }

    private static String verify(CameraTexture texture){
        texture.latch();
        checkChart(texture.read(ORIGINAL),1,.5f,.5f);
        framing(texture);
        ByteBuffer cropped=texture.read(new LensSettings(85,0,0,0,0,0,false));
        if(channel(cropped,0,H/2,0)<12 || channel(cropped,W-1,H/2,0)>243)
            throw new AssertionError("Previous perspective mode has no effect");
        ByteBuffer image=texture.read(new LensSettings(85,0,0,0,0,0));
        checkSpan(image);
        int center=centerWidth(image);
        int[] corners=new int[4];
        for(int i=0;i<4;i++)corners[i]=corner(image,i);
        image=texture.read(new LensSettings(85,100,0,0,0,0));
        checkSpan(image);
        int zoomed=centerWidth(image);
        if(zoomed<center+4)throw new AssertionError("Insufficient center zoom-out "+center+" -> "+zoomed);
        int[] gain=new int[4];
        for(int i=0;i<4;i++){
            image=texture.read(new LensSettings(85,0,i==0?100:0,i==1?100:0,i==2?100:0,i==3?100:0));
            checkSpan(image);
            // In full-frame mode the edge stays fixed. The same outer output
            // patch must cover more source pixels towards the image center.
            gain[i]=corners[i]-corner(image,i);
            if(gain[i]<4)throw new AssertionError("Corner "+i+" failed to zoom out, gain "+gain[i]);
            if(Math.abs(corner(image,3-i)-corners[3-i])>3)
                throw new AssertionError("Corner "+i+" changed the opposite corner");
        }
        int[] displayedTopLeft={0,2,3,1};
        for(int i=0;i<4;i++){
            image=texture.read(new LensSettings(85,0,100,0,0,0),i*90);
            for(int j=0;j<4;j++){
                int shift=corners[j]-corner(image,j);
                if(j==displayedTopLeft[i]?shift<4:Math.abs(shift)>3)
                    throw new AssertionError("Displayed corner mismatch at "+i*90+" degrees, sensor corner "+j);
            }
        }
        checkSpan(texture.read(new LensSettings(100,100,100,100,100,100)));
        checkChart(texture.read(ORIGINAL),1,.5f,.5f);
        return "Lens GPU, zoom, pan and persistence passed, center "+center+" -> "+zoomed+
                ", corner gains "+java.util.Arrays.toString(gain);
    }

    static String run(Context context)throws Exception{
        settings(context);
        HandlerThread thread=new HandlerThread("Lens test");
        thread.start();
        Handler handler=new Handler(thread.getLooper());
        CountDownLatch ready=new CountDownLatch(1);
        FutureTask<CameraTexture> open=new FutureTask<>(()->new CameraTexture(W,H,handler,ready::countDown));
        handler.post(open);
        try{
            CameraTexture texture=open.get(15,TimeUnit.SECONDS);
            postChart(texture.surface());
            if(!ready.await(5,TimeUnit.SECONDS))throw new AssertionError("Chart did not reach camera texture");
            FutureTask<String> test=new FutureTask<>(()->verify(texture));
            handler.post(test);
            return test.get(15,TimeUnit.SECONDS);
        }finally{
            handler.post(()->{
                try{open.get().close();}
                catch(Exception e){android.util.Log.w("RoadViewPlayerTest","Lens teardown",e);}
            });
            thread.quitSafely();
            thread.join(5000);
        }
    }
}
