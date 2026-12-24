package com.interfaz.roadview;

import android.content.Context;
import android.content.SharedPreferences;

/** One immutable projection and crop, shared by the UI and the capture thread. */
final class LensSettings {
    static final LensSettings ORIGINAL=new LensSettings(0,0,0,0,0,0,true);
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
    static LensSettings load(Context context,Cc4Input input){
        SharedPreferences p=context.getSharedPreferences("settings",0);
        String k=input.lensKey();
        int strength=p.getInt(k,85);
        LensSettings s=input.surround()?new LensSettings(strength,p.getInt(k+".center",strength==0?0:35),
            p.getInt(k+".tl",0),p.getInt(k+".tr",0),p.getInt(k+".bl",0),p.getInt(k+".br",0),
            p.getBoolean(k+".full",true)):ORIGINAL;
        return s.framed(p.getFloat(k+".zoom",1),p.getFloat(k+".x",.5f),p.getFloat(k+".y",.5f));
    }
    void save(Context context,Cc4Input input){
        String k=input.lensKey();
        SharedPreferences.Editor ed=context.getSharedPreferences("settings",0).edit();
        if(input.surround())ed.putInt(k,correction).putInt(k+".center",center)
            .putInt(k+".tl",topLeft).putInt(k+".tr",topRight)
            .putInt(k+".bl",bottomLeft).putInt(k+".br",bottomRight).putBoolean(k+".full",fullFrame);
        ed.putFloat(k+".zoom",zoom).putFloat(k+".x",focusX).putFloat(k+".y",focusY).apply();
    }
}
