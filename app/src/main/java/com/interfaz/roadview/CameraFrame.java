package com.interfaz.roadview;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.media.Image;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/** Bounded, in-memory copies for setup only. The camera retains its original buffer. */
final class CameraFrame {
    private CameraFrame(){}
    private static Bitmap bitmap(int[] pixels,int w,int h,int rotation){
        Bitmap raw=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888);
        if(rotation==0)return raw;
        Matrix matrix=new Matrix();matrix.setRotate(rotation);
        Bitmap rotated=Bitmap.createBitmap(raw,0,0,w,h,matrix,false);
        if(rotated!=raw)raw.recycle();
        return rotated;
    }
    static Bitmap rgba(ByteBuffer bytes,int width,int height,int rotation,int maxWidth){
        int w=Math.min(width,maxWidth),h=Math.max(1,Math.round((float)height*w/width));
        int[] pixels=new int[w*h];
        IntBuffer rgba=bytes.duplicate().order(ByteOrder.BIG_ENDIAN).asIntBuffer();
        for(int y=0;y<h;y++){
            int row=(y*height/h)*width;
            for(int x=0;x<w;x++)pixels[y*w+x]=0xff000000|(rgba.get(row+x*width/w)>>>8);
        }
        return bitmap(pixels,w,h,rotation);
    }
    private static final class Plane {
        final ByteBuffer bytes;
        final int offset,stride,step;
        Plane(Image.Plane p){
            bytes=p.getBuffer();offset=bytes.position();stride=p.getRowStride();step=p.getPixelStride();
        }
        int at(int x,int y){return bytes.get(offset+y*stride+x*step)&255;}
    }
    private static int clamp(int n){return Math.min(255,Math.max(0,(n+128)>>8));}
    static Bitmap yuv(Image image,int rotation,int maxWidth){
        Rect crop=image.getCropRect();
        int w=Math.min(maxWidth,crop.width()),h=Math.max(1,Math.round((float)crop.height()*w/crop.width()));
        Image.Plane[] planes=image.getPlanes();
        Plane luma=new Plane(planes[0]),cb=new Plane(planes[1]),cr=new Plane(planes[2]);
        int[] pixels=new int[w*h];
        for(int y=0;y<h;y++){
            int sy=crop.top+y*crop.height()/h;
            for(int x=0;x<w;x++){
                int sx=crop.left+x*crop.width()/w;
                int l=298*(luma.at(sx,sy)-16),u=cb.at(sx/2,sy/2)-128,v=cr.at(sx/2,sy/2)-128;
                pixels[y*w+x]=0xff000000|clamp(l+409*v)<<16|clamp(l-100*u-208*v)<<8|clamp(l+516*u);
            }
        }
        return bitmap(pixels,w,h,rotation);
    }
}
