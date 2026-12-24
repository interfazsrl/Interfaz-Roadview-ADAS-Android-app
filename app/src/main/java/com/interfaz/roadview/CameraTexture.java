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

/** Camera2 PRIVATE stream for CC4 camera providers with unusable CPU YUV output.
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
    private int transform;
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
                "void main(){ gl_Position=vec4(p,0.,1.);"+
                "vec2 dx=transform[0].xy, dy=transform[1].xy;"+
                "vec2 origin=transform[3].xy+min(dx,vec2(0.))+min(dy,vec2(0.));"+
                "uv=origin+(p*.5+.5)*(abs(dx)+abs(dy)); }");
        int fs=shader(GL_FRAGMENT_SHADER,
                "#extension GL_OES_EGL_image_external : require\n"+
                "precision mediump float; uniform samplerExternalOES camera; varying mediump vec2 uv;"+
                "void main(){ gl_FragColor=vec4(texture2D(camera,uv).rgb,1.); }");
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

    /** Top-down tightly packed RGBA. Valid until the next read. */
    ByteBuffer read(){
        if(closed)throw new IllegalStateException("Camera texture closed");
        texture.updateTexImage();
        texture.getTransformMatrix(matrix);
        glUniformMatrix4fv(transform,1,false,matrix,0);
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
