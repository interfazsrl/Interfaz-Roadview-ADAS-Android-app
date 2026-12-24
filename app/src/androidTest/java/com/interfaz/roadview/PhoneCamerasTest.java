package com.interfaz.roadview;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.util.Size;
import android.view.Surface;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Enumerate the emulator's real Camera2 streams without opening them or changing user settings. */
final class PhoneCamerasTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static boolean present(Size[] sizes){return sizes!=null && sizes.length>0;}

    private static void checkFrame(Context context,LensSettings expected){
        LensSettings actual=LensSettings.loadPhone(context);
        check(Math.abs(actual.zoom-expected.zoom)<.001f && Math.abs(actual.focusX-expected.focusX)<.001f
                && Math.abs(actual.focusY-expected.focusY)<.001f,"Wrong zoom or pan for "+PhoneCameras.key(context));
    }

    static String run(Context app)throws Exception{
        CameraManager manager=app.getSystemService(CameraManager.class);
        HashSet<String> expected=new HashSet<>();
        for(String id:manager.getCameraIdList()){
            StreamConfigurationMap map=manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(map!=null && (present(map.getOutputSizes(SurfaceTexture.class))
                    || present(map.getOutputSizes(ImageFormat.YUV_420_888))))expected.add(id);
        }
        check(!expected.isEmpty(),"Start the emulator with a test camera");
        check(PhoneCameras.rotation(90,Surface.ROTATION_90,false)==0
                && PhoneCameras.rotation(90,Surface.ROTATION_270,false)==180,"Back camera rotation");
        check(PhoneCameras.rotation(270,Surface.ROTATION_90,true)==0
                && PhoneCameras.rotation(270,Surface.ROTATION_270,true)==180,"Front camera rotation");

        String file="phone-sources-"+UUID.randomUUID();
        Context context=new ContextWrapper(app){
            @Override public Context getApplicationContext(){return this;}
            @Override public SharedPreferences getSharedPreferences(String name,int mode){
                return app.getSharedPreferences(file,Context.MODE_PRIVATE);
            }
        };
        try{
            List<PhoneCameras.Entry> cameras=PhoneCameras.list(context);
            check(PhoneCameras.selected(context)==null && PhoneCameras.key(context).isEmpty(),"Auto by default");
            LensSettings auto=LensSettings.ORIGINAL.framed(1.75f,.4f,.55f);
            auto.savePhone(context);
            HashSet<String> keys=new HashSet<>();
            LensSettings[] frames=new LensSettings[cameras.size()];
            for(int i=0;i<cameras.size();i++){
                PhoneCameras.Entry entry=cameras.get(i);
                check(expected.remove(entry.id),"Unknown or repeated camera "+entry.id);
                check(entry.label!=null && !entry.label.trim().isEmpty(),"Missing camera label");
                PhoneCameras.select(context,entry.id);
                String key=PhoneCameras.key(context);
                check(entry.id.equals(PhoneCameras.selected(context)),"Manual selection lost");
                check(key.startsWith(".phone.") && keys.add(key),"Calibration key collision");
                checkFrame(context,LensSettings.ORIGINAL);
                float fraction=(float)i/cameras.size();
                frames[i]=LensSettings.ORIGINAL.framed(2+fraction,.65f-.2f*fraction,.35f+.2f*fraction);
                frames[i].savePhone(context);
            }
            check(expected.isEmpty(),"Missing usable cameras "+expected);
            PhoneCameras.select(context,null);
            check(PhoneCameras.selected(context)==null && PhoneCameras.key(context).isEmpty(),"Auto reset");
            checkFrame(context,auto);
            for(int i=0;i<cameras.size();i++){
                PhoneCameras.select(context,cameras.get(i).id);
                checkFrame(context,frames[i]);
            }
            return "Phone sources passed for "+cameras.size()+" Camera2 inputs, Auto, rotation and independent zoom/pan";
        }finally{
            // Flush prior apply() writes before deleting the private test file.
            context.getSharedPreferences("settings",0).edit().commit();
            app.deleteSharedPreferences(file);
        }
    }
}
