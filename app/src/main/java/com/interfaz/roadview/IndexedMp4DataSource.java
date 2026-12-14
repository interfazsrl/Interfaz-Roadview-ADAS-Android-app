package com.interfaz.roadview;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaDataSource;
import android.net.Uri;
import android.system.ErrnoException;
import android.system.Os;
import java.io.IOException;

/** Read-only virtual index. The selected video is never changed or copied. */
final class IndexedMp4DataSource extends MediaDataSource implements FragmentedMp4Index.Reader {
    private final AssetFileDescriptor asset;
    private final long size;
    private FragmentedMp4Index index;
    private boolean closed;
    static IndexedMp4DataSource open(Context c,Uri uri)throws IOException{
        IndexedMp4DataSource s=new IndexedMp4DataSource(c,uri);
        try{
            s.index=FragmentedMp4Index.build(s);
            if(s.index==null){s.close();return null;}
            return s;
        }catch(IOException|RuntimeException e){s.close();throw e;}
    }
    private IndexedMp4DataSource(Context c,Uri uri)throws IOException{
        asset=c.getContentResolver().openAssetFileDescriptor(uri,"r");
        if(asset==null)throw new IOException("Video file unavailable");
        try{size=asset.getLength()>=0?asset.getLength():Os.fstat(asset.getFileDescriptor()).st_size-asset.getStartOffset();}
        catch(ErrnoException e){asset.close();throw new IOException(e);}
    }
    long durationUs(){return index.durationUs;}
    int segmentCount(){return index.segments;}
    @Override public long length(){return size;}
    @Override public void read(long at,byte[] out,int offset,int count)throws IOException{
        if(closed)throw new IOException("Video source closed");
        try{
            for(int done=0;done<count;){
                int n=Os.pread(asset.getFileDescriptor(),out,offset+done,count-done,asset.getStartOffset()+at+done);
                if(n<=0)throw new IOException("Incomplete video file");done+=n;
            }
        }catch(ErrnoException e){throw new IOException(e);}
    }
    @Override public int readAt(long at,byte[] out,int offset,int count)throws IOException{return index.read(this,at,out,offset,count);}
    @Override public long getSize(){return index.sourceEnd+index.sidx.length;}
    @Override public void close()throws IOException{if(!closed){closed=true;asset.close();}}
}
