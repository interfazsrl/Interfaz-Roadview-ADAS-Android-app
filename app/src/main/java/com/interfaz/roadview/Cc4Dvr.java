package com.interfaz.roadview;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.view.Surface;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** One opt-in preview on the CC4 DVR 13/33 service. The caller owns the Surface
 * and checks for real frames. Opening a channel can displace another app's preview. */
final class Cc4Dvr implements AutoCloseable, ServiceConnection {
    private static final ComponentName SERVICE=new ComponentName("com.spd.dvr","com.spd.dvr.service.DVRService");
    private static final String DESCRIPTOR="com.spd.dvr.aidl.IDVRService";
    private static final int TIMEOUT_MS=5000;
    private static final AtomicReference<Cc4Dvr> OWNER=new AtomicReference<>();
    private static final ExecutorService RPC=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"RoadView DVR");t.setDaemon(true);return t;
    });
    // RPC only. Never open a second preview on a service that failed to
    // acknowledge release. A dead service cannot retain a preview.
    private static IBinder unconfirmedStop;

    private final Context context;
    private final Handler capture;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final int key=ThreadLocalRandom.current().nextInt(1,Integer.MAX_VALUE);
    private final AtomicBoolean bound=new AtomicBoolean();
    private final Runnable timeout=()->{
        Cc4Dvr owner=OWNER.get();
        fail(owner!=null && owner!=this?"DVR preview in use.":"DVR preview timed out.");
    };
    private final Runnable acquire=this::acquirePreview;
    private final Runnable releaseBinding=this::unbind;
    private final IBinder.DeathRecipient died=()->error("DVR service disconnected.");
    private Consumer<String> callback;
    private volatile boolean closed;
    private int channel;
    private Surface surface;
    // Accessed only by RPC. A late start must always finish before its own stop.
    private IBinder remote;
    private boolean attempted;
    private volatile String signals="unavailable";
    String signals(){return signals;}

    Cc4Dvr(Context context,Handler capture){
        Context app=context.getApplicationContext();
        this.context=app==null?context:app;
        this.capture=capture;
    }

    static boolean supports(PackageInfo app){
        return app!=null && SERVICE.getPackageName().equals(app.packageName)
                && "13".equals(app.versionName) && app.getLongVersionCode()==33;
    }

    static boolean selectable(int channel){
        return channel>=0 && channel<12;
    }
    static boolean extended(int channel){
        return channel==4 || channel==6 || channel>=8;
    }

    // Called on capture, as is close(). ADAS front/rear 5/7, 360 front/rear/left/right 0/1/2/3.
    void start(int channel,Surface surface,Consumer<String> onError){
        if(closed || callback!=null){onError.accept("DVR preview already used.");return;}
        callback=onError;
        if(!Cc4Layout.matches(Build.MODEL)){fail("CC4 required.");return;}
        if(!selectable(channel)){fail("Unknown DVR channel.");return;}
        if(surface==null || !surface.isValid()){fail("Preview surface unavailable.");return;}
        this.channel=channel;
        this.surface=surface;
        capture.postDelayed(timeout,TIMEOUT_MS);
        acquirePreview();
    }

    private void acquirePreview(){
        if(closed)return;
        if(OWNER.compareAndSet(null,this)){RPC.execute(this::bind);return;}
        // A rapid channel change can precede the previous client's close()
        // as well as its stop reply. Never take ownership from a live client.
        // Wait within our original deadline, without queuing more Binder calls.
        capture.postDelayed(acquire,60);
    }

    private void bind(){
        if(closed)return;
        try {
            if(unconfirmedStop!=null && unconfirmedStop.isBinderAlive()){
                error("DVR preview release unconfirmed.");return;
            }
            unconfirmedStop=null;
            if(context.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
                error("Allow camera access.");return;
            }
            PackageInfo app=context.getPackageManager().getPackageInfo(SERVICE.getPackageName(),0);
            if(!supports(app)){
                error("Unsupported CC4 DVR version.");return;
            }
            if(closed)return;
            Intent intent=new Intent("com.spd.service.dvrservice").setComponent(SERVICE);
            boolean ok=context.bindService(intent,Context.BIND_AUTO_CREATE,RPC,this);
            bound.set(true);
            if(!ok)error("DVR service unavailable.");
        } catch(PackageManager.NameNotFoundException | RuntimeException e){
            error("Cannot open CC4 DVR.");
        }
    }

    @Override public void onServiceConnected(ComponentName name,IBinder service){
        if(closed)return;
        if(remote!=null || !SERVICE.equals(name) || service==null){error("Unexpected DVR connection.");return;}
        try {
            if(!DESCRIPTOR.equals(service.getInterfaceDescriptor())){error("Unsupported DVR interface.");return;}
            remote=service;
            remote.linkToDeath(died,0);
            if(closed)return;
            if(channel==7 && !directRear(service)){
                error("DVR channel 7 is unavailable or redirected.");return;
            }
            if(channel==0 || channel==5 || extended(channel)){
                // Read-only hint for the source picker. Signal flags can lag
                // behind startup, so never use them to grant or deny a preview.
                boolean[] flags=null;
                try { flags=querySignals(service); }
                catch(RemoteException | RuntimeException ignored){}
                signals=frontSignals(flags);
                if(extended(channel) && (flags==null || flags.length<=channel)){
                    error("Channel not listed by DVR");return;
                }
            }
            if(closed)return;
            if(!surface.isValid()){error("Preview surface unavailable.");return;}
            Parcel data=Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(channel);
                data.writeInt(1);
                surface.writeToParcel(data,0);
                data.writeInt(key);
                if(closed)return;
                attempted=true; // The service can accept a start even if its reply fails.
                transact(service,31,data,null);
            } finally {data.recycle();}
            capture.removeCallbacks(timeout);
        } catch(RemoteException | RuntimeException e){error("Cannot start DVR preview.");}
    }
    @Override public void onServiceDisconnected(ComponentName name){error("DVR service disconnected.");}
    @Override public void onBindingDied(ComponentName name){error("DVR connection lost.");}
    @Override public void onNullBinding(ComponentName name){error("DVR service unavailable.");}

    private void error(String reason){if(!closed)capture.post(()->fail(reason));}
    private void fail(String reason){
        if(closed)return;
        Consumer<String> notify=callback;
        close();
        notify.accept(reason);
    }

    @Override public void close(){
        if(closed)return;
        closed=true;
        callback=null;
        capture.removeCallbacks(timeout);
        capture.removeCallbacks(acquire);
        if(OWNER.get()!=this)return;
        // A synchronous Binder call cannot be cancelled. Bound the service
        // binding independently and retain the ownership guard until cleanup.
        main.postDelayed(releaseBinding,TIMEOUT_MS);
        RPC.execute(()->{
            try {
                if(attempted && remote.isBinderAlive()){
                    Parcel data=Parcel.obtain();
                    try {
                        data.writeInterfaceToken(DESCRIPTOR);
                        data.writeInt(1012);data.writeInt(channel);data.writeInt(key);
                        transact(remote,5,data,null);
                    } finally {data.recycle();}
                }
            } catch(RemoteException | RuntimeException e){
                unconfirmedStop=remote;
                Log.w("RoadView","DVR preview release was not confirmed");
            } finally {
                if(remote!=null)try{remote.unlinkToDeath(died,0);}catch(RuntimeException ignored){}
                unbind();
                OWNER.compareAndSet(this,null);
            }
        });
    }
    private void unbind(){
        main.removeCallbacks(releaseBinding);
        if(bound.getAndSet(false))try{context.unbindService(this);}catch(RuntimeException ignored){}
    }

    private static boolean[] readSignals(Parcel reply){
        if(reply.dataAvail()<8 || reply.readInt()!=1)return null;
        int count=reply.readInt();
        if(count<0 || count>16 || reply.dataAvail()<count*4+16)return null;
        boolean[] flags=new boolean[count];
        for(int i=0;i<count;i++){
            int value=reply.readInt();
            if((value&~1)!=0)return null;
            flags[i]=value==1;
        }
        return flags;
    }
    static boolean[] querySignals(IBinder service) throws RemoteException {
        Parcel data=Parcel.obtain(),reply=Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            transact(service,22,data,reply);
            return readSignals(reply);
        } finally {reply.recycle();data.recycle();}
    }
    static String frontSignals(boolean[] flags){
        if(flags==null || flags.length<6)return "unavailable";
        return "0 "+(flags[0]?"yes":"no")+"  /  5 "+(flags[5]?"yes":"no");
    }

    // Only channel 7 can be translated by the service to channel 1 or 4.
    // Read the current routing fields, never infer them from signal flags.
    static boolean directRear(IBinder service) throws RemoteException {
        Parcel data=Parcel.obtain(),reply=Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            transact(service,22,data,reply);
            if(readSignals(reply)==null)return false;
            int avm=reply.readInt(),hw=reply.readInt();
            if(hw<0 || hw==8)return false;
            boolean ar=hw==3 || hw==5;
            boolean reverse=hw==1 || hw==14 || hw==15 || hw==18 || hw==19;
            if(!ar && !reverse)return true;
            if(ar && avm>=0 && avm!=4)return true;
            if(reverse && (avm==1 || avm==3))return true;
            // Version 33 state layout after hardware: 10 scalar fields, four
            // longs and 24 scalar fields, followed by four bounded arrays.
            skip(reply,10*4+4*8+24*4);
            for(int i=0;i<4;i++){
                if(reply.dataAvail()<4)return false;
                int length=reply.readInt();
                if(length< -1 || length>64)return false;
                if(length>0)skip(reply,length*4);
            }
            skip(reply,12*4+8+2*4);
            if(reply.dataAvail()<16)return false;
            int reverseFormat=reply.readInt();
            skip(reply,8);
            int arFormat=reply.readInt();
            if(reverseFormat<0 || reverseFormat>6 || arFormat<0 || arFormat>1)return false;
            return ar ? arFormat==0 : reverseFormat!=4;
        } finally {reply.recycle();data.recycle();}
    }
    private static void skip(Parcel reply,int bytes) throws RemoteException {
        if(reply.dataAvail()<bytes)throw new RemoteException("Incomplete DVR channel info");
        reply.setDataPosition(reply.dataPosition()+bytes);
    }
    private static void transact(IBinder binder,int code,Parcel data,Parcel output) throws RemoteException {
        Parcel reply=output==null?Parcel.obtain():output;
        try {
            if(!binder.transact(code,data,reply,0) || reply.dataAvail()<4)
                throw new RemoteException("No DVR response");
            reply.readException();
        } finally {if(output==null)reply.recycle();}
    }
}
