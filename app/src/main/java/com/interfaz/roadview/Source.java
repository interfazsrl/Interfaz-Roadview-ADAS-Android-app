package com.interfaz.roadview;

import android.media.Image;

interface Source extends AutoCloseable {
    interface Sink {
        void reset();
        void frame(Image image, int rotation, long timeMs);
        void status(String text);
        void progress(long positionMs,long durationMs,boolean paused);
    }
    void start() throws Exception;
    void close();
}
