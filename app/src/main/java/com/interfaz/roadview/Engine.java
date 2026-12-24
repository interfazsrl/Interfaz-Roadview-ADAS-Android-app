package com.interfaz.roadview;

import android.content.Context;
import android.graphics.Rect;
import android.media.Image;
import android.view.Surface;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

// Called from a single frame worker. Inference runs independently in native code.
final class Engine implements AutoCloseable {
    static { System.loadLibrary("roadview"); }
    private static native long open(String dir,int profile,boolean gpu);
    private static native void close(long handle);
    private static native void clear(long handle);
    private static native void configureSigns(long handle,int mask,int[] seconds);
    private final android.content.SharedPreferences preferences;
    private int signMask=-1;
    private int[] signSeconds;
    private static native int draw(long handle, Surface target, ByteBuffer y, ByteBuffer u, ByteBuffer v,
            int sy,int su,int sv,int pu,int pv,int x,int top,int w,int h,int rotation,long ms,float[] metrics,
            int flags,float referenceX,float horizon,float viewport,boolean checkCamera,boolean wideSide);
    private static native int[] capture(long handle);
    int[] snapshot(){return capture(handle);}
    private long handle;
    final float[] stats=new float[11];
    long potholeWarningFrames;
    private int previousRotation=-1;

    Engine(Context context,int profile,boolean gpu) throws IOException {
        preferences=context.getSharedPreferences("settings",0);
        File dir=new File(context.getFilesDir(),"models-046-5021c54d-16442be3");
        if(!dir.isDirectory() && !dir.mkdirs())throw new IOException("Cannot prepare model directory");
        String stem=profile==1 ? "yolox-nano":"yolox-tiny";
        for(String name:new String[]{stem+".param",stem+".bin","signs.param","signs.bin","speed-digits.onnx","road-damage.param","road-damage.bin"}) {
            File file=new File(dir,name);
            try(android.content.res.AssetFileDescriptor asset=context.getAssets().openFd(name)){
                if(file.isFile() && file.length()==asset.getLength())continue;
                File temp=File.createTempFile("net-",".part",dir);
                try(InputStream in=asset.createInputStream(); FileOutputStream out=new FileOutputStream(temp)) {
                    byte[] buf=new byte[65536];
                    for(int n;(n=in.read(buf))>0;)out.write(buf,0,n);
                    if(temp.length()!=asset.getLength())throw new IOException("Incomplete model");
                }
                Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }
        }
        handle=open(dir.getAbsolutePath(),profile,gpu);
        if(handle==0)throw new IOException("Cannot start detector");
    }
    void reset(){clear(handle);}
    int render(Image image,ByteBuffer rgba,int width,int height,Surface target,int rotation,long time,
               int layers,float referenceX,float horizon,float viewport,boolean checkCamera,boolean wideSide) {
        if(target==null || !target.isValid() || handle==0)return 0;
        int mask=SignSettings.mask(preferences);int[] seconds=SignSettings.durations(preferences);
        if(mask!=signMask || !java.util.Arrays.equals(seconds,signSeconds)){
            configureSigns(handle,mask,seconds);signMask=mask;signSeconds=seconds;
        }
        if(previousRotation!=rotation){reset();previousRotation=rotation;}
        int rendered;
        if(rgba!=null){
            rendered=draw(handle,target,rgba,null,null,width*4,0,0,0,0,0,0,width,height,
                    rotation,time,stats,layers,referenceX,horizon,viewport,checkCamera,wideSide);
        }else{
            Image.Plane[] p=image.getPlanes();
            if(p.length!=3 || p[0].getPixelStride()!=1)return -1;
            Rect r=image.getCropRect();
            rendered=draw(handle,target,p[0].getBuffer().slice(),p[1].getBuffer().slice(),p[2].getBuffer().slice(),
                    p[0].getRowStride(),p[1].getRowStride(),p[2].getRowStride(),
                    p[1].getPixelStride(),p[2].getPixelStride(),r.left,r.top,r.width()&~1,r.height()&~1,
                    rotation,time,stats,layers,referenceX,horizon,viewport,checkCamera,false);
        }
        if(rendered>0 && stats[9]>0)potholeWarningFrames++;
        return rendered;
    }
    public void close(){if(handle!=0){close(handle);handle=0;}}
}
