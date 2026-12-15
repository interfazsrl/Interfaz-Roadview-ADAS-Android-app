package com.interfaz.roadview;
public final class ReplayTest extends RoadView {
    @Override String deviceModel(){
        String model=getIntent().getStringExtra("deviceModel");
        return model==null ? super.deviceModel() : model;
    }
    @Override protected void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        if(state==null){
            String fixture=getIntent().getStringExtra("fixture");
            if(fixture==null)fixture="clip.mp4";
            testVideo(getIntent().getBooleanExtra("content",false)?
                android.net.Uri.parse("content://com.interfaz.roadview.replay/"+fixture):
                android.net.Uri.fromFile(new java.io.File(getFilesDir(),fixture)));
        }
    }
}
