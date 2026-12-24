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
    static Cc4Input saved(String value){
        for(Cc4Input input:values())if(input.name().equals(value))return input;
        return AUTO;
    }

    static long cockpitVersion(Context context){
        try{return context.getPackageManager().getPackageInfo(FrontPreview.PACKAGE,0).getLongVersionCode();}
        catch(PackageManager.NameNotFoundException e){return 0;}
    }
    static int frontFormat(Context context){
        try{return Settings.System.getInt(context.getContentResolver(),"SETTING_AR_FORMAT",-1);}
        catch(SecurityException e){return -1;}
    }
    // The raw system setting selects the OEM front input. It differs from
    // the DVR service's derived AR format. Never choose by signal strength.
    static int reverseFormat(Context context){
        try{return Settings.System.getInt(context.getContentResolver(),"SETTING_REVERSE_CAMERA_FORMAT",-1);}
        catch(SecurityException e){return -1;}
    }
    int suggestedChannel(int frontFormat,int reverseFormat){
        if(this==FRONT)return frontFormat==2?0:frontFormat==0 || frontFormat==1?5:-1;
        if(this==REAR)return reverseFormat<0?-1:reverseFormat==4?1:7;
        return channel;
    }
    static String formatName(int value){return value>=0?Integer.toString(value):"unknown";}
    // Never compete with a cockpit that may already own the front DVR channel.
    // Missing or unreadable settings are not evidence of a shared front input.
    static Cc4Input choose(long cockpit,int format){
        if(cockpit>=21)return SHARED;
        if(cockpit!=0 || format<0 || format==2)return ANDROID;
        return FRONT;
    }
}
