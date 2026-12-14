package com.interfaz.roadview;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;

/** Real Android input/decoder integration test, only shipped in the test APK. */
public final class PlayerInstrumentation extends Instrumentation {
    private RoadView activity;
    private final JSONArray results=new JSONArray();
    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);start();}
    private void waitMs(long ms){SystemClock.sleep(ms);}
    private Object field(String name)throws Exception{Field f=RoadView.class.getDeclaredField(name);f.setAccessible(true);return f.get(activity);}
    private long position()throws Exception{return (long)field("position");}
    private boolean paused()throws Exception{return (boolean)field("paused");}
    private View find(View v,String description){
        if(description.contentEquals(v.getContentDescription()==null?"":v.getContentDescription()))return v;
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View r=find(g.getChildAt(i),description);if(r!=null)return r;}}
        return null;
    }
    private View element(String desc){return find(activity.getWindow().getDecorView(),desc);}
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
    private void hold(float x,long ms){long down=SystemClock.uptimeMillis();touch(down,MotionEvent.ACTION_DOWN,x,350);waitMs(ms);touch(down,MotionEvent.ACTION_UP,x,350);waitMs(700);}
    private void check(String name,boolean ok)throws Exception{
        JSONObject row=new JSONObject().put("name",name).put("passed",ok).put("position_ms",position()).put("paused",paused());results.put(row);
        android.util.Log.i("RoadViewPlayerTest",row.toString());if(!ok)throw new AssertionError(name);
    }
    @Override public void onStart(){
        Bundle result=new Bundle();int code=0;
        try{
            Intent intent=new Intent().setClassName(getTargetContext(),"com.interfaz.roadview.ReplayTest").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK);
            activity=(RoadView)startActivitySync(intent);
            long until=SystemClock.elapsedRealtime()+20000;
            while(position()<1000 && SystemClock.elapsedRealtime()<until)waitMs(200);
            show();if(!paused())button("Play or pause video");
            check("pause",paused());dragTo(.5f);
            check("scrub exact target while paused",position()>=9500 && position()<=10500 && paused());
            waitMs(5500);check("auto-hide preserves application menu",!shown("Video position") && shown("Open RoadView menu"));
            show();check("single tap restores controls",shown("Video position"));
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
        }catch(Throwable failure){code=1;result.putString("failure",failure.toString());android.util.Log.e("RoadViewPlayerTest","Failed",failure);}
        try{try(FileOutputStream out=new FileOutputStream(new File(getTargetContext().getFilesDir(),"player-046.json"))){out.write(results.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));}}catch(Exception ignored){}
        finish(code,result);
    }
}
