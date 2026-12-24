package com.interfaz.roadview;

import static com.interfaz.roadview.RoadPalette.*;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.*;
import java.util.Locale;
import java.util.function.Consumer;

/** Transparent camera editor. All gestures target the same sensor rectangle as the preview. */
final class CameraFraming extends FrameLayout {
    private static final String[] NAMES={"Zoom","Fisheye","Center","Top left","Top right","Bottom left","Bottom right"};
    private static final String[] TABS={"Zoom","Fisheye","Center","\u2196","\u2197","\u2199","\u2198"};
    private final View preview;
    private final Consumer<LensSettings> change;
    private final TextView[] buttons=new TextView[TABS.length];
    private final SeekBar slider;
    private final TextView caption;
    private TextView fit;
    private int selected;
    private LensSettings state;
    private boolean updating;
    private float lastX,lastY,lastSpan;
    private int points;

    CameraFraming(Context context,View preview,boolean surround,LensSettings initial,
                  Consumer<LensSettings> change,Consumer<LensSettings> finish){
        super(context);
        this.preview=preview;this.change=change;state=initial;
        setMotionEventSplittingEnabled(false);
        setContentDescription("Camera framing");
        LinearLayout top=row();
        top.addView(button("Cancel",v->finish.accept(null)));
        TextView hint=label("Pinch to zoom  ·  Drag to pan");
        hint.setTextColor(MUTED);
        top.addView(hint,new LinearLayout.LayoutParams(0,dp(46),1));
        TextView done=button("Done",v->finish.accept(state));
        highlight(done,true);
        top.addView(done);
        dock(top,Gravity.TOP,452);

        LinearLayout dock=new LinearLayout(context);
        dock.setOrientation(LinearLayout.VERTICAL);
        if(surround){
            HorizontalScrollView strip=new HorizontalScrollView(context);
            strip.setHorizontalScrollBarEnabled(false);
            LinearLayout options=row();
            fit=button("Full frame",v->{
                LensSettings s=state;
                update(new LensSettings(s.correction,s.center,s.topLeft,s.topRight,s.bottomLeft,s.bottomRight,
                        !s.fullFrame).framed(s.fullFrame?s.zoom:1,s.focusX,s.focusY));
            });
            fit.setContentDescription("Keep full frame");
            options.addView(fit);
            for(int i=0;i<TABS.length;i++){
                final int tab=i;
                TextView b=button(TABS[i],v->{selected=tab;refresh();});
                b.setContentDescription(i<2?NAMES[i]:NAMES[i]+" zoom out");
                if(i>=3)b.setTextSize(22);
                buttons[i]=b;options.addView(b);
            }
            strip.addView(options);dock.addView(strip);
        }
        LinearLayout controls=row();
        TextView reset=button(surround?"Original":"Reset",v->update(
                surround?LensSettings.ORIGINAL:state.framed(1,.5f,.5f)));
        reset.setTextColor(ACTION_TEXT);
        controls.addView(reset);
        caption=label("");
        controls.addView(caption,dp(surround?140:70),dp(48));
        controls.addView(button("\u2212",v->sliderStep(-1)));
        slider=new SeekBar(context);
        slider.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        slider.setThumbTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
            public void onProgressChanged(SeekBar s,int progress,boolean user){
                if(!updating)setValue(progress);
            }
        });
        controls.addView(slider,new LinearLayout.LayoutParams(0,dp(52),1));
        controls.addView(button("+",v->sliderStep(1)));
        dock.addView(controls);
        dock(dock,Gravity.BOTTOM,surround?600:510);
        refresh();
    }

    private int dp(int size){return Math.round(size*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(14));return g;
    }
    private LinearLayout row(){
        LinearLayout r=new LinearLayout(getContext());r.setGravity(Gravity.CENTER);return r;
    }
    private TextView label(String name){
        TextView t=new TextView(getContext());
        t.setText(name);t.setSingleLine();t.setGravity(Gravity.CENTER);t.setTextSize(14);
        t.setTextColor(INK);return t;
    }
    private TextView button(String name,OnClickListener click){
        TextView b=label(name);b.setPadding(dp(13),0,dp(13),0);b.setMinHeight(dp(46));b.setMinWidth(dp(48));
        b.setOnClickListener(click);return b;
    }
    private void highlight(TextView t,boolean active){
        if(t.isSelected()==active && t.getBackground()!=null)return;
        t.setSelected(active);buttonLabel(t,active);
        t.setBackground(shape(active?ACCENT:Color.TRANSPARENT));
    }
    private void dock(View panel,int gravity,int maxWidth){
        int width=preview.getParent() instanceof View v?v.getWidth():getResources().getDisplayMetrics().widthPixels;
        LayoutParams p=new LayoutParams(width>dp(maxWidth+16)?dp(maxWidth):-1,-2,Gravity.CENTER_HORIZONTAL|gravity);
        p.setMargins(dp(8),dp(8),dp(8),dp(8));
        panel.setBackground(shape(FLOATING));panel.setClickable(true);
        panel.setPadding(dp(4),dp(4),dp(4),dp(4));addView(panel,p);
    }

    private void sliderStep(int delta){slider.setProgress(slider.getProgress()+delta);}
    private void setValue(int n){
        LensSettings s=state;
        if(selected==0){update(s.framed(1+n*.01f,s.focusX,s.focusY));return;}
        update(new LensSettings(selected==1?n:s.correction,selected==2?n:s.center,
            selected==3?n:s.topLeft,selected==4?n:s.topRight,selected==5?n:s.bottomLeft,
            selected==6?n:s.bottomRight,s.fullFrame).framed(s.zoom,s.focusX,s.focusY));
    }
    private void update(LensSettings value){
        state=value;change.accept(value);refresh();
    }
    private void refresh(){
        LensSettings s=state;
        int value=switch(selected){
            case 1->s.correction;case 2->s.center;case 3->s.topLeft;case 4->s.topRight;
            case 5->s.bottomLeft;case 6->s.bottomRight;default->Math.round((s.zoom-1)*100);
        };
        if(fit!=null){
            highlight(fit,s.fullFrame);
            for(int i=0;i<buttons.length;i++)highlight(buttons[i],selected==i);
        }
        caption.setText(selected==0?String.format(Locale.US,"%.2f\u00d7",s.zoom):NAMES[selected]+"  "+value+"%");
        slider.setContentDescription(NAMES[selected]+" adjustment");
        updating=true;
        slider.setMax(selected==0?300:100);slider.setProgress(value);
        updating=false;
    }

    @Override public boolean onTouchEvent(MotionEvent e){
        int kind=e.getActionMasked();
        if(kind==MotionEvent.ACTION_UP || kind==MotionEvent.ACTION_CANCEL){
            points=0;return true;
        }
        if(preview.getWidth()==0 || preview.getHeight()==0)return true;
        int skip=kind==MotionEvent.ACTION_POINTER_UP?e.getActionIndex():-1;
        int count=e.getPointerCount()-(skip>=0?1:0);
        if(count>2 || count<1){points=0;return true;}
        int first=skip==0?1:0;
        float x=e.getX(first),y=e.getY(first),span=0;
        if(count==2){
            int other=skip==0 || skip==1?2:1;
            float bx=e.getX(other),by=e.getY(other);
            span=(float)Math.hypot(x-bx,y-by);
            x=(x+bx)*.5f;y=(y+by)*.5f;
        }
        x=(x-preview.getLeft())/preview.getWidth();y=(y-preview.getTop())/preview.getHeight();
        if(kind==MotionEvent.ACTION_MOVE && count==points){
            float scale=count==2 && lastSpan>dp(8)?span/lastSpan:1;
            if(count==2)selected=0;
            LensSettings next=state.gesture(scale,lastX,lastY,x,y);
            if(next.zoom!=state.zoom || next.focusX!=state.focusX || next.focusY!=state.focusY)update(next);
        }
        points=count;lastX=x;lastY=y;lastSpan=span;
        return true;
    }
}
