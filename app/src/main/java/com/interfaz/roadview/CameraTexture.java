package com.interfaz.roadview;

import android.graphics.SurfaceTexture;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import static android.opengl.EGL14.*;
import static android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
import static android.opengl.GLES20.*;

/** Camera2 PRIVATE or DVR stream with framing before detection and rendering.
 * The camera handler owns this context and all its resources. */
final class CameraTexture implements AutoCloseable {
    // eglGetDisplay returns the process-wide default display. Initialize it once
    // across camera retries and leave other Android renderers using it intact.
    private static EGLDisplay shared;
    private static synchronized EGLDisplay display(){
        if(shared==null){
            EGLDisplay d=eglGetDisplay(EGL_DEFAULT_DISPLAY);
            int[] version=new int[2];
            check(d!=null && !EGL_NO_DISPLAY.equals(d) && eglInitialize(d,version,0,version,1),
                    "Initialize camera display");
            shared=d;
        }
        return shared;
    }

    private final int width,height;
    private final Handler handler;
    private final Runnable notifyFrame;
    private final ByteBuffer pixels;
    private final float[] matrix=new float[16];
    private final FloatBuffer quad=ByteBuffer.allocateDirect(8*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private EGLDisplay egl;
    private EGLContext context=EGL_NO_CONTEXT;
    private EGLSurface target=EGL_NO_SURFACE;
    private SurfaceTexture texture;
    private Surface input;
    private int transform,lens,corners,window;
    private boolean closed,pending;

    CameraTexture(int width,int height,Handler handler,Runnable onFrame){
        if(width<=0 || height<=0)throw new IllegalArgumentException("Invalid camera size");
        if(handler.getLooper()!=Looper.myLooper() || !EGL_NO_CONTEXT.equals(eglGetCurrentContext()))
            throw new IllegalStateException("Camera texture needs a dedicated handler thread");
        this.width=width;
        this.height=height;
        this.handler=handler;
        pixels=ByteBuffer.allocateDirect(Math.multiplyExact(Math.multiplyExact(width,height),4))
                .order(ByteOrder.nativeOrder());
        notifyFrame=()->{pending=false;if(!closed)onFrame.run();};
        boolean ready=false;
        try {
            openContext();
            openTexture();
            // Queue at most one readback. updateTexImage acquires the latest frame.
            texture.setOnFrameAvailableListener(t->{
                if(!closed && !pending)pending=handler.post(notifyFrame);
            },handler);
            ready=true;
        } finally {
            if(!ready)close();
        }
    }

    private void openContext(){
        egl=display();
        int[] attrs={EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,
                EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE};
        EGLConfig[] configs=new EGLConfig[1];
        int[] count=new int[1];
        check(eglChooseConfig(egl,attrs,0,configs,0,1,count,0) && count[0]>0,"Choose camera config");
        context=eglCreateContext(egl,configs[0],EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE},0);
        check(context!=null && !EGL_NO_CONTEXT.equals(context),"Create camera context");
        target=eglCreatePbufferSurface(egl,configs[0],new int[]{EGL_WIDTH,width,EGL_HEIGHT,height,EGL_NONE},0);
        check(target!=null && !EGL_NO_SURFACE.equals(target),"Create camera buffer");
        check(eglMakeCurrent(egl,target,target,context),"Bind camera buffer");
    }

    private static void check(boolean ok,String operation){
        if(!ok)throw new IllegalStateException(operation+" (EGL 0x"+Integer.toHexString(eglGetError())+")");
    }
    private static void checkGl(){
        int code=glGetError();
        if(code!=GL_NO_ERROR)throw new IllegalStateException("Camera GL error 0x"+Integer.toHexString(code));
    }
    private static int shader(int type,String source){
        int shader=glCreateShader(type);
        glShaderSource(shader,source);
        glCompileShader(shader);
        int[] status=new int[1];
        glGetShaderiv(shader,GL_COMPILE_STATUS,status,0);
        if(status[0]==0)throw new IllegalStateException("Camera shader "+glGetShaderInfoLog(shader));
        return shader;
    }

