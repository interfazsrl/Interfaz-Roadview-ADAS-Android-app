package com.interfaz.roadview;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.RemoteException;
import android.view.Surface;
import com.interfaz.camera.IFrontPreview;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Borrow an already running front preview. No display capture or DVR control. */
final class FrontPreview implements AutoCloseable, ServiceConnection {
    static final String PACKAGE="com.interfaz.virtualcockpit";
    private static final ComponentName SERVICE=new ComponentName(PACKAGE,PACKAGE+".FrontPreviewService");
    private static final ExecutorService RPC=Executors.newSingleThreadExecutor(r->new Thread(r,"Front preview"));
    private final Context app;
    private final Handler capture;
    private final Consumer<String> error;
    private final IBinder owner=new Binder();
    private final Surface surface;
    private volatile IFrontPreview remote;
    private volatile boolean closed;
    private boolean bound;
    private int tries;
    private final Runnable retry=this::attach;

    FrontPreview(Context app,Handler handler,Surface surface,Consumer<String> error){
        this.app=app;capture=handler;this.surface=surface;this.error=error;
    }
    void start(){
        boolean ok=app.bindService(new Intent().setComponent(SERVICE),Context.BIND_AUTO_CREATE,
                r->capture.post(r),this);
        bound=true;
        if(!ok)fail("Virtual Cockpit unavailable.");
    }
    @Override public void onServiceConnected(ComponentName name,IBinder binder){
        if(closed)return;
        remote=IFrontPreview.Stub.asInterface(binder);
        attach();
    }
    private void attach(){
        if(closed)return;
        IFrontPreview api=remote;
        RPC.execute(()->{
            if(closed)return;
            try{
                boolean ok=api.attach(owner,surface);
                capture.post(()->{
                    if(closed)return;
                    if(ok)request();
                    else if(++tries<5)capture.postDelayed(retry,350);
                    else fail("Start front ADAS in Virtual Cockpit.");
                });
            }catch(RemoteException | RuntimeException e){
                capture.post(()->fail("Shared camera unavailable."));
            }
        });
    }
    // A new frame is requested only after the previous buffer has been consumed.
    void request(){
        if(closed || remote==null)return;
        try{remote.requestFrame(owner);}
        catch(RemoteException | RuntimeException e){fail("Shared camera disconnected.");}
    }
    @Override public void onServiceDisconnected(ComponentName name){fail("Virtual Cockpit disconnected.");}
    @Override public void onNullBinding(ComponentName name){fail("Front preview unavailable.");}
    @Override public void onBindingDied(ComponentName name){fail("Virtual Cockpit disconnected.");}
    private void fail(String reason){if(!closed)error.accept(reason);}
    @Override public void close(){
        if(closed)return;
        closed=true;
        capture.removeCallbacks(retry);
        IFrontPreview api=remote;
        if(api!=null)RPC.execute(()->{
            try{api.detach(owner);}catch(RemoteException | RuntimeException ignored){}
        });
        if(bound)try{app.unbindService(this);}catch(IllegalArgumentException ignored){}
    }
}
