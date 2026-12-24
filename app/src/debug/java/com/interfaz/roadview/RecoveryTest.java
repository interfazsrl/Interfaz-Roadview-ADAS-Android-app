package com.interfaz.roadview;
import android.hardware.camera2.CameraCaptureSession;
import android.os.*;
import android.util.Log;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
/** Test APK only. Simulate a HAL which stops delivering frames without a disconnect event. */
public final class RecoveryTest extends RoadView {
    @Override String deviceModel(){
        return getIntent().getStringExtra("deviceModel")==null?super.deviceModel():getIntent().getStringExtra("deviceModel");
    }
    private Object read(Class<?> owner,Object obj,String name)throws Exception{
        Field f=owner.getDeclaredField(name);f.setAccessible(true);return f.get(obj);
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        try{
            Handler frames=(Handler)read(RoadView.class,this,"worker");
            if(getIntent().getBooleanExtra("continuous",false))return;
            frames.postDelayed(()->{
                try{
                    Object source=read(RoadView.class,this,"source");
                    Handler capture=(Handler)read(CameraSource.class,source,"loop");
                    capture.post(()->{
                        try{
                            CameraCaptureSession session=(CameraCaptureSession)read(CameraSource.class,source,"session");
                            session.stopRepeating();
                            Log.i("RoadView","TEST: stopped repeating request");
                            String fault=getIntent().getStringExtra("fault");
                            if("green".equals(fault) || "duplicate".equals(fault)){
                                int cycle=(int)read(CameraSource.class,source,"cycle");
                                // Exercise the real frame validator and session watchdog.
                                // Old test callbacks must also be ignored after recovery.
                                ByteBuffer block=ByteBuffer.allocateDirect(640*480*4);
                                int color="green".equals(fault)?0x00ff00ff:0x808080ff;
                                while(block.hasRemaining())block.putInt(color);
                                block.flip();
                                Log.i("RoadView","TEST: injecting "+fault+" frames");
                                for(int i=0;i<42;i++)
                                    capture.postDelayed(()->((CameraSource)source).submitTexture(cycle,block,640,480),500+i*100);
                            }
                        }catch(Exception ex){Log.e("RoadView","TEST: could not stop preview",ex);}
                    });
                }catch(Exception ex){Log.e("RoadView","TEST: could not simulate stall",ex);}
            },7000);
        }catch(Exception e){throw new IllegalStateException(e);}
    }
}
