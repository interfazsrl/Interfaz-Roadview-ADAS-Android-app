package com.interfaz.roadview;

import static com.interfaz.roadview.RoadPalette.*;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.Image;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.Log;
import android.view.*;
import android.widget.*;
import java.util.EnumMap;
import java.util.Locale;

public class RoadView extends Activity implements SurfaceHolder.Callback {
    private static final int CAMERA=100, OPEN=101;
    private static final String[] MODE={"Balanced","Fast","Detail"};
    private HandlerThread thread;
    private Handler worker;
    private Source source;
    private Engine engine;
    private volatile int generation;
    private boolean foreground,ready,asked;
    private Runnable removeEditorBack, cancelCalibration;
    private Cc4Input input=Cc4Input.AUTO;
    private CameraFraming framingEditor;
    private LensSettings framing=LensSettings.ORIGINAL;
    private String activeRoute;
    private LayerPanel settings;
    private boolean cameraSetup;
    private android.app.Dialog sourcePicker;
    // Comparing the surround camera must not erase the ADAS failure that led here.
    private final EnumMap<Cc4Input,String> frontStatus=new EnumMap<>(Cc4Input.class);
    private boolean gpu,touching,capturing;
    private LaneEditor editor;
    private CameraCalibration calibration;
    private volatile float referenceX=.5f,horizon=.48f;
    private final String cameraGroup=java.util.UUID.randomUUID().toString();
    private volatile int layers=196607;
    private TextView layersButton;
    private void setLayers(int flags){
        layers=flags;
        prefs.edit().putInt("layers",layers).apply();
        layersButton.setContentDescription("Open RoadView menu");
    }
    private int profile;
    private Uri video;
    private volatile long position,duration;
    private volatile boolean paused;
    private FrameLayout root,hud;
    private SurfaceView preview;
    private LinearLayout timeline;
    private LinearLayout brand,info,sources,controls;
    private ImageView logo;
    private TextView camera,clips,mode,compute,stats,note,lens;
    private View shutter;
    private VideoControls player;
    private boolean editing(){return editor!=null || calibration!=null || framingEditor!=null;}
    private boolean canHideHud(){
        return foreground && hasWindowFocus() && !editing() && !touching && prefs.getBoolean("hudAutoHide",true);
    }
    private final Runnable hideHud=()->{
        if(canHideHud())hud.setVisibility(View.INVISIBLE);
    };
    private void scheduleHud(){
        hud.removeCallbacks(hideHud);
        if(!canHideHud())return;
        int seconds=Math.max(1,Math.min(60,prefs.getInt("hudSeconds",5)));
        hud.postDelayed(hideHud,seconds*1000L);
    }
    private void wakeHud(){
        if(editing())return;
        hud.setVisibility(View.VISIBLE);
        player.show();
        scheduleHud();
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        int action=event.getActionMasked();
        boolean reveal=action==MotionEvent.ACTION_DOWN && !editing() && hud.getVisibility()!=View.VISIBLE;
        if(action==MotionEvent.ACTION_DOWN){
            touching=true;
            hud.removeCallbacks(hideHud);
        }
        // Hit-test before revealing the buttons. Android keeps the same target
        // through UP, so a wake tap cannot activate a hidden button or seek bar.
        boolean handled=super.dispatchTouchEvent(event);
        if(reveal)wakeHud();
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL){
            touching=false;
            scheduleHud();
        }
        return handled || reveal;
    }
    private SharedPreferences prefs;
    private int scaleLimit,defaultScale;
    int scaleLimit(){return scaleLimit;}
    int defaultScale(){return defaultScale;}
    @Override protected void attachBaseContext(Context base){
        // Restrict density overrides to this activity. Keep camera buffers,
        // frame coordinates and Android's own display settings untouched.
        android.util.DisplayMetrics dm=base.getResources().getDisplayMetrics();
        int longSide=Math.max(dm.widthPixels,dm.heightPixels),shortSide=Math.min(dm.widthPixels,dm.heightPixels);
        float fit=Math.min(longSide/570f,shortSide/280f)/dm.density;
        scaleLimit=Math.max(100,Math.min(160,5*(int)(fit*20)));
        defaultScale=Cc4Layout.matches(Build.MODEL)?Math.min(110,scaleLimit):90;
        int percent=Math.min(scaleLimit,Math.max(65,base.getSharedPreferences("settings",0).getInt("uiScale",defaultScale)));
        if(percent!=100){
            Configuration override=new Configuration();
            override.densityDpi=Math.round(dm.densityDpi*percent/100f);
            base=base.createConfigurationContext(override);
        }
        super.attachBaseContext(base);
    }
    private float aspect=16f/9;
    private volatile float viewport=16f/9;
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable pill(int fill,int line,float radius) {
        GradientDrawable g=new GradientDrawable();
        g.setColor(fill);g.setCornerRadius(dp(radius));
        if(line!=0)g.setStroke(Math.max(dp(.7f),1),line);
        return g;
    }
    private TextView label(String text,int size,int color,boolean bold){
        TextView v=new TextView(this);
        v.setText(text);v.setSingleLine();v.setTextColor(color);v.setTextSize(size);
        v.setGravity(Gravity.CENTER);
        v.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        v.setIncludeFontPadding(false);
        return v;
    }
    private TextView action(String name,View.OnClickListener listener) {
        TextView t=label(name,14,INK,true);
        t.setPadding(dp(15),0,dp(15),0);t.setMinHeight(dp(40));
        t.setOnClickListener(listener);
        t.setOnTouchListener((v,e)->{
            v.setAlpha(e.getActionMasked()==MotionEvent.ACTION_DOWN?.6f:1f);return false;
        });
        return t;
    }
    private void active(TextView b,boolean selected){
        b.setBackground(pill(selected?ACCENT:Color.TRANSPARENT,0,14));
        buttonLabel(b,selected);
    }
    private LinearLayout panel(int gravity,int side,int offset) {
        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4),dp(4),dp(4),dp(4));
        row.setElevation(dp(4));
        row.setBackground(pill(FLOATING,0x38ffffff,18));
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(-2,-2,gravity);
        p.setMargins(dp(side),dp(offset),dp(side),dp(offset));hud.addView(row,p);return row;
    }
    private void layoutUi() {
        root=new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        preview=new SurfaceView(this);preview.getHolder().setFormat(PixelFormat.RGBA_8888);
        root.addView(preview,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        shutter=new View(this);
        shutter.setBackgroundColor(Color.BLACK);
        shutter.setVisibility(View.GONE);
        root.addView(shutter,new FrameLayout.LayoutParams(-1,-1));
        preview.getHolder().addCallback(this);
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fit(aspect));
        View gestureArea=new View(this);
        root.addView(gestureArea,new FrameLayout.LayoutParams(-1,-1));
        hud=new FrameLayout(this);
        root.addView(hud,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout identity=panel(Gravity.TOP|Gravity.START,16,14);
        layersButton=action("\u2630",v->showSettings(false));
        layersButton.setTextSize(25);layersButton.setTextColor(ACCENT);
        layersButton.setPadding(0,0,0,0);
        identity.addView(layersButton,dp(48),dp(48));
        logo=new ImageView(this);
        logo.setImageResource(R.drawable.interfaz_icon);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setPadding(dp(5),dp(5),dp(5),dp(5));
        logo.setBackground(pill(Color.BLACK,0,18));logo.setClipToOutline(true);
        identity.addView(logo,dp(36),dp(36));
        brand=new LinearLayout(this);brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(dp(8),0,dp(12),0);
        TextView title=label("RoadView",16,INK,true);title.setGravity(Gravity.START);
        TextView version=label(versionLabel(),10,MUTED,false);version.setGravity(Gravity.START);
        brand.addView(title);brand.addView(version);identity.addView(brand);
        setLayers(layers);
        info=panel(Gravity.TOP|Gravity.END,16,14);
        stats=label("Starting",12,INK,true);
        stats.setPadding(dp(10),0,dp(10),0);
        info.addView(stats,-2,dp(32));
        note=label("",15,INK,true);note.setSingleLine(false);
        note.setPadding(dp(20),dp(12),dp(20),dp(12));note.setBackground(pill(FLOATING,RULE,16));
        FrameLayout.LayoutParams center=new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER);
        // Keep signal-loss and permission messages readable over an empty preview.
        center.leftMargin=center.rightMargin=dp(28);root.addView(note,center);
        sources=panel(Gravity.BOTTOM|Gravity.START,16,14);
        camera=action("Camera",v->openCameraPicker());
        camera.setContentDescription("Select camera");
        clips=action("Video",v->{
            Intent open=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {startActivityForResult(open,OPEN);}
            catch(Exception e){message("No video picker is installed.");}
        });
        sources.addView(camera);sources.addView(clips);
        lens=action("Lens",v->adjustLens());
        lens.setContentDescription("Fisheye correction");
        lens.setTextColor(ACTION_TEXT);
        sources.addView(lens);
        TextView mark=action("Mark lanes",v->markFrame());
        mark.setTextColor(ACTION_TEXT);sources.addView(mark);
        controls=panel(Gravity.BOTTOM|Gravity.END,16,14);
        mode=action("",v->{
            setPerformanceProfile((profile+1)%MODE.length);
        });
        compute=action("",v->{
            setAutomaticCompute(!gpu);
        });
        controls.addView(mode);
        View sep=new View(this);sep.setBackgroundColor(RULE);
        controls.addView(sep,dp(1),dp(16));controls.addView(compute);
        timeline=panel(Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,16,70);
        timeline.getLayoutParams().width=-1;
        FrameLayout.LayoutParams tl=(FrameLayout.LayoutParams)timeline.getLayoutParams();
        tl.topMargin=0;
        player=new VideoControls(this,gestureArea,timeline,new VideoControls.Actions(){
            public void toggle(){clipCommand(ClipSource::toggle);}
            public void beginScrub(){clipCommand(ClipSource::beginScrub);}
            public void endScrub(long target){
                final int token=generation;
                clipCommand(clip->clip.endScrub(target,()->runOnUiThread(()->{
                    if(token==generation){player.seekAcknowledged();player.progress(position,duration,paused);}
                })));
            }
            public void seekBy(long delta){clipCommand(clip->clip.seekBy(delta));}
            public void beginHold(int direction){clipCommand(clip->clip.beginHold(direction));}
            public void endHold(){clipCommand(ClipSource::endHold);}
            public void rate(float value){prefs.edit().putFloat("videoRate",value).apply();clipCommand(clip->clip.setRate(value));}
        });
        if(!useSystemBars)hud.setOnApplyWindowInsetsListener((v,i)->{
            DisplayCutout d=i.getDisplayCutout();
            if(d!=null)v.setPadding(d.getSafeInsetLeft(),d.getSafeInsetTop(),d.getSafeInsetRight(),d.getSafeInsetBottom());
            return i;
        });
        setContentView(useSystemBars ? Cc4Layout.wrap(root) : root);
        applyHudPreferences();
        refresh();
    }
    void applyHudPreferences(){
        logo.setVisibility(prefs.getBoolean("uiBrand",true)?View.VISIBLE:View.GONE);
        brand.setVisibility(logo.getVisibility());
        info.setVisibility(prefs.getBoolean("uiStats",true)?View.VISIBLE:View.GONE);
        sources.setVisibility(prefs.getBoolean("uiSources",true)?View.VISIBLE:View.GONE);
        controls.setVisibility(prefs.getBoolean("uiPerformance",true)?View.VISIBLE:View.GONE);
    }
    private void showSettings(boolean cameraPage){
        if(settings==null){
            LayerPanel panel=new LayerPanel(this,layers,this::setLayers);
            panel.setOnDismissListener(ignored->{if(settings==panel)settings=null;});
            settings=panel;panel.show();
        }
        if(cameraPage)settings.openCameraSection();
    }
    private void clipCommand(java.util.function.Consumer<ClipSource> command){
        final int token=generation;
        worker.post(()->{if(token==generation && source instanceof ClipSource)command.accept((ClipSource)source);});
    }
    private void markFrame(){
        if(capturing || editor!=null || !foreground || !ready)return;
        capturing=true;
        final int token=generation;
        final Uri clip=video;
        worker.post(()->{
            if(token!=generation){runOnUiThread(()->capturing=false);return;}
            boolean resume=source instanceof ClipSource && ((ClipSource)source).freeze();
            int[] data=engine==null?null:engine.snapshot();
            if(data==null){
                if(resume)((ClipSource)source).toggle();
                runOnUiThread(()->{
                    capturing=false;
                    if(token==generation)Toast.makeText(this,"Wait for the first frame.",Toast.LENGTH_SHORT).show();
                });
                return;
            }
            Bitmap frame=Bitmap.createBitmap(data,4,data[0],data[0],data[1],Bitmap.Config.ARGB_8888);
            long ms=((long)data[3]<<32)|(data[2]&0xffffffffL);
            String group=clip==null?cameraGroup:java.util.UUID.nameUUIDFromBytes(
                clip.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
            runOnUiThread(()->{
                capturing=false;
                if(token!=generation || !foreground || editor!=null)return;
                if(clip==null)stop();
                else {position=ms;paused=!resume;}
                player.suspend();hud.setVisibility(View.INVISIBLE);
                editor=new LaneEditor(this,frame,ms,clip==null?"camera":"video",group,
                    ()->closeEditor(token,resume));
                editor.setPadding(hud.getPaddingLeft(),hud.getPaddingTop(),hud.getPaddingRight(),hud.getPaddingBottom());
                root.addView(editor,new FrameLayout.LayoutParams(-1,-1));
                watchEditorBack();
            });
        });
    }
    private void closeEditor(int token,boolean resume){
        if(editor==null || editor.busy())return;
        root.removeView(editor);editor=null;
        clearEditorBack();
        wakeHud();
        if(token!=generation || video==null){restart();return;}
        if(resume)worker.post(()->{
            if(token==generation && source instanceof ClipSource)((ClipSource)source).toggle();
        });
    }
    // Android 16 no longer calls Activity.onBackPressed for target 36.
    // Intercept Back only while editing so the main screen keeps system navigation.
    private void watchEditorBack(){
        if(Build.VERSION.SDK_INT>=33 && removeEditorBack==null){
            android.window.OnBackInvokedCallback callback=this::cancelEditor;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback);
            removeEditorBack=()->getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(callback);
        }
    }
    private void clearEditorBack(){
        if(removeEditorBack!=null){removeEditorBack.run();removeEditorBack=null;}
    }
    private void cancelEditor(){
        if(framingEditor!=null)finishFraming(null);
        else if(editor!=null)editor.cancel();
        else if(cancelCalibration!=null)cancelCalibration.run();
    }
    // Legacy dispatch for API 29–32. On newer systems watchEditorBack registers
    // a platform OnBackInvokedCallback and removes it when the editor closes.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed(){
        if(framingEditor!=null || editor!=null || calibration!=null)cancelEditor();
        else super.onBackPressed();
    }
    String versionLabel(){
        try {return "v"+getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(PackageManager.NameNotFoundException e){return "Version unavailable";}
    }
    int performanceProfile(){return profile;}
    boolean automaticCompute(){return gpu;}
    void setPerformanceProfile(int value){
        value=Math.max(0,Math.min(MODE.length-1,value));if(value==profile)return;
        profile=value;prefs.edit().putInt("profile",profile).apply();refresh();changeModel();
    }
    void setAutomaticCompute(boolean value){
        if(value==gpu)return;gpu=value;prefs.edit().putBoolean("gpu",gpu).apply();refresh();changeModel();
    }
    private void refresh(){
        active(camera,video==null && permission());active(clips,video!=null);
        String title="Camera";
        if(video==null && useSystemBars && input!=Cc4Input.AUTO)title=input.label;
        if(video==null && !useSystemBars){
            String id=PhoneCameras.selected(this);
            String names=CameraAssignments.phoneLabel(this,id);
            if(!names.isEmpty())title=names;
            else if(id!=null && id.length()<=6)title+=" "+id;
        }
        camera.setText(title+"  \u25be");
        lens.setVisibility(video==null && permission()?View.VISIBLE:View.GONE);
        lens.setText(input.surround()?"Lens":"Zoom");
        lens.setContentDescription(input.surround()?"Fisheye correction":"Zoom and pan");
        mode.setText(MODE[profile]+"  \u21bb");
        compute.setText(gpu?"Auto":"CPU");compute.setTextColor(ACTION_TEXT);
        player.enable(video!=null);
        stats.setText(video==null && !permission()?"Ready":"Starting");
    }
    private void adjustLens(){
        if(!permission() || video!=null || framingEditor!=null)return;
        hud.setVisibility(View.INVISIBLE);
        framingEditor=new CameraFraming(this,preview,input.surround(),framing,this::applyFraming,this::finishFraming);
        root.addView(framingEditor,new FrameLayout.LayoutParams(-1,-1));
        watchEditorBack();
    }
    private void finishFraming(LensSettings saved){
        if(saved==null)applyFraming(useSystemBars?LensSettings.load(this,input):LensSettings.loadPhone(this));
        else if(useSystemBars)saved.save(this,input);
        else saved.savePhone(this);
        root.removeView(framingEditor);framingEditor=null;
        clearEditorBack();
        wakeHud();
    }
    private void applyFraming(LensSettings next){
        boolean resize=next.fullFrame!=framing.fullFrame;
        framing=next;
        projectCalibration();
        if(resize)fit(aspect);
        int token=generation;
        worker.post(()->{
            if(token==generation && source instanceof CameraSource camera)camera.setFraming(next);
        });
    }
    void openCameraPicker(){
        if(sourcePicker!=null || cameraSetup || editing())return;
        if(!permission()){
            askCameraPermission();
            return;
        }
        android.app.Dialog picker=new android.app.Dialog(this,R.style.RoadTheme);
        sourcePicker=picker;
        picker.setOnDismissListener(ignored->{if(sourcePicker==picker)sourcePicker=null;});
        Window window=picker.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x66000000));
        FrameLayout outer=new FrameLayout(this);
        outer.setOnClickListener(v->picker.dismiss());
        ScrollView scroll=new ScrollView(this);
        scroll.setClickable(true);
        scroll.setBackground(pill(SHEET,RULE,20));
        scroll.setElevation(dp(8));
        outer.addView(scroll,new FrameLayout.LayoutParams(Math.min(dp(490),Math.max(dp(240),root.getWidth()-dp(32))),-2,Gravity.CENTER));
        LinearLayout body=new LinearLayout(this);
        body.setPadding(dp(16),dp(10),dp(16),dp(14));
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        LinearLayout header=new LinearLayout(this);
        TextView title=label("Camera source",18,INK,true);title.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        header.addView(title,new LinearLayout.LayoutParams(0,dp(46),1));
        TextView done=action("Close",v->picker.dismiss());done.setTextColor(ACTION_TEXT);
        header.addView(done);body.addView(header);
        if(!useSystemBars){
            picker.setContentView(outer);
            window.getDecorView().setSystemUiVisibility(getWindow().getDecorView().getSystemUiVisibility());
            picker.show();window.setLayout(-1,-1);
            phonePicker(picker,body);
            return;
        }
        long cockpit=Cc4Input.cockpitVersion(this);
        CameraAssignments mapping=new CameraAssignments(this);
        Cc4Input[][] rows={{Cc4Input.AUTO,Cc4Input.ANDROID},{Cc4Input.SHARED},
                {Cc4Input.FRONT,Cc4Input.REAR},{Cc4Input.AVM_FRONT,Cc4Input.AVM_REAR},{Cc4Input.LEFT,Cc4Input.RIGHT}};
        for(Cc4Input[] row:rows){
            if(row[0]==Cc4Input.SHARED && cockpit<21)continue;
            if(row[0]==Cc4Input.FRONT){
                TextView heading=label("Direct DVR  \u00b7  May interrupt another preview",13,MUTED,false);
                heading.setSingleLine(false);
                heading.setPadding(0,dp(10),0,dp(6));body.addView(heading);
            }
            LinearLayout choices=new LinearLayout(this);
            for(Cc4Input item:row){
                String caption=item.label;
                if(item.channel>=0)caption+="  \u00b7  "+mapping.resolve(item);
                if(item==Cc4Input.AUTO && video==null && input==item && activeRoute!=null)
                    caption+="  \u00b7  "+activeRoute;
                TextView button=action(caption,v->{picker.dismiss();selectCamera(item);});
                button.setContentDescription("Camera source "+item.label);
                button.setPadding(dp(4),0,dp(4),0);
                button.setSingleLine(false);button.setMaxLines(2);
                boolean selected=video==null && input==item;
                button.setSelected(selected);buttonLabel(button,selected);
                button.setBackground(pill(selected?ACCENT:WELL,0,12));
                LinearLayout.LayoutParams bounds=new LinearLayout.LayoutParams(0,dp(48),1);
                bounds.setMargins(dp(3),dp(3),dp(3),dp(3));choices.addView(button,bounds);
            }
            body.addView(choices);
        }
        TextView setup=action("Camera setup",v->{
            picker.dismiss();
            openCameraSetup();
        });
        setup.setBackground(pill(PEACH,0,12));setup.setTextColor(ACTION_TEXT);
        LinearLayout.LayoutParams setupSize=new LinearLayout.LayoutParams(-1,dp(48));
        setupSize.setMargins(dp(3),dp(10),dp(3),0);
        body.addView(setup,setupSize);
        picker.setContentView(Cc4Layout.wrap(outer));
        Cc4Layout.showSystemBars(window);picker.show();window.setLayout(-1,-1);
    }
    private void phonePicker(android.app.Dialog picker,LinearLayout body){
        // Keep the current preview running while enumerating. A late scan cannot
        // select a camera or replace a list after the user has left the picker.
        body.removeViews(1,body.getChildCount()-1);
        TextView status=label("Checking cameras…",14,MUTED,false);
        body.addView(status,-1,dp(52));
        worker.post(()->{
            java.util.List<PhoneCameras.Entry> inputs=PhoneCameras.list(getApplicationContext());
            runOnUiThread(()->{
                if(sourcePicker!=picker || !picker.isShowing() || isDestroyed())return;
                body.removeView(status);
                String chosen=PhoneCameras.selected(this);
                phoneOption(picker,body,null,"Auto","Main rear camera",chosen==null);
                boolean found=false;
                for(PhoneCameras.Entry entry:inputs){
                    boolean matches=entry.id.equals(chosen);
                    found|=matches;
                    String role=CameraAssignments.phoneLabels(this,entry.id,true);
                    phoneOption(picker,body,entry.id,role.isEmpty()?entry.label:role+"  ·  "+entry.label,entry.detail,matches);
                }
                if(inputs.isEmpty() || (chosen!=null && !found)){
                    status.setText(inputs.isEmpty()?"No cameras available":"Saved camera unavailable");
                    body.addView(status,-1,dp(44));
                }
                TextView setup=action("Camera setup",v->{picker.dismiss();openCameraSetup();});
                setup.setBackground(pill(PEACH,0,12));setup.setTextColor(ACTION_TEXT);
                body.addView(setup,-1,dp(48));
            });
        });
    }
    private void phoneOption(android.app.Dialog picker,LinearLayout body,String id,String name,String detail,boolean selected){
        TextView choice=action(name,v->{
            PhoneCameras.select(this,id);
            picker.dismiss();
            selectCamera(Cc4Input.ANDROID);
        });
        choice.setContentDescription("Camera source "+name);
        choice.setSingleLine(false);
        choice.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        choice.setPadding(dp(16),dp(10),dp(16),dp(10));
        choice.setMinHeight(dp(52));choice.setSelected(selected);
        choice.setBackground(pill(selected?ACCENT:WELL,0,12));
        buttonLabel(choice,selected);
        if(detail!=null && !detail.isEmpty()){
            android.text.SpannableString caption=new android.text.SpannableString(name+"\n"+detail);
            caption.setSpan(new android.text.style.RelativeSizeSpan(.86f),name.length()+1,caption.length(),0);
            if(!selected)caption.setSpan(new android.text.style.ForegroundColorSpan(MUTED),name.length()+1,caption.length(),0);
            choice.setText(caption);
        }
        LinearLayout.LayoutParams row=new LinearLayout.LayoutParams(-1,-2);row.setMargins(0,dp(3),0,dp(3));
        body.addView(choice,row);
    }
    void openCameraSetup(){
        showSettings(true);
    }
    String frontHistory(){return String.join("\n",frontStatus.values());}
    Cc4Input setupPosition(){
        return input.channel>=0?input:Cc4Input.FRONT;
    }
    void beginCameraSetup(Runnable ready){
        cameraSetup=true;++generation;shutter.setVisibility(View.VISIBLE);
        worker.post(()->{
            Source previous=source;
            release();
            if(previous instanceof CameraSource camera)camera.afterRelease(ready);
            else runOnUiThread(ready);
        });
    }
    void endCameraSetup(){
        if(!cameraSetup)return;
        cameraSetup=false;loadCalibration();refresh();restart();
    }
    void askCameraPermission(){
        if(asked && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)){
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));
        }else{
            asked=true;
            requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA);
        }
    }
    void useCamera(String id,Cc4Input role){
        if(!useSystemBars)PhoneCameras.select(this,id);
        selectCamera(useSystemBars?role:Cc4Input.ANDROID);
        if(settings!=null)settings.dismiss();
    }
    private void selectCamera(Cc4Input next){
        input=next;
        if(useSystemBars)prefs.edit().putString("cc4Camera",input.name()).apply();
        video=null;position=duration=0;paused=false;
        loadCalibration();refresh();restart();
    }
    private String calibrationKey(String key){
        if(!useSystemBars && video==null)return key+PhoneCameras.key(this);
        return useSystemBars && video==null && input.channel>=0?key+".dvr"+new CameraAssignments(this).resolve(input):key;
    }
    private void loadCalibration(){
        framing=video!=null?LensSettings.ORIGINAL:useSystemBars?LensSettings.load(this,input):LensSettings.loadPhone(this);
        projectCalibration();
        if(root!=null)fit(aspect);
    }
    private void projectCalibration(){
        // Store the reference before digital zoom so reframing cannot move it off its landmark.
        referenceX=.5f+(prefs.getFloat(calibrationKey("referenceX"),.5f)-framing.focusX)*framing.zoom;
        horizon=.5f+(prefs.getFloat(calibrationKey("horizon"),.48f)-framing.focusY)*framing.zoom;
    }
    void calibrateCamera(){
        if(calibration!=null)return;
        final float oldX=referenceX,oldY=horizon;
        player.suspend();
        hud.setVisibility(View.INVISIBLE);
        Runnable finish=()->{
            root.removeView(calibration);calibration=null;cancelCalibration=null;clearEditorBack();
            wakeHud();
        };
        cancelCalibration=()->{referenceX=oldX;horizon=oldY;finish.run();};
        calibration=new CameraCalibration(this,preview,referenceX,horizon,
            (x,y)->{referenceX=x;horizon=y;},
            ()->{prefs.edit().putFloat(calibrationKey("referenceX"),framing.focusX+(referenceX-.5f)/framing.zoom)
                    .putFloat(calibrationKey("horizon"),framing.focusY+(horizon-.5f)/framing.zoom).apply();finish.run();},
            cancelCalibration);
        root.addView(calibration,new FrameLayout.LayoutParams(-1,-1));
        watchEditorBack();
    }
    private void fit(float ratio){
        aspect=ratio;
        int w=root.getWidth(),h=root.getHeight();
        if(w==0 || h==0)return;
        boolean whole=video==null && (input.surround() || framing.correction>0) && framing.fullFrame;
        viewport=whole?ratio:(float)w/h;
        // Do not discard sensor edges again when the window is not 16:9.
        int dw=whole?Math.min(w,Math.round(h*ratio)):Math.max(w,Math.round(h*ratio));
        int dh=whole?Math.min(h,Math.round(w/ratio)):Math.max(h,Math.round(w/ratio));
        FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)preview.getLayoutParams();
        if(p.width!=dw || p.height!=dh){p.width=dw;p.height=dh;preview.setLayoutParams(p);}
    }
    private void message(String msg){
        note.setVisibility(msg==null?View.GONE:View.VISIBLE);
        if(msg!=null)note.setText(msg);
    }
    private static String stamp(long ms){return String.format(Locale.US,"%d:%02d",ms/60000,(ms/1000)%60);}
    private boolean useSystemBars;
    String deviceModel(){return Build.MODEL;}
    boolean usesSystemBars(){return useSystemBars;}
    private void applyWindowMode(){
        if(useSystemBars){
            Cc4Layout.showSystemBars(getWindow());
            return;
        }
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs=getSharedPreferences("settings",MODE_PRIVATE);
        layers=prefs.getInt("layers",65535);
        if(!prefs.getBoolean("road_surface_controls_v1",false)){
            layers|=262144;
            prefs.edit().putInt("layers",layers).putBoolean("road_surface_controls_v1",true).apply();
        }
        if(!prefs.getBoolean("signsV1",false)){layers|=131072;prefs.edit().putBoolean("signsV1",true).putInt("layers",layers).apply();}
        if(!prefs.getBoolean("multiLaneV1",false)){
            layers|=4096;
            if((layers&768)==768)layers|=8192|16384|32768;
            int mode=(layers&768)==256?1:(layers&768)==512?2:0;
            prefs.edit().putInt("layers",layers).putBoolean("multiLaneV1",true)
                .putInt("trafficExtras"+mode,layers&(1024|8192|16384|32768)).apply();
        }
        profile=prefs.getInt("profile",1);gpu=prefs.getBoolean("gpu",true);
        if(b!=null){ video=b.getParcelable("clip");position=b.getLong("time");paused=b.getBoolean("paused");}
        thread=new HandlerThread("RoadView frames",android.os.Process.THREAD_PRIORITY_DISPLAY);
        thread.start();worker=new Handler(thread.getLooper());
        useSystemBars=Cc4Layout.matches(deviceModel());
        if(useSystemBars)input=Cc4Input.saved(prefs.getString("cc4Camera","AUTO"));
        loadCalibration();
        applyWindowMode();layoutUi();
    }
    @Override public void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putParcelable("clip",video);b.putLong("time",position);b.putBoolean("paused",paused);
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus)applyWindowMode();
        if(hud==null)return;
        if(focus)wakeHud();
        else hud.removeCallbacks(hideHud);
    }
    @Override protected void onResume(){
        super.onResume();foreground=true;refresh();restart();wakeHud();
        if(settings!=null)settings.resumeCamera();
    }
    @Override protected void onPause(){
        if(settings!=null)settings.pauseCamera();
        if(framingEditor!=null)finishFraming(null);
        foreground=false;touching=false;hud.removeCallbacks(hideHud);player.suspend();stop();super.onPause();
    }
    @Override protected void onDestroy(){
        if(sourcePicker!=null){sourcePicker.dismiss();sourcePicker=null;}
        if(settings!=null){settings.dismiss();settings=null;}
        clearEditorBack();stop();thread.quitSafely();super.onDestroy();
    }
    @Override public void surfaceCreated(SurfaceHolder h){ready=true;restart();}
    @Override public void surfaceDestroyed(SurfaceHolder h){ready=false;stop();}
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int w,int h){}
    boolean permission(){return checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED;}
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] results){
        super.onRequestPermissionsResult(code,p,results);
        if(code==CAMERA && permission()){
            asked=false;
            if(cameraSetup){if(settings!=null)settings.resumeCamera();return;}
            if(useSystemBars)selectCamera(input);
            else{refresh();openCameraPicker();}
        }
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==OPEN && result==RESULT_OK && data!=null && data.getData()!=null){
            video=data.getData();position=duration=0;paused=false;loadCalibration();refresh();restart();
        }
    }
    void testVideo(Uri clip){video=clip;position=0;paused=false;refresh();restart();}
    private void changeModel(){
        final int token=generation,model=profile;
        final boolean useGpu=gpu;
        worker.post(()->{
            if(token!=generation || engine==null)return;
            try {
                Engine previous=engine;
                engine=new Engine(getApplicationContext(),model,useGpu);
                previous.close();
            } catch(Exception e){
                Log.e("RoadView","Model change",e);
                runOnUiThread(()->{if(token==generation)message("Profile unchanged. Try again.");});
            }
        });
    }
    private void release(){
        if(source!=null){source.close();source=null;}
        if(engine!=null){engine.close();engine=null;}
    }
    private void stop(){
        ++generation;
        if(worker!=null)worker.post(this::release);
    }
    private void restart(){
        stop();
        if(!ready || !foreground || editor!=null || cameraSetup)return;
        if(video==null && !permission()){
            message("Tap Camera for a live view or Video to open a file.\nFrames are processed on this device.");
            return;
        }
        final int token=generation, model=profile;
        final Uri clip=video;
        final Cc4Input selected=input;
        activeRoute=null;
        shutter.setVisibility(clip==null?View.VISIBLE:View.GONE);
        final boolean acceleration=gpu;
        final long initial=position;
        final boolean hold=paused;
        final Surface target=preview.getHolder().getSurface();
        final Display display=getWindowManager().getDefaultDisplay();
        message(clip==null?"Opening camera":"Opening video");
        worker.post(()->{
            if(token!=generation)return;
            try {
                engine=new Engine(getApplicationContext(),model,acceleration);
                Source.Sink sink=new Output(token,target);
                source=clip==null?new CameraSource(getApplicationContext(),display,worker,sink,useSystemBars,selected):
                        new ClipSource(getApplicationContext(),clip,worker,sink,initial,hold);
                if(token==generation)source.start();
            } catch(Exception | LinkageError e) {
                Log.e("RoadView","Start",e);release();
                runOnUiThread(()->{if(token==generation)message(clip==null?
                    "Tap Camera to retry.":"Choose another video.");});
            }
        });
    }
    private final class Output implements Source.Sink {
        final int token;
        final Surface surface;
        long since;
        int frames,detectStart,errors;
        float displayRatio;
        boolean first=true,failed;
        Engine activeEngine;
        Output(int token,Surface target){this.token=token;this.surface=target;}
        void post(Runnable r){runOnUiThread(()->{if(token==generation)r.run();});}
        @Override public void cameraInterrupted(String reason){post(()->{
            shutter.setVisibility(View.VISIBLE);
            if(!"Camera interrupted".equals(reason))activeRoute=null;
            stats.setText("Waiting for camera");
            message(reason);
        });}
        @Override public void cameraDetails(Cc4Input position,String summary){post(()->frontStatus.put(position,summary));}
        @Override public void status(String text){post(()->{
            if(text==null)shutter.setVisibility(View.GONE);
            message(text);
        });}
        @Override public void cameraRoute(String name){post(()->{
            activeRoute=name;shutter.setVisibility(View.GONE);
        });}
        @Override public void progress(long ms,long total,boolean stop){
            if(token!=generation)return;
            position=ms;duration=total;paused=stop;
            post(()->player.progress(ms,total,stop));
        }
        @Override public void reset(){
            if(token==generation && engine!=null){engine.reset();first=true;}
        }
        @Override public int frame(Image img,int rotation,long ms) {
            return render(img,null,0,0,rotation,ms);
        }
        @Override public int texture(java.nio.ByteBuffer rgba,int w,int h,int rotation,long ms){
            return render(null,rgba,w,h,rotation,ms);
        }
        private int render(Image img,java.nio.ByteBuffer rgba,int w,int h,int rotation,long ms) {
            if(token!=generation || !surface.isValid() || engine==null)return 0;
            if(activeEngine!=engine){
                activeEngine=engine;
                first=true;frames=detectStart=0;failed=false;
            }
            int result=engine.render(img,rgba,w,h,surface,rotation,ms,layers,referenceX,horizon,
                    viewport,useSystemBars && source instanceof CameraSource,
                    source instanceof CameraSource camera && camera.wideSide());
            if(result<=0){
                if(++errors==5 && source instanceof ClipSource)status("Frame unavailable. Retry Video.");
                return result;
            }
            float ratio=engine.stats[10];
            if(displayRatio!=ratio){displayRatio=ratio;post(()->fit(ratio));}
            if(first || errors>=5){
                first=false;post(()->{message(null);stats.setText("Loading detector");});
                since=SystemClock.elapsedRealtime();
            }
            errors=0;
            float[] s=engine.stats;
            if(s[0]<0 && !failed){
                failed=true;status("Try CPU or another profile.");
            }
            frames++;
            long now=SystemClock.elapsedRealtime(),dt=now-since;
            if(dt>=950){
                float fps=frames*1000f/dt,rate=(s[2]-detectStart)*1000f/dt;
                String backend=s[0]<0?"Error":s[0]==2?"GPU":s[0]==1?"CPU":"Loading";
                String text=String.format(Locale.US,"%s   %.0f FPS    %.1f AI/s    %.0f ms",backend,fps,rate,s[1]);
                if((layers&131072)!=0 && s[7]<0)text+="   Signs unavailable";
                if(s[3]>420 && s[0]>0)text=backend+"    Slow detection  \u00b7  Try Fast";
                if((layers&262144)!=0 && s[8]<0)text+="   Potholes unavailable";
                else if((layers&262144)!=0 && s[8]==0 && s[0]>0)text+="   Potholes loading";
                final String current=text;
                post(()->{stats.setText(current);stats.setTextColor(current.contains("Slow")?ACTION_TEXT:INK);});
                if((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0)
                    Log.i("RoadView",text+" boxes="+(int)s[4]+" age="+(int)s[3]+" flow="+s[5]+" pothole_status="+(int)s[8]+" potholes="+(int)s[9]);
                frames=0;detectStart=(int)s[2];since=now;
            }
            return result;
        }
    }
}
