package com.interfaz.roadview;

import android.content.*;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.*;

final class LaneArchive {
    static void write(Context app,String data,Bitmap frame,String source,long ms) throws IOException {
        ContentResolver cr=app.getContentResolver();
        ContentValues values=new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME,"RoadView-"+source+"-"+ms+"-"+UUID.randomUUID().toString().substring(0,8)+".zip");
        values.put(MediaStore.MediaColumns.MIME_TYPE,"application/zip");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/RoadView");
        values.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri uri=cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        if(uri==null)throw new IOException("Cannot create archive");
        boolean committed=false;
        try {
            try(OutputStream out=cr.openOutputStream(uri,"w")){
                if(out==null)throw new IOException("No download stream");
                try(ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(out))){
                    zip.putNextEntry(new ZipEntry("frame.jpg"));
                    if(!frame.compress(Bitmap.CompressFormat.JPEG,96,zip))throw new IOException("JPEG failed");
                    zip.closeEntry();zip.putNextEntry(new ZipEntry("lanes.json"));
                    zip.write(data.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
                }
            }
            values.clear();values.put(MediaStore.MediaColumns.IS_PENDING,0);
            if(cr.update(uri,values,null,null)!=1)throw new IOException("Cannot finish export");
            committed=true;
        } finally {
            if(!committed)cr.delete(uri,null,null);
        }
    }
}
