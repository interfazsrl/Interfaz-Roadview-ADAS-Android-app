package com.interfaz.roadview;

import android.content.Context;
import java.util.EnumMap;

final class CameraMappingTest {
    private static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    static String run(Context context){
        EnumMap<Cc4Input,Integer> before=CameraAssignments.read(context);
        try{
            CameraAssignments.save(context,new EnumMap<>(Cc4Input.class));
            CameraAssignments original=new CameraAssignments(context);
            int[] profile={5,7,0,1,2,3};
            for(int i=0;i<profile.length;i++)check(original.resolve(CameraAssignments.ROLES[i])==profile[i],"Original mapping");
            check(Cc4Input.FRONT.suggestedChannel(2,0)==0 && Cc4Input.FRONT.suggestedChannel(1,0)==5
                    && Cc4Input.REAR.suggestedChannel(1,4)==1 && Cc4Input.FRONT.suggestedChannel(-1,-1)==-1,"Suggestions");
            check(original.resolve(Cc4Input.FRONT)==5,"Suggestion applied without consent");
            original.overrides.put(Cc4Input.FRONT,0);
            check(new CameraAssignments(context).resolve(Cc4Input.FRONT)==5,"Draft persisted");
            CameraAssignments.save(context,original.overrides);
            CameraAssignments user=new CameraAssignments(context);
            check(user.resolve(Cc4Input.FRONT)==0 && user.resolve(Cc4Input.AVM_FRONT)==0,"Shared camera");
            check(user.automatic(21)==Cc4Input.SHARED && user.automatic(0)==Cc4Input.FRONT,"Cockpit sharing");
            for(Cc4Input role:CameraAssignments.ROLES)for(int ch=0;ch<12;ch++){
                user.overrides.put(role,ch);
                CameraAssignments.save(context,user.overrides);
                check(new CameraAssignments(context).resolve(role)==ch,"Saved "+role+" "+ch);
            }
            user.overrides.clear();CameraAssignments.save(context,user.overrides);
            check(CameraAssignments.read(context).isEmpty(),"Reset");
            check(CameraSource.warmingUp(1,3000) && !CameraSource.warmingUp(3,3000)
                && !CameraSource.warmingUp(1,6500),"Bounded grace");
            check(CameraSource.exhausted(1,2) && !CameraSource.exhausted(45,2)
                    && !CameraSource.exhausted(1,1),"Bounded recovery");
            return "Six positions, 72 assignments, suggestions, defaults, restore and recovery passed";
        }finally{CameraAssignments.save(context,before);}
    }
}
