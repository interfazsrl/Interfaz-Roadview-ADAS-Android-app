package com.interfaz.roadview;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.Locale;

/** Player controls have their own visibility and never hide the application HUD. */
final class VideoControls {
    interface Actions {
        void toggle();
        void beginScrub();
        void endScrub(long time);
        void seekBy(long delta);
        void beginHold(int direction);
        void endHold();
        void rate(float value);
    }
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final LinearLayout row;
    private final View gestures;
    private final Actions actions;
    private final PlaybackButton play;
    private final TextView clock;
    private final SeekBar seek;
    private final TextView speed;
    private final SpeedButton faster,slower;
    private static final float[] RATES={.1f,.25f,.5f,.75f,1f,1.25f,1.5f,2f,3f,4f};
    private int rateIndex=4;
    private boolean enabled,touching,scrubbing,holding,dragging;
    private long duration;
    private final Runnable hide=this::hideIdle;
    private void hideIdle(){if(!touching && !scrubbing && !holding)row.setVisibility(View.GONE);}
    private int dp(Context c,int v){return Math.round(v*c.getResources().getDisplayMetrics().density);}
    VideoControls(Context c,View gestures,LinearLayout row,Actions actions){
        this.gestures=gestures;this.row=row;this.actions=actions;
        play=new PlaybackButton(c);play.setPlaying(true);
        play.setOnClickListener(v->{actions.toggle();show();});
        row.addView(play,dp(c,64),dp(c,56));
        seek=new SeekBar(c);seek.setMax(10000);seek.setContentDescription("Video position");
        seek.setProgressTintList(ColorStateList.valueOf(0xff27efd3));
        // A 28 dp visible thumb sits inside a 56 dp touch target. The padded
        // drawable keeps the enlarged target away from the adjacent controls.
        GradientDrawable thumb=new GradientDrawable();thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(0xff27efd3);thumb.setStroke(dp(c,2),Color.WHITE);thumb.setSize(dp(c,28),dp(c,28));
        seek.setThumb(new InsetDrawable(thumb,dp(c,14)));
        seek.setThumbOffset(dp(c,28));seek.setPadding(dp(c,28),0,dp(c,28),0);
        seek.setSplitTrack(false);
        row.addView(seek,new LinearLayout.LayoutParams(0,dp(c,56),1));
        clock=new TextView(c);clock.setTextColor(0xfff4f9fb);clock.setTextSize(12);
        clock.setPadding(0,0,dp(c,12),0);clock.setGravity(Gravity.CENTER);
        row.addView(clock);
        speed=new TextView(c);speed.setTextColor(0xfff4f9fb);speed.setTextSize(13);speed.setGravity(Gravity.CENTER);
        row.addView(speed,dp(c,48),dp(c,48));
        LinearLayout arrows=new LinearLayout(c);arrows.setOrientation(LinearLayout.VERTICAL);
        faster=new SpeedButton(c,1);slower=new SpeedButton(c,-1);
        arrows.addView(faster,dp(c,48),dp(c,48));arrows.addView(slower,dp(c,48),dp(c,48));row.addView(arrows);
        float saved=c.getSharedPreferences("settings",0).getFloat("videoRate",1f);
        for(int i=0;i<RATES.length;i++)if(Math.abs(RATES[i]-saved)<.001f)rateIndex=i;
        faster.setOnClickListener(v->changeRate(1));slower.setOnClickListener(v->changeRate(-1));refreshRate();
        seek.setOnTouchListener((v,e)->{
            v.getParent().requestDisallowInterceptTouchEvent(true);
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN)ui.removeCallbacks(hide);
            return false;
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=scrubbing=true;ui.removeCallbacks(hide);actions.beginScrub();}
            public void onProgressChanged(SeekBar s,int progress,boolean user){
                if(user)clock.setText(stamp(duration*progress/10000)+" / "+stamp(duration));
            }
            public void onStopTrackingTouch(SeekBar s){
                dragging=false;
                actions.endScrub(duration*s.getProgress()/10000);
                // Seek acknowledgement is delivered by the decoder, after all older
                // progress callbacks. Until then the thumb remains at the user's target.
                show();
            }
        });
        GestureDetector detector=new GestureDetector(c,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(MotionEvent e){return enabled;}
            @Override public boolean onSingleTapConfirmed(MotionEvent e){
                if(enabled){if(row.getVisibility()==View.VISIBLE)row.setVisibility(View.GONE);else show();}
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e){
                if(enabled){actions.seekBy(e.getX()<gestures.getWidth()/2f?-5000:5000);show();}
                return true;
            }
            @Override public void onLongPress(MotionEvent e){
                if(!enabled)return;
                holding=true;actions.beginHold(e.getX()<gestures.getWidth()/2f?-1:1);
                show();
            }
        });
        gestures.setOnTouchListener((v,e)->{
            if(!enabled)return false;
            int kind=e.getActionMasked();
            if(kind==MotionEvent.ACTION_DOWN){touching=true;ui.removeCallbacks(hide);}
            detector.onTouchEvent(e);
            if(kind==MotionEvent.ACTION_UP || kind==MotionEvent.ACTION_CANCEL){
                touching=false;
                if(holding){holding=false;actions.endHold();show();}
                else schedule();
            }
            return true;
        });
    }
    private static String stamp(long ms){return String.format(Locale.US,"%d:%02d",ms/60000,(ms/1000)%60);}
    private void refreshRate(){
        speed.setText(String.format(Locale.US,"%s×",new java.math.BigDecimal(Float.toString(RATES[rateIndex])).stripTrailingZeros().toPlainString()));
        speed.setContentDescription("Playback speed "+speed.getText());
        faster.setEnabled(rateIndex<RATES.length-1);slower.setEnabled(rateIndex>0);
    }
    private void changeRate(int delta){
        rateIndex=Math.max(0,Math.min(RATES.length-1,rateIndex+delta));
        actions.rate(RATES[rateIndex]);refreshRate();show();
    }
    private void schedule(){ui.removeCallbacks(hide);if(enabled && !touching && !scrubbing && !holding)ui.postDelayed(hide,5000);}
    void show(){if(enabled){row.setVisibility(View.VISIBLE);schedule();}}
    void enable(boolean value){enabled=value;gestures.setVisibility(value?View.VISIBLE:View.GONE);if(value)show();else suspend();}
    void suspend(){ui.removeCallbacks(hide);if(holding)actions.endHold();holding=touching=scrubbing=dragging=false;row.setVisibility(View.GONE);}
    void seekAcknowledged(){if(!dragging)scrubbing=false;show();}
    void progress(long time,long total,boolean paused){
        duration=total;play.setPlaying(!paused);
        seek.setEnabled(total>0);
        if(!scrubbing){seek.setProgress(total>0?(int)(time*10000/total):0);clock.setText(stamp(time)+" / "+stamp(total));}
    }
}
