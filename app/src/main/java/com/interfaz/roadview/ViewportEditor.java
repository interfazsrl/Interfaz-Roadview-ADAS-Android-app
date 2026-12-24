package com.interfaz.roadview;

import static com.interfaz.roadview.RoadPalette.*;

import android.annotation.SuppressLint;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.media.Image;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.*;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/** Preview one input without switching the road feed. Only Save writes its framing. */
@SuppressLint("ViewConstructor")
final class ViewportEditor extends LinearLayout implements AutoCloseable {
    private static final String[] TABS={"Zoom","Lens","Corners"};
    private static final String[] LABELS={"Zoom","Pan X","Pan Y","Fisheye","Center",
            "Top left","Top right","Bottom left","Bottom right"};
    private final String phoneId;
    private final int channel;
    private final HandlerThread conversion=new HandlerThread("RoadView viewport");
    private final Handler main=new Handler(Looper.getMainLooper());
    private final AtomicInteger epoch=new AtomicInteger();
    private CameraSource source;
    private volatile boolean closed,pending;
    private volatile int previewWidth=480;
    private long nextFrame;

    private final TextView[] tabs=new TextView[TABS.length],values=new TextView[LABELS.length];
    private final LinearLayout[] pages=new LinearLayout[TABS.length];
    private final SeekBar[] sliders=new SeekBar[LABELS.length];
    private final ImageView picture;
    private final RectF bounds=new RectF();
    private final TextView status,save,hint;
    private final ScrollView controls;
    private final Switch full;
    private LensSettings saved,state;
    private boolean yuv;
    private int selected,points;
    private float lastX,lastY,lastSpan;

