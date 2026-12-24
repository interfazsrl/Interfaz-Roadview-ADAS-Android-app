package com.interfaz.roadview;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Explicit, local CC4 diagnostics. No camera images, system logs or device identifiers. */
final class CameraReport {
    private CameraReport(){}
    private static final AtomicBoolean SAVING=new AtomicBoolean();
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss",Locale.ROOT);

    static String model(String raw){
        if(!Cc4Layout.matches(raw))return "unknown";
        return raw.replaceAll("[\\s_-]","").equalsIgnoreCase("CC4PRO")?"CC4 Pro":"CC4";
    }

    private static String version(Context context,String name){
        try{
            PackageInfo p=context.getPackageManager().getPackageInfo(name,0);
            String v=p.versionName;
            if(v==null || !v.matches("[0-9]{1,9}(\\.[0-9]{1,9}){0,4}(-cc4test|-test[0-9]{1,3})?"))v="unknown";
            return v+" (code "+p.getLongVersionCode()+")";
        }catch(PackageManager.NameNotFoundException | SecurityException e){return "unavailable";}
    }

    // Only the app's short status labels and counters belong here. Reject
    // multiline values, file paths and contact details even in a failure.
    private static String field(String value){
        if(value==null || value.length()>400 || value.trim().isEmpty()
                || !value.replace(" / "," ").replace(". "," ").matches("[a-zA-Z0-9 ,_=+()?\\[\\]·-]+\\.?"))return "unavailable";
        return value.trim();
    }

    static String create(Context context,int format,List<Cc4Scanner.Result> results,
                         Map<Cc4Input,Integer> saved,String lastDvrSummary){
        int reverse=Cc4Input.reverseFormat(context);
        String cockpit;
        try{
            long code=Cc4Input.cockpitVersion(context);
            cockpit=code>=21?"yes":code==0?"not detected":"older version";
        }catch(SecurityException e){cockpit="unknown";}
        StringBuilder text=new StringBuilder("RoadView CC4 camera report\n");
        text.append("RoadView ").append(version(context,context.getPackageName()))
                .append("\nModel ").append(model(Build.MODEL))
                .append("\nAndroid API ").append(Build.VERSION.SDK_INT)
                .append("\nDVR ").append(version(context,"com.spd.dvr"))
                .append("\nCompatible Virtual Cockpit installed · ").append(cockpit)
                .append("\nSETTING_AR_FORMAT = ").append(Cc4Input.formatName(format))
                .append("\nSETTING_REVERSE_CAMERA_FORMAT = ").append(Cc4Input.formatName(reverse))
                .append("\n\nCamera assignments\n");
        for(Cc4Input role:CameraAssignments.ROLES){
            int system=role.channel;
            Integer chosen=saved.get(role);
            text.append(role.label).append(" · DVR ");
            if(chosen==null || !Cc4Dvr.selectable(chosen))text.append(system).append(" (default)");
            else text.append(chosen).append(" (saved override, default DVR ").append(system).append(')');
            int suggested=role.suggestedChannel(format,reverse);
            if(suggested>=0 && suggested!=system)text.append(" · configured candidate DVR ").append(suggested);
            text.append('\n');
        }
        text.append("\nScan results · current session\n");
        if(results.isEmpty())text.append("No channels tested\n");
        for(Cc4Scanner.Result r:results){
            text.append("DVR ").append(r.channel).append(" · ").append(field(r.status))
                    .append(" · live=").append(r.live()?"yes":"no")
                    .append(" · ").append(r.elapsedMs).append(" ms\n  frames=").append(r.frames)
                    .append(" fresh=").append(r.fresh).append(" green=").append(r.green)
                    .append(" blank=").append(r.blank).append(" repeated timestamps=").append(r.repeatedTimes)
                    .append("\n  signals · ").append(field(r.signals)).append('\n');
        }
        if(lastDvrSummary!=null && !lastDvrSummary.trim().isEmpty() && lastDvrSummary.length()<=1000){
            text.append("\nLast DVR preview per front camera\n");
            for(String line:lastDvrSummary.split("\n"))text.append(field(line)).append('\n');
        }
        return text.toString();
    }

    static String save(ContentResolver resolver,String report)throws IOException{
        String name="CC4-camera-"+DATE.format(LocalDateTime.now())+".txt";
        ContentValues values=new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME,name);
        values.put(MediaStore.MediaColumns.MIME_TYPE,"text/plain");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/RoadView");
        values.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri uri=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        if(uri==null)throw new IOException("Cannot create camera report");
        boolean committed=false;
        try{
            try(OutputStream out=resolver.openOutputStream(uri,"w")){
                if(out==null)throw new IOException("Cannot open camera report");
                out.write(report.getBytes(StandardCharsets.UTF_8));
            }
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING,0);
            if(resolver.update(uri,values,null,null)!=1)throw new IOException("Cannot publish camera report");
            committed=true;
        }finally{
            if(!committed)resolver.delete(uri,null,null);
        }
        // A provider can append a suffix when another report has the same name.
        try(Cursor row=resolver.query(uri,new String[]{MediaStore.MediaColumns.DISPLAY_NAME},null,null,null)){
            if(row!=null && row.moveToFirst() && !row.isNull(0))name=row.getString(0);
        }catch(RuntimeException ignored){/* Already saved. Use the requested name. */}
        return "Downloads/RoadView/"+name;
    }

    static void export(Activity activity,String report){
        if(!SAVING.compareAndSet(false,true))return;
        Context app=activity.getApplicationContext();
        new Thread(()->{
            String result;
            try{
                String path=save(app.getContentResolver(),report);
                int split=path.lastIndexOf('/')+1;
                result="Saved to "+path.substring(0,split)+"\n"+path.substring(split);
            }
            catch(IOException | RuntimeException e){result="Could not save camera report.";}
            finally{SAVING.set(false);}
            String message=result;
            activity.runOnUiThread(()->Toast.makeText(app,message,Toast.LENGTH_LONG).show());
        },"RoadView camera report").start();
    }
}
