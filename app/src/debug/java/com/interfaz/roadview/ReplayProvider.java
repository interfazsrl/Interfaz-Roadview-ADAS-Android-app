package com.interfaz.roadview;

/** Debug-only content URI fixture, exercising the same descriptor path as a picker. */
public final class ReplayProvider extends android.content.ContentProvider {
    @Override public boolean onCreate(){return true;}
    @Override public android.os.ParcelFileDescriptor openFile(android.net.Uri uri,String mode)throws java.io.FileNotFoundException{
        String name=uri.getLastPathSegment();
        if(!"r".equals(mode)||!("clip.mp4".equals(name)||"valea-oltului.mp4".equals(name)))throw new java.io.FileNotFoundException();
        return android.os.ParcelFileDescriptor.open(new java.io.File(getContext().getFilesDir(),name),android.os.ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public String getType(android.net.Uri uri){return "video/mp4";}
    @Override public android.database.Cursor query(android.net.Uri u,String[] p,String s,String[] a,String o){return null;}
    @Override public android.net.Uri insert(android.net.Uri u,android.content.ContentValues v){throw new UnsupportedOperationException();}
    @Override public int delete(android.net.Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    @Override public int update(android.net.Uri u,android.content.ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}
