package com.interfaz.roadview;

import android.media.Image;
import java.nio.ByteBuffer;

interface Source extends AutoCloseable {
    interface Sink {
        void reset();
        int frame(Image image, int rotation, long timeMs);
        int texture(ByteBuffer rgba, int width, int height, int rotation, long timeMs);
        void status(String text);
        default void cameraRoute(String name){}
        default void cameraDetails(Cc4Input position,String summary){}
        default void cameraInterrupted(String reason){status(reason);}
        void progress(long positionMs,long durationMs,boolean paused);
    }
    void start() throws Exception;
    void close();
}
