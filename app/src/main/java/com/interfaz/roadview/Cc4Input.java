package com.interfaz.roadview;

import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;

/** Persistent names, independent of the order of the buttons. */
enum Cc4Input {
    AUTO("Auto", -1),
    ANDROID("Android", -1),
    SHARED("Virtual Cockpit", -1),
    FRONT("ADAS front", 5),
    REAR("ADAS rear", 7),
    AVM_FRONT("360 front", 0),
    AVM_REAR("360 rear", 1),
    LEFT("360 left", 2),
    RIGHT("360 right", 3);

    final String label;
    final int channel;
    Cc4Input(String title,int index){label=title;channel=index;}
    boolean surround(){return channel>=0 && channel<=3;}
    String lensKey(){return "fisheye."+name();}
    int correction(Context context){
        if(!surround())return 0;
        return Math.max(0,Math.min(100,context.getSharedPreferences("settings",0).getInt(lensKey(),85)));
    }
    static Cc4Input saved(String value){
        for(Cc4Input input:values())if(input.name().equals(value))return input;
        return AUTO;
    }

    static long cockpitVersion(Context context){
        try{return context.getPackageManager().getPackageInfo(FrontPreview.PACKAGE,0).getLongVersionCode();}
        catch(PackageManager.NameNotFoundException e){return 0;}
    }
    static Cc4Input automatic(Context context){
        int format;
        try{format=Settings.System.getInt(context.getContentResolver(),"SETTING_AR_FORMAT",-1);}
        catch(SecurityException e){format=-1;}
        return choose(cockpitVersion(context),format);
    }
    // Never compete with a cockpit that may already own the front DVR channel.
    // A unit with no configured ADAS camera must not accidentally open AVM.
    static Cc4Input choose(long cockpit,int format){
        if(cockpit>=21)return SHARED;
        if(cockpit!=0 || format<0 || format==2)return ANDROID;
        return FRONT;
    }
}
