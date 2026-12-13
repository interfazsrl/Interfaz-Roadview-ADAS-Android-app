package com.interfaz.roadview;
public final class ReplayTest extends RoadView {
    @Override protected void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        if(state==null)testVideo(android.net.Uri.fromFile(new java.io.File(getFilesDir(),"clip.mp4")));
    }
}
