package com.interfaz.roadview;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.EnumMap;
import java.util.Map;

/** RoadView-only wiring. No changes to the head unit, recording or 360 calibration. */
final class CameraAssignments {
    static final Cc4Input[] ROLES={Cc4Input.FRONT,Cc4Input.REAR,Cc4Input.AVM_FRONT,
            Cc4Input.AVM_REAR,Cc4Input.LEFT,Cc4Input.RIGHT};
    private static String key(Cc4Input role){return "cc4.source."+role.name();}
    private static SharedPreferences prefs(Context context){return context.getSharedPreferences("settings",0);}
    static EnumMap<Cc4Input,Integer> read(Context context){
        SharedPreferences p=prefs(context);
        EnumMap<Cc4Input,Integer> result=new EnumMap<>(Cc4Input.class);
        for(Cc4Input role:ROLES){
            int channel=p.getInt(key(role),-1);
            if(Cc4Dvr.selectable(channel))result.put(role,channel);
        }
        return result;
    }
    static void save(Context context,Map<Cc4Input,Integer> assignments){
        SharedPreferences.Editor editor=prefs(context).edit();
        for(Cc4Input role:ROLES){
            Integer channel=assignments.get(role);
            if(channel==null)editor.remove(key(role));
            else if(Cc4Dvr.selectable(channel))editor.putInt(key(role),channel);
            else throw new IllegalArgumentException("Invalid DVR input");
        }
        editor.apply();
    }
    final int front,reverse;
    final EnumMap<Cc4Input,Integer> overrides;
    CameraAssignments(Context context){
        front=Cc4Input.frontFormat(context);
        reverse=Cc4Input.reverseFormat(context);
        overrides=read(context);
    }
    int resolve(Cc4Input role){
        return overrides.getOrDefault(role,role.channel);
    }
    Cc4Input automatic(long cockpit){
        if(cockpit==0 && overrides.containsKey(Cc4Input.FRONT))return Cc4Input.FRONT;
        return Cc4Input.choose(cockpit,front);
    }
}
