package com.interfaz.roadview;

import static com.interfaz.roadview.RoadPalette.*;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Font-independent play/pause symbols with a full-size accessible touch target. */
final class PlaybackButton extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path triangle=new Path();
    private boolean playing;
    PlaybackButton(Context context){super(context);setContentDescription("Play or pause video");setFocusable(true);}
    void setPlaying(boolean value){
        playing=value;
        if(android.os.Build.VERSION.SDK_INT>=30)setStateDescription(value?"Playing":"Paused");
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        float density=getResources().getDisplayMetrics().density;
        float cx=getWidth()/2f,cy=getHeight()/2f;
        paint.setColor(isPressed()?ACTION_TEXT:ACCENT);
        if(playing){
            canvas.drawRoundRect(cx-10*density,cy-13*density,cx-3*density,cy+13*density,1.5f*density,1.5f*density,paint);
            canvas.drawRoundRect(cx+3*density,cy-13*density,cx+10*density,cy+13*density,1.5f*density,1.5f*density,paint);
        }else{
            triangle.reset();triangle.moveTo(cx-9*density,cy-15*density);
            triangle.lineTo(cx+15*density,cy);triangle.lineTo(cx-9*density,cy+15*density);triangle.close();
            canvas.drawPath(triangle,paint);
        }
    }
    @Override protected void drawableStateChanged(){super.drawableStateChanged();invalidate();}
}
