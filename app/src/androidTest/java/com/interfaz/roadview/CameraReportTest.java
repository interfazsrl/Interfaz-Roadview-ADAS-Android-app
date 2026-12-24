package com.interfaz.roadview;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;

/** Uses a private in-memory provider. No camera, DVR or real download required. */
final class CameraReportTest {
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }

    static String run(Context context){
        check("CC4 Pro".equals(CameraReport.model("cc4_PRO")),"CC4 Pro name");
        check("CC4".equals(CameraReport.model("CC4")),"CC4 name");
        check("unknown".equals(CameraReport.model("unrelated device")),"Unexpected model exposed");
        Cc4Scanner.Samples a=new Cc4Scanner.Samples();
        a.frames=7;a.seen.add(10L);a.seen.add(20L);a.seen.add(30L);
        a.green=1;a.blank=2;a.repeatedTimes=4;
        a.preview=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888);
        Cc4Scanner.Result live=new Cc4Scanner.Result(0,a,380,"Live","0 yes  /  5 no");
        a.preview.recycle(); // The text report must never read the thumbnail.
        Cc4Scanner.Result failed=new Cc4Scanner.Result(5,new Cc4Scanner.Samples(),6500,"No frames","unavailable");
        EnumMap<Cc4Input,Integer> saved=new EnumMap<>(Cc4Input.class);
        saved.put(Cc4Input.FRONT,11);
        saved.put(Cc4Input.LEFT,2);
        String text=CameraReport.create(context,2,Arrays.asList(live,failed),saved,
                "ADAS front  ·  DVR 5  ·  AR 2\n0 green  /  4 repeated timestamps\n/private/example\nexample@example.invalid"
                +"\n360 front  ·  DVR 0  ·  AR 2\nReceiving  ·  45 fresh  /  0 duplicate");
        check(text.contains("ADAS front  ·  DVR 5  ·  AR 2") && text.contains("360 front  ·  DVR 0  ·  AR 2"),
                "Front preview comparison incomplete");
        for(String expected:new String[]{"RoadView ","Android API ","SETTING_AR_FORMAT = 2",
                "ADAS front · DVR 11 (saved override, default DVR 5) · configured candidate DVR 0",
                "360 front · DVR 0 (default)","360 left · DVR 2 (saved override, default DVR 2)",
                "DVR 0 · Live · live=yes · 380 ms","DVR 5 · No frames · live=no · 6500 ms",
                "frames=7 fresh=3 green=1 blank=2 repeated timestamps=4","0 yes  /  5 no",
                "Last DVR preview","0 green  /  4 repeated timestamps"})
            check(text.contains(expected),"Missing "+expected);
        check(!text.contains("example") && !text.contains("Bitmap"),"Unexpected report details");
        String empty=CameraReport.create(context,1,Collections.emptyList(),Collections.emptyMap(),null);
        check(empty.contains("ADAS front · DVR 5 (default)") && empty.contains("No channels tested")
                && !empty.contains("Last DVR preview") && !empty.contains("live="),"Previous scan leaked");
        try{
            verifySave(text,false);
            verifySave(text,true);
        }catch(IOException e){throw new AssertionError("Text export",e);}
        return "Camera report assignments, session counters, UTF-8 export and rollback passed";
    }

    private static void verifySave(String report,boolean fail)throws IOException{
        ParcelFileDescriptor[] pipe=ParcelFileDescriptor.createPipe();
        class Downloads extends ContentProvider {
            boolean published,deleted;
            @Override public boolean onCreate(){return true;}
            @Override public String getType(Uri uri){return "text/plain";}
            @Override public Uri insert(Uri uri,ContentValues values){
                check(MediaStore.Downloads.EXTERNAL_CONTENT_URI.equals(uri),"Wrong collection");
                check(values.getAsInteger(MediaStore.MediaColumns.IS_PENDING)==1,"Visible before write");
                check("text/plain".equals(values.getAsString(MediaStore.MediaColumns.MIME_TYPE)),"MIME");
                check((Environment.DIRECTORY_DOWNLOADS+"/RoadView").equals(
                        values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH)),"Save location");
                check(values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME).endsWith(".txt"),"Extension");
                return Uri.withAppendedPath(uri,"1");
            }
            @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
                return pipe[1];
            }
            @Override public int update(Uri uri,ContentValues values,String where,String[] args){
                check(values.getAsInteger(MediaStore.MediaColumns.IS_PENDING)==0,"Pending after write");
                published=!fail;
                return fail?0:1;
            }
            @Override public int delete(Uri uri,String where,String[] args){deleted=true;return 1;}
            @Override public Cursor query(Uri uri,String[] columns,String where,String[] args,String order){
                MatrixCursor out=new MatrixCursor(columns);
                out.addRow(new Object[]{"report (1).txt"});
                return out;
            }
        }
        Downloads downloads=new Downloads();
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(pipe[0])){
            try{
                String path=CameraReport.save(ContentResolver.wrap(downloads),report);
                check(!fail && "Downloads/RoadView/report (1).txt".equals(path),"Actual filename");
            }catch(IOException e){if(!fail)throw e;}
            finally{pipe[1].close();}
            check(downloads.deleted==fail && downloads.published!=fail,"Commit or rollback");
            for(byte b:report.getBytes(StandardCharsets.UTF_8))
                check(in.read()==(b&255),"Changed UTF-8 data");
            check(in.read()==-1,"Unexpected bytes");
        }
    }
}
