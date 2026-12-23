package com.interfaz.roadview;

import static com.interfaz.roadview.RoadPalette.*;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Font-independent up/down arrows, each with a 48 dp touch target. */
final class SpeedButton extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow=new Path();
    private final int direction;
    SpeedButton(Context context,int direction){
        super(context);this.direction=direction;setFocusable(true);
        setContentDescription(direction>0?"Increase playback speed":"Decrease playback speed");
    }
    @Override protected void onDraw(Canvas canvas){
        float d=getResources().getDisplayMetrics().density,cx=getWidth()/2f,cy=getHeight()/2f;
        paint.setColor(!isEnabled()?RULE:isPressed()?ACTION_TEXT:ACCENT);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(3*d);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
        float tip=cy-direction*10*d;
        arrow.reset();arrow.moveTo(cx,cy+direction*10*d);arrow.lineTo(cx,tip);
        arrow.moveTo(cx-8*d,tip+direction*8*d);arrow.lineTo(cx,tip);arrow.lineTo(cx+8*d,tip+direction*8*d);
        canvas.drawPath(arrow,paint);
    }
    @Override protected void drawableStateChanged(){super.drawableStateChanged();invalidate();}
}
