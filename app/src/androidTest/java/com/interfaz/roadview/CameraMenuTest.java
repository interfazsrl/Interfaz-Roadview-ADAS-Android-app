package com.interfaz.roadview;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/** Run on the camera-enabled test AVD, with CAMERA already granted. */
final class CameraMenuTest {
    private final Instrumentation test;
    private final RoadView host;
    private LayerPanel menu;
    private View root;

    private CameraMenuTest(Instrumentation test,RoadView host){this.test=test;this.host=host;}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private <T> T ui(Callable<T> read)throws Exception{
        FutureTask<T> call=new FutureTask<>(read);
        test.runOnMainSync(call);
        try{return call.get();}
        catch(ExecutionException error){throw new AssertionError(error.getCause());}
    }
    private void await(String stage,long timeout,Callable<Boolean> ready)throws Exception{
        long end=SystemClock.uptimeMillis()+timeout;
        do{
            if(ui(ready))return;
            SystemClock.sleep(80);
        }while(SystemClock.uptimeMillis()<end);
        throw new AssertionError("Timed out waiting for "+stage);
    }
    private static Object field(Class<?> owner,Object instance,String name)throws Exception{
        Field f=owner.getDeclaredField(name);f.setAccessible(true);return f.get(instance);
    }
    private static View find(View v,String name){
        if(v.getVisibility()!=View.VISIBLE)return null;
        if(name.equals(v.getContentDescription()) || v instanceof TextView text && name.contentEquals(text.getText()))return v;
        if(v instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View child=find(group.getChildAt(i),name);
            if(child!=null)return child;
        }
        return null;
    }
    private View item(String name){
        View v=find(root,name);
        check(v!=null,"Missing "+name);
        return v;
    }
    private void click(String name){
        View v=item(name);
        check(v.isEnabled() && v.performClick(),"Could not click "+name);
    }
    private void verifyDisplay(){
        click("User interface settings");
        SeekBar scale=(SeekBar)item("Interface size");
        check(scale.getMax()*5+65==host.scaleLimit(),"Scale bounds");
        int initial=scale.getProgress();
        scale.setProgress(initial==0?scale.getMax():0);
        check(item("Apply").isEnabled(),"Scale change did not enable Apply");
        click("Reset");
        check(65+scale.getProgress()*5==host.defaultScale(),"Reset did not select the phone default");
        scale.setProgress(initial);
        check(!item("Apply").isEnabled(),"Unchanged scale must not restart playback");
        Switch hide=(Switch)item("Auto-hide controls");
        hide.setChecked(false);
        check(find(root,"Auto-hide delay")==null,"Timeout visible while disabled");
        hide.setChecked(true);
        check(((SeekBar)item("Auto-hide delay")).getMax()==59,"Expected 1 to 60 seconds");
    }
    private void assignAll(PhoneCameras.Entry entry)throws Exception{
        click("Assign "+entry.label);
        CameraSetup setup=(CameraSetup)field(LayerPanel.class,menu,"camera");
        AlertDialog dialog=(AlertDialog)field(CameraSetup.class,setup,"choice");
        ListView list=dialog.getListView();
        check(list.getCount()==6,"Expected six camera positions");
        for(int i=0;i<6;i++){
            check(CameraAssignments.ROLES[i].label.equals(list.getItemAtPosition(i)),"Incorrect position "+i);
            list.performItemClick(list.getAdapter().getView(i,null,list),i,list.getItemIdAtPosition(i));
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    }
    private int exercise(List<PhoneCameras.Entry> inputs)throws Exception{
        ui(()->{
            host.openCameraSetup();
            menu=(LayerPanel)field(RoadView.class,host,"settings");
            root=menu.getWindow().getDecorView();
            return null;
        });
        await("phone enumeration",7000,()->find(root,"Scan camera sources")!=null);
        ui(()->{
            check(item("Assigned sources").isSelected(),"Assignment tab not selected");
            for(PhoneCameras.Entry entry:inputs)item("Assign "+entry.label);
            click("Scan camera sources");
            return null;
        });
        await("scanned Camera2 thumbnails",8000L*inputs.size()+6000,()->{
            if(find(root,"Scan camera sources")==null)return false;
            for(PhoneCameras.Entry entry:inputs){
                if(find(root,"Adjust "+entry.label) instanceof ImageView image && image.getDrawable()!=null)return true;
            }
            return false;
        });
        PhoneCameras.Entry live=ui(()->{
            PhoneCameras.Entry camera=inputs.stream().filter(e->find(root,"Adjust "+e.label)!=null)
                    .findFirst().orElseThrow(()->new AssertionError("Thumbnail disappeared"));
            assignAll(camera);return camera;
        });
        await("six saved roles",4000,()->{
            EnumMap<Cc4Input,String> roles=CameraAssignments.phone(host);
            return roles.size()==6 && roles.values().stream().allMatch(live.id::equals);
        });
        ui(()->{click("Adjust "+live.label);return null;});
        await("live viewport",14000,()->find(root,"Live camera preview") instanceof ImageView image && image.getDrawable()!=null);
        ui(()->{
            ImageView image=(ImageView)item("Live camera preview");
            check(item("Viewport adjustment").isSelected(),"Thumbnail did not open the editor");
            click("Reset viewport");click("Zoom in");
            check(((SeekBar)item("Zoom adjustment")).getProgress()==1,"Zoom step");
            if(item("Lens controls").isEnabled()){
                click("Lens controls");item("Fisheye adjustment");item("Full frame");
                click("Corners controls");item("Bottom right adjustment");
            }
            click("Assigned sources");
            check(image.getDrawable()==null && find(root,"Live camera preview")==null,"Viewport still active");
            menu.pauseCamera();
            check(find(root,"Scan camera sources")==null,"Camera page remained active on pause");
            menu.resumeCamera();item("Scan camera sources");
            verifyDisplay();
            check(find(root,"Assigned sources")==null,"Camera page still open");
            click("Camera setup settings");return null;
        });
        await("camera tab reopening",7000,()->find(root,"Scan camera sources")!=null);
        return inputs.size();
    }
    static String run(Instrumentation test,RoadView host)throws Exception{
        check(!host.usesSystemBars() && host.permission(),"Use phone mode and grant CAMERA on the test AVD");
        List<PhoneCameras.Entry> inputs=PhoneCameras.list(host);
        check(!inputs.isEmpty(),"Enable an emulator test camera");
        CameraMenuTest page=new CameraMenuTest(test,host);
        EnumMap<Cc4Input,String> before=CameraAssignments.phone(host);
        SharedPreferences prefs=host.getSharedPreferences("settings",0);
        SharedPreferences.Editor restore=prefs.edit();
        if(prefs.contains("hudAutoHide"))restore.putBoolean("hudAutoHide",prefs.getBoolean("hudAutoHide",true));
        else restore.remove("hudAutoHide");
        try{
            CameraAssignments.savePhone(host,new EnumMap<>(Cc4Input.class));
            int count=page.exercise(inputs);
            return "Phone camera menu passed for "+count+" inputs, six assignments, live viewport, tabs, scale and auto-hide";
        }finally{
            try{page.ui(()->{if(page.menu!=null)page.menu.dismiss();return null;});}
            finally{CameraAssignments.savePhone(host,before);restore.apply();}
        }
    }
}