    // The pan sliders provide non-gesture access to the same viewport.
    @SuppressLint("ClickableViewAccessibility")
    ViewportEditor(RoadView host,String phoneId,int dvrChannel){
        super(host);
        this.phoneId=phoneId;
        channel=dvrChannel;
        saved=state=channel>=0?LensSettings.loadChannel(host,channel):LensSettings.loadPhone(host,phoneId);
        setOrientation(HORIZONTAL);
        setMotionEventSplittingEnabled(false);
        LinearLayout left=column(),right=column();
        LayoutParams imageSide=new LayoutParams(0,-1,1);
        imageSide.rightMargin=dp(12);
        addView(left,imageSide);
        LayoutParams tools=new LayoutParams(dp(190),-1);
        addView(right,tools);
        addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            // Leave room for sliders on short phones and the live image on wide screens.
            int width=Math.min(dp(344),Math.round((r-l)*.46f));
            if(tools.width!=width){tools.width=width;right.setLayoutParams(tools);}
        });

        FrameLayout stage=new FrameLayout(host);
        stage.setBackground(shape(0xff171514,12));
        stage.setClipToOutline(true);
        picture=new ImageView(host);
        picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
        picture.setContentDescription("Live camera preview");
        picture.setOnTouchListener((v,e)->gesture(e));
        picture.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->previewWidth=Math.max(240,Math.min(640,r-l)));
        stage.addView(picture,-1,-1);
        status=text("Opening camera…",14,Color.WHITE);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(8),0,dp(8),0);
        stage.addView(status,-1,-1);
        left.addView(stage,new LayoutParams(-1,0,1));
        LinearLayout actions=new LinearLayout(host);
        actions.setPadding(0,dp(6),0,0);
        TextView reset=button("Reset",v->change(LensSettings.ORIGINAL));
        reset.setContentDescription("Reset viewport");
        reset.setBackground(shape(WELL,11));
        actions.addView(reset,new LayoutParams(0,dp(44),1));
        save=button("Save",v->save());
        save.setContentDescription("Save viewport");
        save.setBackground(shape(ACCENT,11));
        buttonLabel(save,true);
        LayoutParams saveSize=new LayoutParams(0,dp(44),1);
        saveSize.leftMargin=dp(6);
        actions.addView(save,saveSize);
        left.addView(actions,-1,-2);

        LinearLayout strip=new LinearLayout(host);
        strip.setBackground(shape(WELL,12));
        strip.setPadding(dp(3),dp(3),dp(3),dp(3));
        for(int i=0;i<TABS.length;i++){
            int index=i;
            tabs[i]=button(TABS[i],v->page(index));
            tabs[i].setContentDescription(TABS[i]+" controls");
            strip.addView(tabs[i],new LayoutParams(0,dp(38),i==2?1.32f:1));
        }
        right.addView(strip,-1,-2);
        controls=new ScrollView(host);
        controls.setFillViewport(true);
        controls.setVerticalScrollBarEnabled(true);
        LinearLayout body=column();
        controls.addView(body);
        right.addView(controls,new LayoutParams(-1,0,1));
        for(int i=0;i<pages.length;i++){
            pages[i]=column();
            pages[i].setPadding(dp(3),dp(6),dp(3),dp(6));
            body.addView(pages[i],-1,-2);
        }
        adjuster(pages[0],0);
        hint=text("",12,MUTED);
        hint.setGravity(Gravity.CENTER);
        pages[0].addView(hint,-1,-2);
        adjuster(pages[0],1);
        adjuster(pages[0],2);
        adjuster(pages[1],3);
        full=new Switch(host);
        full.setText("Full frame");
        full.setTextColor(INK);
        full.setTextSize(14);
        full.setOnCheckedChangeListener((view,on)->{
            LensSettings s=state;
            if(on==s.fullFrame)return;
            change(new LensSettings(s.correction,s.center,s.topLeft,s.topRight,s.bottomLeft,s.bottomRight,on)
                    .framed(s.zoom,s.focusX,s.focusY));
        });
        pages[1].addView(full,-1,dp(44));
        adjuster(pages[1],4);
        for(int i=5;i<LABELS.length;i++)adjuster(pages[2],i);
        page(0);
        refresh();

        conversion.start();
        try{
            source=CameraSource.forSetup(host,host.getWindowManager().getDefaultDisplay(),
                    new Handler(conversion.getLooper()),new Feed(),phoneId,channel,state);
            source.start();
        }catch(RuntimeException failure){
            close();
            status.setText("Camera unavailable");
        }
    }

    private int dp(int size){return Math.round(size*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color,int radius){
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);bg.setCornerRadius(dp(radius));return bg;
    }
    private LinearLayout column(){
        LinearLayout box=new LinearLayout(getContext());box.setOrientation(VERTICAL);return box;
    }
    private TextView text(String title,int size,int color){
        TextView v=new TextView(getContext());
        v.setText(title);v.setTextSize(size);v.setTextColor(color);v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    private TextView button(String title,OnClickListener action){
        TextView b=text(title,14,INK);
        b.setGravity(Gravity.CENTER);b.setMaxLines(1);
        b.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        b.setOnClickListener(action);
        return b;
    }
    private void page(int index){
        selected=index;
        for(int i=0;i<tabs.length;i++){
            boolean active=i==index;
            pages[i].setVisibility(active?VISIBLE:GONE);
            tabs[i].setSelected(active);
            buttonLabel(tabs[i],active);
            tabs[i].setBackground(active?shape(ACCENT,10):null);
            tabs[i].setEnabled(!yuv || i==0);
            tabs[i].setAlpha(tabs[i].isEnabled()?1f:.45f);
        }
        controls.scrollTo(0,0);
    }
    private void adjuster(LinearLayout page,int index){
        LinearLayout caption=new LinearLayout(getContext());
        caption.addView(text(LABELS[index],14,INK),new LayoutParams(0,dp(26),1));
        values[index]=text("",14,ACTION_TEXT);
        caption.addView(values[index],-2,dp(26));
        page.addView(caption,-1,-2);
        SeekBar slider=sliders[index]=new SeekBar(getContext());
        slider.setMax(index==0?300:index<3?200:100);
        slider.setProgressTintList(ColorStateList.valueOf(ACCENT));
        slider.setThumbTintList(ColorStateList.valueOf(ACCENT));
        slider.setContentDescription(LABELS[index]+" adjustment");
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
            public void onProgressChanged(SeekBar s,int progress,boolean user){
                if(user)setValue(index,progress);
            }
        });
        if(index==0){
            LinearLayout step=new LinearLayout(getContext());
            TextView less=button("\u2212",v->setValue(0,slider.getProgress()-1));
            TextView more=button("+",v->setValue(0,slider.getProgress()+1));
            less.setContentDescription("Zoom out");more.setContentDescription("Zoom in");
            less.setBackground(shape(WELL,10));more.setBackground(shape(WELL,10));
            step.addView(less,dp(38),dp(40));
            step.addView(slider,new LayoutParams(0,dp(40),1));
            step.addView(more,dp(38),dp(40));
            page.addView(step,-1,-2);
        }else page.addView(slider,-1,dp(42));
    }
    private void setValue(int index,int value){
        LensSettings s=state;
        float offset=.5f+(value-100)*.005f*(1-1/s.zoom);
        switch(index){
            case 0 -> change(s.framed(1+value*.01f,s.focusX,s.focusY));
            case 1 -> change(s.framed(s.zoom,offset,s.focusY));
            case 2 -> change(s.framed(s.zoom,s.focusX,offset));
            default -> change(new LensSettings(index==3?value:s.correction,index==4?value:s.center,
                    index==5?value:s.topLeft,index==6?value:s.topRight,index==7?value:s.bottomLeft,
                    index==8?value:s.bottomRight,s.fullFrame).framed(s.zoom,s.focusX,s.focusY));
        }
    }
    private void change(LensSettings next){
        if(closed)return;
        state=next;
        source.setFraming(next);
        refresh();
    }
    private void refresh(){
        LensSettings s=state;
        float range=s.zoom>1?200/(1-1/s.zoom):0;
        int[] positions={Math.round((s.zoom-1)*100),100+Math.round((s.focusX-.5f)*range),
                100+Math.round((s.focusY-.5f)*range),s.correction,s.center,
                s.topLeft,s.topRight,s.bottomLeft,s.bottomRight};
        for(int i=0;i<positions.length;i++){
            int n=positions[i];
            sliders[i].setProgress(n);
            values[i].setText(i==0?String.format(Locale.US,"%.2f\u00d7",s.zoom):
                    Integer.toString(i<3?n-100:n)+"%");
        }
        full.setChecked(s.fullFrame);
        sliders[1].setEnabled(s.zoom>1);sliders[2].setEnabled(s.zoom>1);
        hint.setText(yuv?"This camera supports zoom and pan only":
                s.zoom>1?"Pinch to zoom  ·  Drag to pan":"Zoom in to pan");
        save.setEnabled(!closed && dirty());
        save.setAlpha(save.isEnabled()?1f:.48f);
    }
    boolean dirty(){
        LensSettings s=state;
        return s.zoom!=saved.zoom || s.focusX!=saved.focusX || s.focusY!=saved.focusY ||
                s.correction!=saved.correction || s.center!=saved.center || s.fullFrame!=saved.fullFrame ||
                s.topLeft!=saved.topLeft || s.topRight!=saved.topRight ||
                s.bottomLeft!=saved.bottomLeft || s.bottomRight!=saved.bottomRight;
    }
    void save(){
        if(closed)return;
        if(channel>=0)state.saveChannel(getContext(),channel);
        else state.savePhone(getContext(),phoneId);
        saved=state;
        refresh();
        Toast.makeText(getContext(),"Viewport saved",Toast.LENGTH_SHORT).show();
    }
    private boolean gesture(MotionEvent e){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL){points=0;return true;}
        if(picture.getDrawable()==null)return false;
        // Normalize to the actual FIT_CENTER image, excluding letterboxing.
        bounds.set(picture.getDrawable().getBounds());
        picture.getImageMatrix().mapRect(bounds);
        if(bounds.isEmpty())return false;
        if(action==MotionEvent.ACTION_DOWN && !bounds.contains(e.getX(),e.getY()))return false;
        int omit=action==MotionEvent.ACTION_POINTER_UP?e.getActionIndex():-1;
        int count=e.getPointerCount()-(omit<0?0:1);
        if(count<1 || count>2){points=0;return true;}
        int first=omit==0?1:0;
        float x=e.getX(first),y=e.getY(first),span=0;
        if(count==2){
            int other=omit==0 || omit==1?2:1;
            float bx=e.getX(other),by=e.getY(other);
            span=(float)Math.hypot(x-bx,y-by);
            x=(x+bx)/2;y=(y+by)/2;
        }
        x=(x-bounds.left)/bounds.width();y=(y-bounds.top)/bounds.height();
        if(action==MotionEvent.ACTION_MOVE && count==points){
            float scale=count==2 && lastSpan>dp(8)?span/lastSpan:1;
            LensSettings moved=state.gesture(scale,lastX,lastY,x,y);
            if(moved.zoom!=state.zoom || moved.focusX!=state.focusX || moved.focusY!=state.focusY){
                if(selected!=0)page(0);
                change(moved);
            }
        }
        points=count;lastSpan=span;lastX=x;lastY=y;
        return true;
    }

    private final class Feed implements Source.Sink {
        @Override public void progress(long position,long duration,boolean paused){}
        @Override public void reset(){}
        @Override public void status(String message){
            if(closed || message==null)return;
            int tick=epoch.incrementAndGet();
            main.post(()->{
                if(closed || tick!=epoch.get())return;
                picture.setImageDrawable(null);
                status.setText(message);status.setVisibility(VISIBLE);
            });
        }
        @Override public int frame(Image image,int rotation,long ms){
            return render(image,null,0,0,rotation);
        }
        @Override public int texture(ByteBuffer rgba,int width,int height,int rotation,long ms){
            return render(null,rgba,width,height,rotation);
        }
        private int render(Image image,ByteBuffer rgba,int width,int height,int rotation){
            if(closed)return 0;
            long now=SystemClock.elapsedRealtime();
            if(pending || now<nextFrame)return 1;
            int tick=epoch.get();
            boolean planes=image!=null;
            Bitmap bitmap=planes?CameraFrame.yuv(image,rotation,previewWidth):
                    CameraFrame.rgba(rgba,width,height,rotation,previewWidth);
            if(bitmap==null)return -1;
            nextFrame=now+60;
            // Never queue a second bitmap behind a busy window or retain the
            // borrowed Camera2/GL buffers after returning to CameraSource.
            pending=true;
            main.post(()->{
                pending=false;
                if(closed || tick!=epoch.get())return;
                if(planes!=yuv){yuv=planes;page(0);refresh();}
                picture.setImageBitmap(bitmap);
                status.setVisibility(GONE);
            });
            return 1;
        }
    }
    @Override public void close(){
        if(closed)return;
        closed=true;
        if(source!=null)source.close();
        conversion.quitSafely();
        main.removeCallbacksAndMessages(null);
        picture.setImageDrawable(null);
    }
}
