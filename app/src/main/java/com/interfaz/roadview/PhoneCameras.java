package com.interfaz.roadview;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.net.Uri;
import android.util.Size;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Phone choices are Camera2 IDs, independent of the CC4 DVR channel numbers. */
final class PhoneCameras {
    private static final String SOURCE="phone.cameraId";
    private PhoneCameras(){}

    static String selected(Context context){
        return context.getSharedPreferences("settings",0).getString(SOURCE,null);
    }
    static void select(Context context,String id){
        SharedPreferences.Editor prefs=context.getSharedPreferences("settings",0).edit();
        if(id==null)prefs.remove(SOURCE);
        else prefs.putString(SOURCE,id);
        prefs.apply();
    }
    // Keep the existing unsuffixed calibration for Auto.
    static String key(Context context){
        return suffix(selected(context));
    }
    static String suffix(String id){
        return id==null?"":".phone."+Uri.encode(id);
    }

    static final class Entry {
        final String id,label,detail;
        Entry(String id,CameraCharacteristics info){
            this.id=id;
            label=label(id,info);
            float[] focal=info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            detail=focal!=null && focal.length>0 && focal[0]>0
                    ?String.format(Locale.US,"%.1f mm",focal[0]):"";
        }
    }
    static String label(String id,CameraCharacteristics info){
        Integer facing=info.get(CameraCharacteristics.LENS_FACING);
        String title=facing==null?"Camera":switch(facing){
            case CameraCharacteristics.LENS_FACING_BACK -> "Back";
            case CameraCharacteristics.LENS_FACING_FRONT -> "Front";
            case CameraCharacteristics.LENS_FACING_EXTERNAL -> "External";
            default -> "Camera";
        };
        return title+" \u00b7 "+id;
    }
    static boolean supports(StreamConfigurationMap map,boolean allowYuv){
        if(map==null)return false;
        Size[] texture=map.getOutputSizes(SurfaceTexture.class);
        if(texture!=null && texture.length>0)return true;
        if(!allowYuv)return false;
        Size[] yuv=map.getOutputSizes(ImageFormat.YUV_420_888);
        return yuv!=null && yuv.length>0;
    }
    // Called on a worker. Only independently openable IDs are candidates.
    // A logical camera may also advertise physical sensors with no public ID.
    static List<Entry> list(Context context){
        List<Entry> entries=new ArrayList<>();
        CameraManager cameras=context.getSystemService(CameraManager.class);
        if(cameras==null)return entries;
        String[] ids;
        try{ids=cameras.getCameraIdList();}
        catch(CameraAccessException | RuntimeException e){return entries;}
        for(String id:ids){
            try{
                CameraCharacteristics info=cameras.getCameraCharacteristics(id);
                if(supports(info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP),true))
                    entries.add(new Entry(id,info));
            }catch(CameraAccessException | RuntimeException ignored){
                // A disconnected accessory should not hide the remaining cameras.
            }
        }
        return entries;
    }
    static int rotation(int sensorDegrees,int displayRotation,boolean front){
        return (sensorDegrees+(front?1:-1)*displayRotation*90+360)%360;
    }
}