    private void openTexture(){
        // glReadPixels reads the bottom row first. Map it to the first row of
        // the sensor buffer. Use the crop bounds from the texture matrix, but
        // undo the preview rotation: both camera paths rotate in native code.
        int vs=shader(GL_VERTEX_SHADER,
                "attribute vec2 p; uniform mat4 transform; varying mediump vec2 uv;"+
                "varying mediump vec2 sensor; varying mediump vec2 span;"+
                "void main(){ gl_Position=vec4(p,0.,1.);"+
                "vec2 dx=transform[0].xy, dy=transform[1].xy;"+
                "vec2 origin=transform[3].xy+min(dx,vec2(0.))+min(dy,vec2(0.));"+
                "sensor=p*.5+.5; span=abs(dx)+abs(dy); uv=origin+sensor*span; }");
        // Inverse sampling in one pass so inference and display always agree.
        // Full frame pins both ends of each axis. Blend the perspective map
        // back towards the sensor at the periphery, preserving the outer view.
        // The extra center and quadrant maps both fix the frame boundaries.
        int fs=shader(GL_FRAGMENT_SHADER,
                "#extension GL_OES_EGL_image_external : require\n"+
                "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n"+
                "uniform samplerExternalOES camera; varying mediump vec2 uv;"+
                "varying mediump vec2 sensor; varying mediump vec2 span;"+
                "uniform vec4 lens, corners; uniform vec3 crop;"+
                "void main(){ vec2 p=crop.xy+(sensor-.5)*crop.z;"+
                "if(lens.w>0.){"+
                " vec2 v=2.*p-1.; vec2 a=v*v;"+
                " float bell=(1.-a.x)*(1.-a.y); v*=1.+.8*lens.y*bell*bell;"+
                " vec2 pair=v.y<0.?corners.xy:corners.zw; float c=v.x<0.?pair.x:pair.y;"+
                " a=v*v; v-=.9*c*a.x*a.y*(sign(v)-v);"+
                " float r=length(v*vec2(.5,.28125))/.289;"+
                " float arc=r<.002?1.:atan(r)/r; a=v*v;"+
                " vec2 wide=1.+(1.2*arc-1.)*(1.-a*a);"+
                " vec2 factor=mix(vec2((.240/.289)*arc),wide,lens.z);"+
                " p=.5+.5*v*mix(vec2(1.),factor,lens.x); }"+
                "gl_FragColor=vec4(texture2D(camera,uv+span*(p-sensor)).rgb,1.); }");
        int program=glCreateProgram();
        glAttachShader(program,vs);
        glAttachShader(program,fs);
        glBindAttribLocation(program,0,"p");
        glLinkProgram(program);
        glDeleteShader(vs);
        glDeleteShader(fs);
        int[] status=new int[1];
        glGetProgramiv(program,GL_LINK_STATUS,status,0);
        if(status[0]==0)throw new IllegalStateException("Camera shader link "+glGetProgramInfoLog(program));
        glUseProgram(program);
        transform=glGetUniformLocation(program,"transform");
        lens=glGetUniformLocation(program,"lens");
        corners=glGetUniformLocation(program,"corners");
        window=glGetUniformLocation(program,"crop");
        glUniform1i(glGetUniformLocation(program,"camera"),0);
        glViewport(0,0,width,height);
        quad.put(new float[]{-1,-1,1,-1,-1,1,1,1}).rewind();
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0,2,GL_FLOAT,false,0,quad);
        int[] names=new int[1];
        glGenTextures(1,names,0);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES,names[0]);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        checkGl();
        texture=new SurfaceTexture(names[0]);
        texture.setDefaultBufferSize(width,height);
        input=new Surface(texture);
    }

    Surface surface(){return input;}

    /** Latching releases the old camera buffer even when inference is busy.
     * It never overwrites the readback buffer borrowed by the render worker. */
    long latch(){
        if(closed)throw new IllegalStateException("Camera texture closed");
        texture.updateTexImage();
        return texture.getTimestamp();
    }

    /** Top-down tightly packed RGBA. Valid until the next read. */
    ByteBuffer read(LensSettings s){return read(s,0);}
    ByteBuffer read(LensSettings s,int rotation){
        if(closed)throw new IllegalStateException("Camera texture closed");
        texture.getTransformMatrix(matrix);
        glUniformMatrix4fv(transform,1,false,matrix,0);
        glUniform3f(window,s.sensorX(rotation),s.sensorY(rotation),1/s.zoom);
        int total=s.correction+s.center+s.topLeft+s.topRight+s.bottomLeft+s.bottomRight;
        glUniform4f(lens,s.correction*.01f,s.center*.01f,s.fullFrame?1:0,total>0?1:0);
        // The editor names corners in the displayed image. Sample in sensor
        // coordinates before native code rotates the frame clockwise.
        float tl=s.topLeft*.01f,tr=s.topRight*.01f,bl=s.bottomLeft*.01f,br=s.bottomRight*.01f;
        switch(rotation){
            case 90 -> glUniform4f(corners,tr,br,tl,bl);
            case 180 -> glUniform4f(corners,br,bl,tr,tl);
            case 270 -> glUniform4f(corners,bl,tl,br,tr);
            default -> glUniform4f(corners,tl,tr,bl,br);
        }
        glDrawArrays(GL_TRIANGLE_STRIP,0,4);
        pixels.clear();
        glReadPixels(0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
        checkGl();
        pixels.rewind();
        return pixels;
    }

    @Override public void close(){
        if(closed)return;
        closed=true;
        handler.removeCallbacks(notifyFrame);
        try {
            if(input!=null)input.release();
            if(texture!=null){
                texture.setOnFrameAvailableListener(null);
                texture.release();
            }
        } finally {
            // The context has no share group. Destroying it also frees all GL
            // objects, even if a shader or SurfaceTexture failed to initialize.
            if(egl!=null){
                if(context!=null && !EGL_NO_CONTEXT.equals(context) && context.equals(eglGetCurrentContext()))
                    eglMakeCurrent(egl,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
                if(target!=null && !EGL_NO_SURFACE.equals(target))eglDestroySurface(egl,target);
                if(context!=null && !EGL_NO_CONTEXT.equals(context))eglDestroyContext(egl,context);
                eglReleaseThread();
            }
        }
    }
}
