package com.interfaz.roadview;
import android.hardware.camera2.CameraCaptureSession;
import android.os.*;
import android.util.Log;
import java.lang.reflect.Field;
/** Test APK only. Simulate a HAL which stops delivering frames without a disconnect event. */
public final class RecoveryTest extends RoadView {
    private Object read(Class<?> owner,Object obj,String name)throws Exception{
        Field f=owner.getDeclaredField(name);f.setAccessible(true);return f.get(obj);
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        try{
            Handler frames=(Handler)read(RoadView.class,this,"worker");
            frames.postDelayed(()->{
                try{
                    Object source=read(RoadView.class,this,"source");
                    CameraCaptureSession session=(CameraCaptureSession)read(CameraSource.class,source,"session");
                    session.stopRepeating();
                    Log.i("RoadView","TEST: stopped repeating request");
                }catch(Exception ex){Log.e("RoadView","TEST: could not simulate stall",ex);}
            },7000);
        }catch(Exception e){throw new IllegalStateException(e);}
    }
}
