package com.interfaz.roadview;

import android.content.pm.PackageInfo;
import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;

/** Android Parcel contract tests against a local Binder. No service is bound
 * and no camera is opened. Run from instrumentation or app_process. */
public final class Cc4DvrRoutingTest {
    private int checks;
    private void check(boolean ok,String name){
        if(!ok)throw new AssertionError(name);
        ++checks;
    }

    private void profile(){
        PackageInfo info=new PackageInfo();
        info.packageName="com.spd.dvr";info.versionName="13";info.setLongVersionCode(33L);
        check(Cc4Dvr.supports(info),"known DVR package");
        info.setLongVersionCode(34L);
        check(!Cc4Dvr.supports(info),"different version code");
        info.setLongVersionCode(33L);info.versionName="14";
        check(!Cc4Dvr.supports(info),"different version name");
        info.versionName=null;
        check(!Cc4Dvr.supports(info),"missing version name");
        info.versionName="13";info.packageName="other.service";
        check(!Cc4Dvr.supports(info),"unexpected package");
        check(!Cc4Dvr.supports(null),"missing package");
        for(int channel=-1;channel<=12;channel++){
            boolean allowed=channel>=0 && channel<12;
            check(Cc4Dvr.selectable(channel)==allowed,"channel "+channel);
            if(allowed)check(Cc4Dvr.extended(channel)==(channel==4 || channel==6 || channel>=8),"extended "+channel);
        }
    }

    private interface Reply {boolean write(Parcel out);}

    private void query(boolean expected,String name,Reply writer){
        class Service extends Binder {
            int calls;
            @Override protected boolean onTransact(int code,Parcel data,Parcel reply,int flags){
                if(code!=22 || flags!=0)throw new AssertionError("Unexpected DVR operation "+code);
                data.enforceInterface("com.spd.dvr.aidl.IDVRService");
                if(data.dataAvail()!=0)throw new AssertionError("Unexpected request data");
                ++calls;
                return writer.write(reply);
            }
        }
        Service service=new Service();
        boolean accepted;
        try {accepted=Cc4Dvr.directRear(service);}
        catch(RemoteException | SecurityException rejected){accepted=false;}
        check(service.calls==1 && accepted==expected,name);
    }

    private static void prefix(Parcel out,int avm,int hardware){
        out.writeNoException();out.writeInt(1);
        boolean[] signals=new boolean[12];
        signals[0]=true;signals[4]=true; // Channel 7 routing does not depend on these flags.
        out.writeBooleanArray(signals);
        out.writeInt(avm);out.writeInt(hardware);out.writeInt(100);out.writeInt(101);
    }

    // Independent typed writer matching Camera Tester's version 33 fixture.
    // Distinct neighbouring values detect accidental offsets in the reader.
    private static void beforeArrays(Parcel p){
        for(int field:new int[]{102,0,0,0,1,1,1,1})p.writeInt(field);
        for(int i=0;i<4;i++)p.writeLong(128L+i);
        p.writeInt(0);p.writeFloat(12.5f);p.writeFloat(-24.25f);
        for(int field:new int[]{1,0,0,0,0,0,3,0,1,2,3,4,5,6,7,8,9,10,11,12,13})p.writeInt(field);
    }
    private void formats(boolean expected,int avm,int hardware,int ar,int reverse){
        String name="AVM "+avm+", hardware "+hardware+", AR "+ar+", reverse "+reverse;
        query(expected,name,p->{
            prefix(p,avm,hardware);
            beforeArrays(p);
            p.writeIntArray(new int[]{1,2,3,4});p.writeIntArray(null);
            p.writeIntArray(new int[]{9,8});p.writeIntArray(new int[0]);
            p.writeByte((byte)1);p.writeByte((byte)0);
            for(int field:new int[]{0,1,1,30,2,7,1,128,129,0})p.writeInt(field);
            p.writeLong(0x123456789abcdefL);
            p.writeInt(2);p.writeInt(3);p.writeInt(reverse);
            p.writeInt(1);p.writeInt(0);p.writeInt(ar);
            p.writeInt(2); // raw setting, distinct from the service's derived AR format
            return true;
        });
    }
    private void prefixOnly(boolean expected,int avm,int hardware){
        query(expected,"prefix AVM "+avm+", hardware "+hardware,p->{prefix(p,avm,hardware);return true;});
    }
    private void routes(){
        for(int hardware:new int[]{1,14,15,18,19}){
            formats(false,0,hardware,1,4); // Would switch to channel 1.
            formats(false,4,hardware,1,4);
            formats(true,0,hardware,1,3);
            prefixOnly(true,1,hardware);
            prefixOnly(true,3,hardware);
            prefixOnly(false,0,hardware);
        }
        for(int hardware:new int[]{3,5}){
            formats(false,4,hardware,1,4); // Would switch to channel 4.
            formats(true,4,hardware,0,4);
            prefixOnly(false,4,hardware);
            prefixOnly(true,0,hardware);
        }
        prefixOnly(false,-1,8);
        prefixOnly(false,4,-1);
        for(int hardware:new int[]{0,2,4,6,7,9,12,13,16,17,20})prefixOnly(true,-1,hardware);
        formats(false,4,3,2,1);
        formats(false,0,14,0,7);
        formats(false,-1,14,1,4);
        formats(false,-1,5,1,2);
    }
    private void invalid(){
        query(false,"transaction rejected",p->false);
        query(false,"empty reply",p->true);
        query(false,"permission denied",p->{p.writeException(new SecurityException("Denied"));return true;});
        query(false,"absent state",p->{p.writeNoException();p.writeInt(0);p.writeInt(0);return true;});
        query(false,"missing CSI fields",p->{
            p.writeNoException();p.writeInt(1);p.writeBooleanArray(new boolean[12]);
            p.writeInt(1);p.writeInt(14);return true;
        });
        query(false,"bad signal flag",p->{
            p.writeNoException();p.writeInt(1);p.writeInt(1);p.writeInt(2);
            p.writeInt(1);p.writeInt(14);p.writeInt(100);p.writeInt(101);return true;
        });
        for(int length:new int[]{-1,17,Integer.MAX_VALUE}){
            query(false,"signal count "+length,p->{p.writeNoException();p.writeInt(1);p.writeInt(length);return true;});
        }
        for(int length:new int[]{-2,65,Integer.MAX_VALUE}){
            query(false,"array length "+length,p->{
                prefix(p,4,5);beforeArrays(p);p.writeInt(length);return true;
            });
        }
        query(false,"truncated arrays",p->{prefix(p,0,14);beforeArrays(p);p.writeInt(4);p.writeInt(1);return true;});
    }

    public static String run(){
        Cc4DvrRoutingTest test=new Cc4DvrRoutingTest();
        if(Cc4Input.choose(0,1)!=Cc4Input.FRONT || Cc4Input.choose(0,-1)!=Cc4Input.ANDROID
                || Cc4Input.choose(0,2)!=Cc4Input.ANDROID || Cc4Input.choose(20,1)!=Cc4Input.ANDROID
                || Cc4Input.choose(21,1)!=Cc4Input.SHARED || Cc4Input.saved("invalid")!=Cc4Input.AUTO)
            throw new AssertionError("Unexpected automatic camera selection");
        for(Cc4Input input:Cc4Input.values())
            if(Cc4Input.saved(input.name())!=input)throw new AssertionError("Lost saved camera");
        test.profile();test.routes();test.invalid();
        return "DVR routing checks passed ("+test.checks+")";
    }
    public static void main(String[] args){System.out.println(run());}
}
