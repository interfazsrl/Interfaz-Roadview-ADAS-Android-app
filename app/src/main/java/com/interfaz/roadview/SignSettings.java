package com.interfaz.roadview;

import android.content.SharedPreferences;

/** Display policy only: hiding an end marker still updates its restriction. */
final class SignSettings {
    static final String[] NAMES={"", "Speed limit", "Give way", "Priority road", "Stop",
        "No overtaking", "End of no overtaking", "Railway", "Crossing ahead",
        "Pedestrian crossing", "End of speed limit", "End of priority road",
        "End of restrictions", "Radar", "Dangerous curve left", "Dangerous curve right"};
    static final int[] DEFAULTS={0,0,10,10,10,0,3,10,5,5,5,3,3,10,2,2};
    static int[] durations(SharedPreferences prefs){
        int[] values=DEFAULTS.clone();
        for(int i=1;i<values.length;i++)if(values[i]>0)
            values[i]=Math.max(1,Math.min(30,prefs.getInt("signSeconds"+i,values[i])));
        return values;
    }
    static int mask(SharedPreferences prefs){return prefs.getInt("signDisplayMask",65535);}
}
