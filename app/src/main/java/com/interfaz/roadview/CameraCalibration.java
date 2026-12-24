package com.interfaz.roadview;

import static com.interfaz.roadview.RoadPalette.*;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.function.BiConsumer;

// The preview can extend past the window. Keep calibration in source coordinates.
final class CameraCalibration extends FrameLayout {
    private float x,y;
    private final View preview;
    private final Guide guide;
    private final BiConsumer<Float,Float> changed;
    CameraCalibration(Context context,View preview,float x,float y,
                      BiConsumer<Float,Float> changed,Runnable save,Runnable cancel){
        super(context);this.preview=preview;this.x=x;this.y=y;this.changed=changed;
        setClickable(true);
        guide=new Guide(context);addView(guide,new LayoutParams(-1,-1));
        LinearLayout row=new LinearLayout(context);row.setGravity(Gravity.CENTER);
        row.setPadding(16,8,16,8);row.setBackgroundColor(FLOATING);
        TextView help=new TextView(context);help.setText("Drag to the vanishing point");
        help.setTextColor(INK);help.setTextSize(15);help.setPadding(12,0,20,0);
        row.addView(help,new LinearLayout.LayoutParams(0,-2,1));
        for(String title:new String[]{"Reset","Cancel","Save"}){
            Button b=new Button(context);b.setText(title);b.setAllCaps(false);
            boolean primary=title.equals("Save");
            buttonLabel(b,primary);
            b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(primary?ACCENT:WELL));
            row.addView(b);
            b.setOnClickListener(v->{
                if(title.equals("Save"))save.run();
                else if(title.equals("Cancel"))cancel.run();
                else {this.x=.5f;this.y=.48f;changed.accept(this.x,this.y);guide.invalidate();}
            });
        }
        addView(row,new LayoutParams(-1,-2,Gravity.TOP));
    }
    private final class Guide extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean dragging;
        Guide(Context c){
            super(c);setContentDescription("Drag camera center and horizon");
            preview.addOnLayoutChangeListener(layout);
        }
        private final OnLayoutChangeListener layout=(v,l,t,r,b,ol,ot,or,ob)->invalidate();
        @Override protected void onDetachedFromWindow(){
            preview.removeOnLayoutChangeListener(layout);super.onDetachedFromWindow();
        }
        private RectF image(){
            return new RectF(preview.getLeft(),preview.getTop(),preview.getRight(),preview.getBottom());
        }
        @Override protected void onDraw(Canvas c){
            RectF r=image();if(r.width()<=0 || r.height()<=0)return;
            float px=r.left+x*r.width(),py=r.top+y*r.height();
            c.save();c.clipRect(r);p.setColor(ACCENT);p.setStrokeWidth(2.5f);p.setStyle(Paint.Style.STROKE);
            c.drawLine(r.left,py,r.right,py,p);
            for(float offset:new float[]{-1.4f,-.55f,-.2f,0,.2f,.55f,1.4f}){
                p.setAlpha(offset==0?255:170);
                c.drawLine(px,py,px+offset*r.width(),r.bottom,p);
            }
            p.setAlpha(255);p.setStrokeWidth(3.5f);c.drawCircle(px,py,18,p);
            c.drawLine(px-26,py,px+26,py,p);c.drawLine(px,py-26,px,py+26,p);
            c.restore();
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent e){
            RectF r=image();
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN){
                float px=r.left+x*r.width(),py=r.top+y*r.height();
                dragging=r.width()>0 && r.height()>0 && (Math.hypot(e.getX()-px,e.getY()-py)<=80 ||
                        px<0 || px>getWidth() || py<0 || py>getHeight());
                if(!dragging)return true;
            }
            if(dragging && (e.getActionMasked()==MotionEvent.ACTION_DOWN || e.getActionMasked()==MotionEvent.ACTION_MOVE)){
                x=Math.max(.15f,Math.min(.85f,(e.getX()-r.left)/r.width()));
                y=Math.max(.2f,Math.min(.72f,(e.getY()-r.top)/r.height()));
                changed.accept(x,y);invalidate();
            }
            if(e.getActionMasked()==MotionEvent.ACTION_UP || e.getActionMasked()==MotionEvent.ACTION_CANCEL)dragging=false;
            return true;
        }
    }
}
