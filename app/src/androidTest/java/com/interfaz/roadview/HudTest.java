package com.interfaz.roadview;

import android.app.Instrumentation;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.SeekBar;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** Real touches on a paused ReplayTest clip. Run from the instrumentation thread. */
final class HudTest {
    private final Instrumentation test;
    private final RoadView activity;
    private final View menu,root;
    private final SeekBar seek;

    static String run(Instrumentation test,RoadView activity)throws Exception{
        SharedPreferences prefs=activity.getSharedPreferences("settings",0);
        SharedPreferences.Editor restore=prefs.edit();
        if(prefs.contains("hudAutoHide"))restore.putBoolean("hudAutoHide",prefs.getBoolean("hudAutoHide",true));
        else restore.remove("hudAutoHide");
        if(prefs.contains("hudSeconds"))restore.putInt("hudSeconds",prefs.getInt("hudSeconds",5));
        else restore.remove("hudSeconds");
        try{
            prefs.edit().remove("hudAutoHide").remove("hudSeconds").apply();
            HudTest hud=new HudTest(test,activity);
            hud.check();
            hud.checkPreferences(prefs);
            return "HUD delay, disable, wake gestures, settings, seek drag and calibration passed";
        }finally{restore.apply();}
    }
    private HudTest(Instrumentation test,RoadView activity)throws Exception{
        this.test=test;this.activity=activity;
        root=main(()->activity.getWindow().getDecorView());
        menu=main(()->find(root,"Open RoadView menu"));
        seek=(SeekBar)main(()->find(root,"Video position"));
        if(menu==null || seek==null || !main(seek::isEnabled))throw new AssertionError("Replay not ready");
    }
    private <T> T main(Callable<T> read)throws Exception{
        FutureTask<T> result=new FutureTask<>(read);
        test.runOnMainSync(result);
        return result.get();
    }
    private static View find(View view,String description){
        if(description.equals(view.getContentDescription()))return view;
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View child=find(group.getChildAt(i),description);
            if(child!=null)return child;
        }
        return null;
    }
    private int[] point(View view,float fraction)throws Exception{
        return main(()->{
            int[] p=new int[2];view.getLocationOnScreen(p);
            p[0]+=Math.round(fraction*view.getWidth());p[1]+=view.getHeight()/2;
            return p;
        });
    }
    private void touch(long down,int action,int[] point){
        MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,point[0],point[1],0);
        try{test.sendPointerSync(event);}finally{event.recycle();}
    }
    private void tap(int[] point){
        long down=SystemClock.uptimeMillis();touch(down,MotionEvent.ACTION_DOWN,point);
        SystemClock.sleep(45);touch(down,MotionEvent.ACTION_UP,point);
    }
    private void expect(boolean visible,boolean focused,String stage)throws Exception{
        String mismatch=main(()->menu.isShown()==visible && seek.isShown()==visible && activity.hasWindowFocus()==focused
                ? null : "menu="+menu.isShown()+", seek="+seek.isShown()+", focus="+activity.hasWindowFocus());
        if(mismatch!=null)throw new AssertionError(stage+" ("+mismatch+")");
    }
    private void awaitSettings()throws Exception{
        // A busy emulator can take longer than one animation to transfer focus.
        // Wait only for this transition. Keep the actual hide deadlines fixed.
        long end=SystemClock.uptimeMillis()+3000;
        while(main(activity::hasWindowFocus) && SystemClock.uptimeMillis()<end)SystemClock.sleep(50);
        expect(true,false,"Settings failed to open");
    }
    private void checkPreferences(SharedPreferences prefs)throws Exception{
        for(boolean enabled:new boolean[]{false,true}){
            tap(point(menu,.5f));
            awaitSettings();
            prefs.edit().putBoolean("hudAutoHide",enabled).putInt("hudSeconds",2).apply();
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            SystemClock.sleep(1300);
            expect(true,true,"Controls disappeared before the selected delay");
            SystemClock.sleep(1300);
            expect(!enabled,true,"HUD did not follow the updated settings");
        }
    }
    private void check()throws Exception{
        // The activity may have launched with a custom delay or auto-hide disabled.
        // Returning from settings arms the timer with the cleared defaults.
        test.runOnMainSync(()->menu.performClick());
        awaitSettings();
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        int[] button=point(menu,.5f);
        SystemClock.sleep(5700);
        expect(false,true,"Idle controls still visible");
        tap(button);SystemClock.sleep(500);
        expect(true,true,"Wake tap opened the hidden menu or hid the timeline");
        tap(button);SystemClock.sleep(5400);
        expect(true,false,"Settings lost focus or idle timer continued over settings");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        SystemClock.sleep(4200);
        expect(true,true,"Settings dismissal must restore a full idle interval");
        SystemClock.sleep(1400);
        expect(false,true,"Timer not restarted after settings");

        int before=main(seek::getProgress);
        int direction=before<seek.getMax()/2?1:-1;
        int[] skip=point(root,direction>0?.75f:.25f);
        tap(skip);SystemClock.sleep(65);tap(skip);
        long limit=SystemClock.uptimeMillis()+3500;
        while(direction*(main(seek::getProgress)-before)<=0 && SystemClock.uptimeMillis()<limit)
            SystemClock.sleep(80);
        if(direction*(main(seek::getProgress)-before)<=0)throw new AssertionError("Double tap lost on wake");
        expect(true,true,"Double tap failed to reveal the HUD");

        int[] target=point(seek,.62f);
        long down=SystemClock.uptimeMillis();
        touch(down,MotionEvent.ACTION_DOWN,point(seek,.25f));
        try{
            touch(down,MotionEvent.ACTION_MOVE,target);SystemClock.sleep(5400);
            expect(true,true,"HUD disappeared during seek drag");
        }finally{touch(down,MotionEvent.ACTION_UP,target);}
        test.runOnMainSync(activity::calibrateCamera);
        SystemClock.sleep(5400);
        expect(false,true,"HUD covered calibration");
        if(!main(()->find(root,"Drag camera center and horizon").isShown()))
            throw new AssertionError("Calibration disappeared");
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);SystemClock.sleep(500);
        expect(true,true,"Back did not restore the HUD");
    }
}
