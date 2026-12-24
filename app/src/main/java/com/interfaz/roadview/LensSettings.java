package com.interfaz.roadview;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;

/** One immutable projection and crop, shared by the UI and the capture thread. */
final class LensSettings {
    static final LensSettings ORIGINAL=new LensSettings(0,0,0,0,0,0,true);
    private static final String PHONE="framing.phone";
    final int correction,center,topLeft,topRight,bottomLeft,bottomRight;
    final boolean fullFrame;
    final float zoom,focusX,focusY;

    LensSettings(int correction,int center,int tl,int tr,int bl,int br){
        this(correction,center,tl,tr,bl,br,true);
    }
    LensSettings(int correction,int center,int tl,int tr,int bl,int br,boolean fullFrame){
        this(correction,center,tl,tr,bl,br,fullFrame,1,.5f,.5f);
    }
    private LensSettings(int correction,int center,int tl,int tr,int bl,int br,boolean fullFrame,
                         float zoom,float x,float y){
        this.correction=percent(correction);this.center=percent(center);
        topLeft=percent(tl);topRight=percent(tr);bottomLeft=percent(bl);bottomRight=percent(br);
        this.fullFrame=fullFrame;
        this.zoom=Float.isFinite(zoom)?Math.max(1,Math.min(4,zoom)):1;
        float margin=.5f/this.zoom;
        focusX=clamp(x,margin);focusY=clamp(y,margin);
    }
    private static int percent(int v){return Math.max(0,Math.min(100,v));}
    private static float clamp(float value,float margin){
        return Float.isFinite(value)?Math.max(margin,Math.min(1-margin,value)):.5f;
    }
    LensSettings framed(float zoom,float x,float y){
        return new LensSettings(correction,center,topLeft,topRight,bottomLeft,bottomRight,fullFrame,zoom,x,y);
    }
    // Keep the source point under the pinch center as both fingers move.
    LensSettings gesture(float scale,float fromX,float fromY,float toX,float toY){
        float z=Math.max(1,Math.min(4,zoom*scale));
        return framed(z,focusX+(fromX-.5f)/zoom-(toX-.5f)/z,
                        focusY+(fromY-.5f)/zoom-(toY-.5f)/z);
    }
    // The preview rotates after cropping. Undo that rotation for sensor coordinates.
    float sensorX(int rotation){
        return switch(rotation){case 90->focusY;case 180->1-focusX;case 270->1-focusY;default->focusX;};
    }
    float sensorY(int rotation){
        return switch(rotation){case 90->1-focusX;case 180->1-focusY;case 270->focusX;default->focusY;};
    }
    // YUV 4:2:0 needs even offsets and dimensions inside the producer's valid rectangle.
    Rect yuvCrop(Rect bounds,int rotation){
        int x=(bounds.left+1)&~1,y=(bounds.top+1)&~1;
        int width=(bounds.right&~1)-x,height=(bounds.bottom&~1)-y;
        if(width<16 || height<16)return bounds;
        int w=Math.max(16,2*Math.round(width/(2*zoom)));
        int h=Math.max(16,2*Math.round(height/(2*zoom)));
        int left=x+Math.max(0,Math.min(width-w,2*Math.round((sensorX(rotation)*width-w*.5f)/2)));
        int top=y+Math.max(0,Math.min(height-h,2*Math.round((sensorY(rotation)*height-h*.5f)/2)));
        return new Rect(left,top,left+w,top+h);
    }
    static LensSettings loadPhone(Context context){
        return loadPhone(context,PhoneCameras.selected(context));
    }
    private static String phoneKey(String id){
        return id==null?PHONE:"framing"+PhoneCameras.suffix(id);
    }
    static LensSettings loadPhone(Context context,String id){
        return read(context,phoneKey(id),false);
    }
    void savePhone(Context context){
        savePhone(context,PhoneCameras.selected(context));
    }
    void savePhone(Context context,String id){
        write(context,phoneKey(id));
    }
    // Keep existing calibration and framing keys for the six original inputs.
    // A remapped position follows the optics of its physical source.
    private static String channelKey(int channel){
        if(!Cc4Dvr.selectable(channel))throw new IllegalArgumentException("Invalid DVR input");
        for(Cc4Input role:CameraAssignments.ROLES)if(role.channel==channel)return role.lensKey();
        return "fisheye.dvr."+channel;
    }
    static LensSettings loadChannel(Context context,int channel){
        return read(context,channelKey(channel),channel>=0 && channel<=3);
    }
    void saveChannel(Context context,int channel){
        write(context,channelKey(channel));
    }
    private static int channel(Context context,Cc4Input input){
        return CameraAssignments.read(context).getOrDefault(input,input.channel);
    }
    static LensSettings load(Context context,Cc4Input input){
        return input.channel>=0?loadChannel(context,channel(context,input)):read(context,input.lensKey(),false);
    }
    void save(Context context,Cc4Input input){
        if(input.channel>=0)saveChannel(context,channel(context,input));
        else write(context,input.lensKey());
    }
    private static LensSettings read(Context context,String k,boolean surround){
        SharedPreferences p=context.getSharedPreferences("settings",0);
        int strength=p.getInt(k,surround?85:0);
        LensSettings s=new LensSettings(strength,p.getInt(k+".center",strength==0?0:35),
            p.getInt(k+".tl",0),p.getInt(k+".tr",0),p.getInt(k+".bl",0),p.getInt(k+".br",0),
            p.getBoolean(k+".full",true));
        return s.framed(p.getFloat(k+".zoom",1),p.getFloat(k+".x",.5f),p.getFloat(k+".y",.5f));
    }
    private void write(Context context,String k){
        SharedPreferences.Editor ed=context.getSharedPreferences("settings",0).edit();
        ed.putInt(k,correction).putInt(k+".center",center)
            .putInt(k+".tl",topLeft).putInt(k+".tr",topRight)
            .putInt(k+".bl",bottomLeft).putInt(k+".br",bottomRight).putBoolean(k+".full",fullFrame)
            .putFloat(k+".zoom",zoom).putFloat(k+".x",focusX).putFloat(k+".y",focusY).apply();
    }
}
