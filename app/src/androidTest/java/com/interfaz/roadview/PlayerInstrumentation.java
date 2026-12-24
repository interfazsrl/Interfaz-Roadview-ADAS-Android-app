package com.interfaz.roadview;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.TextView;
import android.widget.SeekBar;
import android.os.Handler;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;

/** Real Android input/decoder integration test, only shipped in the test APK. */
public final class PlayerInstrumentation extends Instrumentation {
    private RoadView activity;
    private final JSONArray results=new JSONArray();
    private Bundle arguments;
    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);this.arguments=arguments;start();}
    private void waitMs(long ms){SystemClock.sleep(ms);}
    private Object field(String name)throws Exception{Field f=RoadView.class.getDeclaredField(name);f.setAccessible(true);return f.get(activity);}
    private long position()throws Exception{return (long)field("position");}
    private boolean paused()throws Exception{return (boolean)field("paused");}
    private float rate()throws Exception{
        float[] value={0};CountDownLatch done=new CountDownLatch(1);
        ((Handler)field("worker")).post(()->{try{value[0]=((ClipSource)field("source")).playbackRate();}
            catch(Exception e){android.util.Log.e("RoadViewPlayerTest","Read rate",e);}finally{done.countDown();}});
        if(!done.await(5,TimeUnit.SECONDS))throw new AssertionError("Rate worker is blocked");return value[0];
    }
    private void selectRate(float target)throws Exception{
        for(int i=0;i<15 && Math.abs(rate()-target)>.001f;i++){show();button(rate()<target?"Increase playback speed":"Decrease playback speed");}
        check("select playback rate "+target,Math.abs(rate()-target)<.001f);
    }
    private long playbackAdvance(long ms)throws Exception{long before=displayed();waitMs(ms);return displayed()-before;}
    private long displayed()throws Exception{
        long[] pts={-1};CountDownLatch done=new CountDownLatch(1);
        ((Handler)field("worker")).post(()->{try{
            Engine engine=(Engine)field("engine");int[] image=engine==null?null:engine.snapshot();
            if(image!=null)pts[0]=((long)image[3]<<32)|(image[2]&0xffffffffL);
        }catch(Exception ignored){}finally{done.countDown();}});
        if(!done.await(5,TimeUnit.SECONDS))throw new AssertionError("Frame worker is blocked");
        return pts[0];
    }
    private long potholeFrames()throws Exception{
        long[] count={0};CountDownLatch done=new CountDownLatch(1);
        ((Handler)field("worker")).post(()->{try{count[0]=((Engine)field("engine")).potholeWarningFrames;}catch(Exception ignored){}finally{done.countDown();}});
        if(!done.await(5,TimeUnit.SECONDS))throw new AssertionError("Frame worker is blocked");return count[0];
    }
    private boolean reaches(long target,long tolerance)throws Exception{
        long until=SystemClock.elapsedRealtime()+12000;
        do{long pts=displayed();if(Math.abs(pts-target)<=tolerance)return true;waitMs(100);}while(SystemClock.elapsedRealtime()<until);
        return false;
    }
    private boolean movedAfterHold(long before,int direction)throws Exception{
        long until=SystemClock.elapsedRealtime()+12000;
        do{long pts=displayed();if(pts>=0 && direction*(pts-before)>3000)return true;waitMs(100);}while(SystemClock.elapsedRealtime()<until);
        return false;
    }
    private void saveDisplayed(String name)throws Exception{
        CountDownLatch done=new CountDownLatch(1);Throwable[] failure={null};
        ((Handler)field("worker")).post(()->{try{
            int[] data=((Engine)field("engine")).snapshot();
            if(data==null)throw new AssertionError("No actual image to save");
            Bitmap bitmap=Bitmap.createBitmap(data,4,data[0],data[0],data[1],Bitmap.Config.ARGB_8888);
            long pts=((long)data[3]<<32)|(data[2]&0xffffffffL);
            try(FileOutputStream s=new FileOutputStream(new File(getTargetContext().getFilesDir(),name+"-"+pts+".png"))){bitmap.compress(Bitmap.CompressFormat.PNG,100,s);}bitmap.recycle();
        }catch(Throwable e){failure[0]=e;}finally{done.countDown();}});
        if(!done.await(10,TimeUnit.SECONDS))throw new AssertionError("Capture timed out");
        if(failure[0]!=null)throw new AssertionError(failure[0]);
    }
    private View find(View v,String description){
        if(description.contentEquals(v.getContentDescription()==null?"":v.getContentDescription()))return v;
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View r=find(g.getChildAt(i),description);if(r!=null)return r;}}
        return null;
    }
    private View element(String desc){return find(activity.getWindow().getDecorView(),desc);}
    private View findText(View view,String text){
        if(view instanceof TextView && text.contentEquals(((TextView)view).getText()))return view;
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View result=findText(group.getChildAt(i),text);if(result!=null)return result;}}
        return null;
    }
    private void signSettings()throws Exception{
        android.content.SharedPreferences prefs=getTargetContext().getSharedPreferences("settings",0);
        int oldMask=SignSettings.mask(prefs),oldSeconds=SignSettings.durations(prefs)[2];LayerPanel[] panel={null};
        try{
            runOnMainSync(()->{panel[0]=new LayerPanel(activity,131071,v->{});panel[0].show();findText(panel[0].getWindow().getDecorView(),"Signs").performClick();});
            waitMs(300);View root=panel[0].getWindow().getDecorView();boolean[] shown={false};int[] bounds=new int[3];
            runOnMainSync(()->{
                android.widget.Switch item=(android.widget.Switch)findText(root,"Give way");shown[0]=item.isShown();item.performClick();
                SeekBar slider=(SeekBar)find(root,"Give way display duration");int[] p=new int[2];slider.getLocationOnScreen(p);
                bounds[0]=p[0]+slider.getPaddingLeft();bounds[1]=p[1]+slider.getHeight()/2;bounds[2]=slider.getWidth()-slider.getPaddingLeft()-slider.getPaddingRight();
            });
            check("individual sign display switch",shown[0] && (SignSettings.mask(prefs)^oldMask)==(1<<2));
            long down=SystemClock.uptimeMillis();touch(down,MotionEvent.ACTION_DOWN,bounds[0]+bounds[2]*.34f,bounds[1]);
            touch(down,MotionEvent.ACTION_UP,bounds[0]+bounds[2]*.34f,bounds[1]);waitMs(200);
            check("sign duration touch control",SignSettings.durations(prefs)[2]>=10 && SignSettings.durations(prefs)[2]<=12);
            Bitmap shot=getUiAutomation().takeScreenshot();try(FileOutputStream s=new FileOutputStream(new File(getTargetContext().getFilesDir(),"sign-settings.png"))){shot.compress(Bitmap.CompressFormat.PNG,100,s);}shot.recycle();
        }finally{prefs.edit().putInt("signDisplayMask",oldMask).putInt("signSeconds2",oldSeconds).apply();runOnMainSync(()->{if(panel[0]!=null)panel[0].dismiss();});}
    }
    private boolean shown(String desc){boolean[] value={false};runOnMainSync(()->{View v=element(desc);value[0]=v!=null && v.isShown();});return value[0];}
    private void touch(long down,int action,float x,float y){MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);sendPointerSync(e);e.recycle();}
    private void tap(float x,float y){long down=SystemClock.uptimeMillis();touch(down,MotionEvent.ACTION_DOWN,x,y);waitMs(45);touch(down,MotionEvent.ACTION_UP,x,y);}
    private void doubleTap(float x,float y){tap(x,y);waitMs(65);tap(x,y);waitMs(500);}
    private void button(String desc){int[] point=new int[2];runOnMainSync(()->{View v=element(desc);v.getLocationOnScreen(point);point[0]+=v.getWidth()/2;point[1]+=v.getHeight()/2;});tap(point[0],point[1]);waitMs(400);}
    private void show(){if(!shown("Video position")){tap(640,350);waitMs(450);}}
    private void dragTo(float fraction){
        show();int[] bounds=new int[4];runOnMainSync(()->{View v=element("Video position");int[] p=new int[2];v.getLocationOnScreen(p);bounds[0]=p[0]+v.getPaddingLeft();bounds[1]=p[1]+v.getHeight()/2;bounds[2]=v.getWidth()-v.getPaddingLeft()-v.getPaddingRight();});
        float target=bounds[0]+bounds[2]*fraction;long down=SystemClock.uptimeMillis();
        touch(down,MotionEvent.ACTION_DOWN,bounds[0]+bounds[2]*.8f,bounds[1]);
        for(int i=1;i<=8;i++){waitMs(45);touch(down,MotionEvent.ACTION_MOVE,bounds[0]+bounds[2]*(.8f+(fraction-.8f)*i/8),bounds[1]);}
        touch(down,MotionEvent.ACTION_UP,target,bounds[1]);waitMs(900);
    }
    private long dragThumb(float fraction)throws Exception{
        show();int[] bounds=new int[4];float[] old={0};
        runOnMainSync(()->{SeekBar v=(SeekBar)element("Video position");int[] p=new int[2];v.getLocationOnScreen(p);
            bounds[0]=p[0]+v.getPaddingLeft();bounds[1]=p[1]+v.getHeight()/2;
            bounds[2]=v.getWidth()-v.getPaddingLeft()-v.getPaddingRight();old[0]=(float)v.getProgress()/v.getMax();});
        long down=SystemClock.uptimeMillis();touch(down,MotionEvent.ACTION_DOWN,bounds[0]+bounds[2]*old[0],bounds[1]);
        for(int i=1;i<=12;i++){waitMs(50);touch(down,MotionEvent.ACTION_MOVE,bounds[0]+bounds[2]*(old[0]+(fraction-old[0])*i/12),bounds[1]);}
        int[] progress={0};runOnMainSync(()->progress[0]=((SeekBar)element("Video position")).getProgress());
        check("thumb follows finger before release to "+fraction,Math.abs(progress[0]-fraction*10000)<150);
        touch(down,MotionEvent.ACTION_UP,bounds[0]+bounds[2]*fraction,bounds[1]);
        return (long)field("duration")*progress[0]/10000;
    }
    private void hold(float x,long ms){long down=SystemClock.uptimeMillis();touch(down,MotionEvent.ACTION_DOWN,x,350);waitMs(ms);touch(down,MotionEvent.ACTION_UP,x,350);waitMs(700);}
    private void check(String name,boolean ok)throws Exception{
        JSONObject row=new JSONObject().put("name",name).put("passed",ok).put("position_ms",position()).put("displayed_ms",displayed()).put("paused",paused());results.put(row);
        android.util.Log.i("RoadViewPlayerTest",row.toString());
    }
    // Run on the landscape API 33 lab emulator, with its normal visible system bars.
    private void checkWindow(String stage,View target,boolean cc4){
        waitMs(800);
        waitForIdleSync();
        int[] values=new int[4];
        runOnMainSync(()->{
            int[] p=new int[2];
            target.getLocationInWindow(p);
            WindowInsets insets=target.getRootWindowInsets();
            if(android.os.Build.VERSION.SDK_INT>=30){
                values[0]=insets.getInsets(WindowInsets.Type.statusBars()).top;
                values[2]=insets.isVisible(WindowInsets.Type.statusBars()) ? 1 : 0;
            }else{
                // Stable insets include the hidden status bar on Android 10.
                android.graphics.Rect visible=new android.graphics.Rect();
                target.getWindowVisibleDisplayFrame(visible);
                values[0]=visible.top;
                values[2]=visible.top>0 ? 1 : 0;
            }
            values[1]=p[1];
            values[3]=target.isShown() ? 1 : 0;
        });
        if(values[3]==0 || values[2]!=(cc4?1:0) || values[1]<values[0]
                || (stage.startsWith("content") && values[1]!=values[0]))
            throw new AssertionError(stage+" [bar, top, visible, shown] "+java.util.Arrays.toString(values));
    }
    private void windowMode(boolean cc4)throws Exception{
        View root=(View)field("root");
        checkWindow("content",root,cc4);
        View preview=(View)field("preview");
        long timeout=SystemClock.elapsedRealtime()+12000;
        while(displayed()<0 && SystemClock.elapsedRealtime()<timeout)waitMs(150);
        if(displayed()<0)throw new AssertionError("Missing video frame");
        checkWindow("menu button",element("Open RoadView menu"),cc4);
        runOnMainSync(()->{
            if(preview.getLeft()>0 || preview.getRight()<root.getWidth() ||
                    preview.getTop()>0 || preview.getBottom()<root.getHeight() ||
                    Math.abs(preview.getWidth()*9-preview.getHeight()*16)>16 ||
                    Math.abs(preview.getLeft()+preview.getRight()-root.getWidth())>1 ||
                    Math.abs(preview.getTop()+preview.getBottom()-root.getHeight())>1)
                throw new AssertionError("Expected centered 16:9 video filling the entire app window");
        });
        LayerPanel[] panel={null};
        int[] flags={131071};
        runOnMainSync(()->{panel[0]=new LayerPanel(activity,flags[0],v->flags[0]=v);panel[0].show();});
        View dialog=panel[0].getWindow().getDecorView();
        checkWindow("settings",findText(dialog,"Done"),cc4);
        runOnMainSync(()->findText(dialog,"Privacy").performClick());
        checkWindow("privacy",findText(dialog,"RoadView privacy policy"),cc4);
        if(findText(dialog,"Files you save")==null || findText(dialog,"Contact")==null)
            throw new AssertionError("Missing offline privacy details");
        runOnMainSync(()->findText(dialog,"Lanes").performClick());
        checkWindow("lane key",findText(dialog,"Centered"),cc4);
        runOnMainSync(()->findText(dialog,"Road markings").performClick());
        if(flags[0]!=65535 || findText(dialog,"Dashed line")==null)throw new AssertionError("Road markings mode");
        checkAccent(findText(dialog,"Road markings"));
        runOnMainSync(()->findText(dialog,"Lane centering").performClick());
        if(flags[0]!=131071 || findText(dialog,"Near the edge")==null)throw new AssertionError("Centering mode");
        checkAccent(findText(dialog,"Lane centering"));
        runOnMainSync(()->{
            findText(dialog,"Calibration").performClick();
            findText(dialog,"Calibrate center & horizon").performClick();
        });
        checkWindow("calibration",findText(root,"Save"),cc4);
        checkAccent(findText(root,"Save"));
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        checkWindow("content after focus",root,cc4);
        if(field("calibration")!=null || activity.isFinishing())throw new AssertionError("Back should cancel calibration");
    }
    private void checkAccent(View button){
        if(((TextView)button).getCurrentTextColor()!=android.graphics.Color.WHITE)
            throw new AssertionError("Expected a white label on the orange button");
    }
    private static void fingers(View root,long down,int action,float y,float... xs){
        MotionEvent.PointerProperties[] ids=new MotionEvent.PointerProperties[xs.length];
        MotionEvent.PointerCoords[] points=new MotionEvent.PointerCoords[xs.length];
        for(int i=0;i<xs.length;i++){
            ids[i]=new MotionEvent.PointerProperties();ids[i].id=i;ids[i].toolType=MotionEvent.TOOL_TYPE_FINGER;
            points[i]=new MotionEvent.PointerCoords();points[i].x=xs[i];points[i].y=y;points[i].pressure=1;
        }
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,xs.length,ids,points,
                0,0,1,1,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0);
        try{if(!root.dispatchTouchEvent(e))throw new AssertionError("Touch ignored "+action);}
        finally{e.recycle();}
    }

    private void framing()throws Exception{
        ViewGroup root=(ViewGroup)field("root");
        View preview=(View)field("preview");
        CameraFraming[] panel={null};
        CountDownLatch laidOut=new CountDownLatch(1);
        LensSettings[] live={new LensSettings(85,35,0,0,0,0)},saved={null};
        runOnMainSync(()->{
            panel[0]=new CameraFraming(activity,preview,true,live[0],s->live[0]=s,s->saved[0]=s);
            panel[0].addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->laidOut.countDown());
            root.addView(panel[0],-1,-1);
        });
        try{
            if(!laidOut.await(5,TimeUnit.SECONDS))throw new AssertionError("Framing layout timed out");
            java.util.concurrent.FutureTask<Void> verify=new java.util.concurrent.FutureTask<>(()->{
                CameraFraming editor=panel[0];
                float w=preview.getWidth(),h=preview.getHeight(),x=preview.getLeft()+w/2,y=preview.getTop()+h/2;
                if(editor.getWidth()==0 || w==0 || h==0)throw new AssertionError("Missing framing surface");
                long down=SystemClock.uptimeMillis();
                int second=1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT;
                fingers(root,down,MotionEvent.ACTION_DOWN,y,x-.06f*w);
                fingers(root,down,MotionEvent.ACTION_POINTER_DOWN|second,y,x-.06f*w,x+.06f*w);
                fingers(root,down,MotionEvent.ACTION_MOVE,y,x-.12f*w,x+.12f*w);
                fingers(root,down,MotionEvent.ACTION_POINTER_UP|second,y,x-.12f*w,x+.12f*w);
                fingers(root,down,MotionEvent.ACTION_MOVE,y+.04f*h,x-.04f*w);
                fingers(root,down,MotionEvent.ACTION_UP,y+.04f*h,x-.04f*w);
                if(Math.abs(live[0].zoom-2)>.001 || Math.abs(live[0].focusX-.46)>.001 ||
                        Math.abs(live[0].focusY-.48)>.001)throw new AssertionError("Pinch to one-finger pan");
                findText(editor,"+").performClick();
                if(Math.abs(live[0].zoom-2.01)>.001)throw new AssertionError("Zoom increment");
                findText(editor,"\u2212").performClick();
                if(Math.abs(live[0].zoom-2)>.001)throw new AssertionError("Zoom decrement");
                View fit=find(editor,"Keep full frame");
                fit.performClick();
                if(live[0].fullFrame)throw new AssertionError("Perspective selection");
                fit.performClick();
                if(!live[0].fullFrame || live[0].zoom!=1)throw new AssertionError("Restore full view");
                findText(editor,"Original").performClick();
                if(live[0].correction!=0 || live[0].center!=0)throw new AssertionError("Restore original lens");
                find(editor,"Top right zoom out").performClick();
                ((SeekBar)find(editor,"Top right adjustment")).setProgress(57);
                findText(editor,"Done").performClick();
                if(saved[0]==null || saved[0].topRight!=57 || saved[0].topLeft!=0 || saved[0].bottomRight!=0)
                    throw new AssertionError("Save individual corner");
                root.removeView(editor);
                panel[0]=new CameraFraming(activity,preview,false,LensSettings.ORIGINAL,s->live[0]=s,s->saved[0]=s);
                root.addView(panel[0],-1,-1);
                findText(panel[0],"+").performClick();
                findText(panel[0],"Cancel").performClick();
                if(saved[0]!=null || find(panel[0],"Fisheye")!=null)throw new AssertionError("Cancel ADAS framing");
                return null;
            });
            runOnMainSync(verify);
            verify.get();
        }finally{runOnMainSync(()->root.removeView(panel[0]));}
    }
    @Override public void onStart(){
        Bundle result=new Bundle();int code=0;
        try{
            if(arguments!=null){
                String summary=switch(arguments.getString("mode","")){
                    case "phone-sources" -> PhoneCamerasTest.run(getTargetContext());
                    case "front-feed" -> FrontFeedTest.run(getTargetContext());
                    case "camera-scan" -> Cc4ScannerTest.run(getTargetContext());
                    case "camera-report" -> CameraReportTest.run(getTargetContext());
                    case "camera-mapping" -> CameraMappingTest.run(getTargetContext());
                    default -> null;
                };
                if(summary!=null){result.putString("result",summary);finish(0,result);return;}
            }
            if(arguments!=null && "dvr-routing".equals(arguments.getString("mode"))){
                result.putString("result",Cc4DvrRoutingTest.run());
                finish(0,result);return;
            }
            if(arguments!=null && "lens".equals(arguments.getString("mode"))){
                result.putString("result",LensTest.run(getTargetContext()));
                finish(0,result);return;
            }
            Intent intent=new Intent().setClassName(getTargetContext(),"com.interfaz.roadview.ReplayTest").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK);
            if(arguments!=null && arguments.containsKey("fixture"))intent.putExtra("fixture",arguments.getString("fixture"));
            if(arguments!=null && "true".equals(arguments.getString("content")))intent.putExtra("content",true);
            if(arguments!=null && "camera-menu".equals(arguments.getString("mode"))){
                intent.putExtra("deviceModel","phone");
                activity=(RoadView)startActivitySync(intent);
                result.putString("result",CameraMenuTest.run(this,activity));
                finish(0,result);return;
            }
            if(arguments!=null && "framing".equals(arguments.getString("mode"))){
                intent.putExtra("deviceModel","CC4PRO");
                activity=(RoadView)startActivitySync(intent);
                framing();
                result.putString("result","Camera framing gestures and controls passed");
                finish(0,result);return;
            }
            if(arguments!=null && "window".equals(arguments.getString("mode"))){
                String model=arguments.getString("deviceModel","phone");
                intent.putExtra("deviceModel",model);
                activity=(RoadView)startActivitySync(intent);
                windowMode(!"phone".equals(model));
                result.putString("result","Window checks passed for "+model);
                finish(0,result);
                return;
            }
            activity=(RoadView)startActivitySync(intent);
            long until=SystemClock.elapsedRealtime()+20000;
            while(position()<1000 && SystemClock.elapsedRealtime()<until)waitMs(200);
            show();if(!paused())button("Play or pause video");
            if(arguments!=null && "hud".equals(arguments.getString("mode"))){
                result.putString("result",HudTest.run(this,activity));finish(0,result);return;
            }
            if(arguments!=null && "potholes".equals(arguments.getString("mode"))){
                check("pothole layer enabled on upgrade",(((int)field("layers"))&262144)!=0);
                LayerPanel[] panel={null};boolean[] option={false};int[] changed={0};
                runOnMainSync(()->{
                    panel[0]=new LayerPanel(activity,262144,v->changed[0]=v);panel[0].show();
                    android.widget.Switch item=(android.widget.Switch)find(panel[0].getWindow().getDecorView(),"Potholes");
                    option[0]=item!=null && item.isChecked();item.performClick();panel[0].dismiss();
                });
                check("potholes menu switch can be disabled",option[0] && (changed[0]&262144)==0);
                show();if(paused())button("Play or pause video");
                long loadingUntil=SystemClock.elapsedRealtime()+30000;
                do{waitMs(250);displayed();}while(((Engine)field("engine")).stats[8]==0 && SystemClock.elapsedRealtime()<loadingUntil);
                show();if(!paused())button("Play or pause video");
                check("pothole model finishes cold loading",((Engine)field("engine")).stats[8]==1);
                selectRate(1f);long chosen=dragThumb(.02f);check("pothole fixture seek",reaches(chosen,200));
                show();button("Play or pause video");long first=displayed();long warningFramesBefore=potholeFrames();
                if(shown("Video position")){tap(640,350);waitMs(450);}
                long untilEnd=SystemClock.elapsedRealtime()+Math.min(110000,(long)field("duration")+6000),previousWarnings=warningFramesBefore;int screenshots=0;
                while(SystemClock.elapsedRealtime()<untilEnd){
                    waitMs(100);long warningFrames=potholeFrames();
                    if(warningFrames>previousWarnings && screenshots<3){
                        Bitmap shot=getUiAutomation().takeScreenshot();
                        try(FileOutputStream s=new FileOutputStream(new File(getTargetContext().getFilesDir(),String.format(java.util.Locale.US,"potholes-confirmed-%02d.png",screenshots++)))){shot.compress(Bitmap.CompressFormat.PNG,95,s);}shot.recycle();
                    }
                    previousWarnings=warningFrames;
                }
                check("video advances with pothole inference active",displayed()>first+5000);
                check("native pothole branch ready",((Engine)field("engine")).stats[8]==1);
                check("model-driven pothole icons rendered during playback",potholeFrames()>warningFramesBefore);
                android.util.Log.i("RoadViewPlayerTest","Pothole warning frames="+(potholeFrames()-warningFramesBefore));
                result.putString("result","Pothole controls and real playback captured");
            }else if(arguments!=null && "signsettings".equals(arguments.getString("mode"))){
                signSettings();result.putString("result","Individual sign controls checked");
            }else if(arguments!=null && "true".equals(arguments.getString("speed"))){
                check("speed arrows are visible",shown("Increase playback speed") && shown("Decrease playback speed"));
                selectRate(.5f);long chosen=dragThumb(.4f);check("seek at half speed",reaches(chosen,100));
                show();button("Play or pause video");waitMs(700);long half=playbackAdvance(2400);
                check("half-speed decoded timestamps",half>750 && half<1700);
                selectRate(2f);waitMs(700);long twice=playbackAdvance(2400);
                check("double-speed decoded timestamps",twice>half*2.5 && twice<5700);
                show();button("Play or pause video");long before=displayed();hold(200,1900);waitMs(2500);
                check("reverse hold preserves chosen speed",displayed()<before-3000 && paused() && Math.abs(rate()-2f)<.001f);
                before=displayed();hold(1000,1900);waitMs(2500);
                check("forward hold preserves chosen speed",displayed()>before+2500 && paused() && Math.abs(rate()-2f)<.001f);
                chosen=dragThumb(.3f);check("thumb still seeks with speed controls",reaches(chosen,100));
                selectRate(4f);check("upper speed bound",!element("Increase playback speed").isEnabled());
                selectRate(.1f);check("lower speed bound",!element("Decrease playback speed").isEnabled());
                selectRate(1f);show();Bitmap shot=getUiAutomation().takeScreenshot();
                try(FileOutputStream s=new FileOutputStream(new File(getTargetContext().getFilesDir(),"player-speed.png"))){shot.compress(Bitmap.CompressFormat.PNG,100,s);}shot.recycle();
                result.putString("result","Speed controls checked against decoded video timestamps");
            }else if(arguments!=null && arguments.containsKey("fixture")){
                check("initial frame rendered",displayed()>=0);check("pause",paused());
                long total=(long)field("duration");
                check("full original duration available",total>3832000 && total<3834000);
                long selected=dragThumb(.5f);check("long clip scrub displays selected frame",reaches(selected,100) && paused());
                saveDisplayed("seek-middle");
                long target=position()-5000;doubleTap(200,350);check("double left displays earlier frame",reaches(target,300) && paused());
                saveDisplayed("seek-back-five");
                target=position()+5000;doubleTap(1000,350);check("double right displays later frame",reaches(target,300) && paused());
                long before=displayed();hold(200,2400);check("hold left changes actual image backwards",movedAfterHold(before,-1) && paused());
                before=displayed();hold(1000,2400);check("hold right changes actual image forwards",movedAfterHold(before,1) && paused());
                selected=dragThumb(.3f);check("backward drag displays selected frame",reaches(selected,100));
                show();button("Play or pause video");before=displayed();waitMs(1800);check("play continues after backward seeks",displayed()>before+500 && !paused());
                show();button("Play or pause video");
                selected=dragThumb(.98f);check("seek near end of original clip",reaches(selected,100) && paused());
                saveDisplayed("seek-near-end");
                selected=dragThumb(.02f);check("seek from end to start",reaches(selected,100) && paused());
                target=position()-10000;doubleTap(200,350);waitMs(350);doubleTap(200,350);
                check("repeated backwards skip settles",reaches(target,300) && paused());
                selected=dragThumb(.6f);check("second forward drag",reaches(selected,100));
                show();button("Play or pause video");selected=dragThumb(.4f);
                check("drag during playback resumes on chosen frame",reaches(selected,2000) && !paused());
                show();button("Play or pause video");
                waitMs(5500);check("idle hides the HUD and player",!shown("Video position") && !shown("Open RoadView menu"));
                show();check("single tap restores HUD and player",shown("Video position") && shown("Open RoadView menu"));
                tap(640,350);waitMs(450);check("single tap hides only player",!shown("Video position") && shown("Open RoadView menu"));
                show();Bitmap shot=getUiAutomation().takeScreenshot();
                try(FileOutputStream s=new FileOutputStream(new File(getTargetContext().getFilesDir(),"player-046-long.png"))){shot.compress(Bitmap.CompressFormat.PNG,100,s);}shot.recycle();
                result.putString("result","Long clip checks finished");
            }else{
            check("pause",paused());dragTo(.5f);
            check("scrub exact target while paused",position()>=9500 && position()<=10500 && paused());
            waitMs(5500);check("idle hides the HUD and player",!shown("Video position") && !shown("Open RoadView menu"));
            show();check("single tap restores HUD and player",shown("Video position") && shown("Open RoadView menu"));
            tap(640,350);waitMs(450);check("single tap hides only player",!shown("Video position") && shown("Open RoadView menu"));
            doubleTap(200,350);check("double left minus five seconds",position()>=4500 && position()<=5500 && paused());
            doubleTap(1000,350);check("double right plus five seconds",position()>=9500 && position()<=10500 && paused());
            hold(1000,1900);check("hold right advances and restores pause",position()>11000 && paused());
            long before=position();hold(200,1900);check("hold left rewinds and restores pause",position()<before-3000 && paused());
            dragTo(.3f);button("Play or pause video");check("play resumes",!paused());
            dragTo(.5f);check("scrubbing a playing clip resumes playback",!paused() && position()>9500);
            show();button("Play or pause video");dragTo(1f);check("end seek is bounded",position()<=20000 && paused());
            doubleTap(1000,350);check("seek beyond end is bounded",position()<=20000);
            dragTo(0);doubleTap(200,350);check("seek before start is bounded",position()<500);
            show();Bitmap bitmap=getUiAutomation().takeScreenshot();
            try(FileOutputStream s=new FileOutputStream(new File(getTargetContext().getFilesDir(),"player-046.png"))){bitmap.compress(Bitmap.CompressFormat.PNG,100,s);}bitmap.recycle();
            result.putString("result","Player integration checks passed");
            }
            for(int i=0;i<results.length();i++)if(!results.getJSONObject(i).getBoolean("passed"))code=1;
        }catch(Throwable failure){code=1;result.putString("failure",failure.toString());android.util.Log.e("RoadViewPlayerTest","Failed",failure);}
        try{try(FileOutputStream out=new FileOutputStream(new File(getTargetContext().getFilesDir(),"player-046.json"))){out.write(results.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));}}catch(Exception ignored){}
        finish(code,result);
    }
}
