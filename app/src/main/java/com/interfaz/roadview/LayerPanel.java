package com.interfaz.roadview;

import static com.interfaz.roadview.RoadPalette.*;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import java.util.function.IntConsumer;

/** Sectioned settings; drawing options apply without restarting the camera. */
final class LayerPanel extends Dialog {
    // The small category swatches correspond to the native overlays.
    private static final int CYAN=0xff00b2d8, GREEN=0xff20ae68, PURPLE=0xff9a62ce, ORANGE=0xffff9200;
    private static final int OPTIONAL=1024|8192|16384|32768;
    private final RoadView host;
    private final IntConsumer update;
    private static final int CAMERA=5,DISPLAY=6,PRIVACY=7,ABOUT=8;
    private static final String[] NAMES={"Detections","Lanes","Calibration","Performance","Signs",
            "Camera setup","User interface","Privacy","About"};
    private final TextView[] directionTabs=new TextView[3],sectionTabs=new TextView[NAMES.length];
    private final LinearLayout[] sections=new LinearLayout[NAMES.length];
    private final TextView title;
    private final FrameLayout content;
    private CameraSetup camera;
    private Switch unknown,crossing,still,profile;
    private ScrollView scroll;
    private int bits;
    private boolean syncing;

    LayerPanel(RoadView activity,int flags,IntConsumer cb){
        super(activity,R.style.RoadTheme);
        host=activity;bits=flags;update=cb;
        Window window=getWindow();
        window.setBackgroundDrawable(new ColorDrawable(0x66000000));
        FrameLayout outer=new FrameLayout(host);
        outer.setOnClickListener(v->dismiss());
        LinearLayout sheet=stack(false);
        sheet.setClickable(true);sheet.setBackground(shape(SHEET,18));sheet.setClipToOutline(true);
        int margin=dp(host.usesSystemBars()?10:6);
        FrameLayout.LayoutParams panel=new FrameLayout.LayoutParams(-1,-1);
        panel.setMargins(margin,margin,margin,margin);outer.addView(sheet,panel);
        if(!host.usesSystemBars()){
            // Only account for visible bars. Stable insets include a hidden status bar.
            if(android.os.Build.VERSION.SDK_INT>=30)window.setDecorFitsSystemWindows(false);
            outer.setOnApplyWindowInsetsListener((v,insets)->{
                Insets edges=android.os.Build.VERSION.SDK_INT>=30
                        ?insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout())
                        :insets.getSystemWindowInsets();
                v.setPadding(edges.left,edges.top,edges.right,edges.bottom);
                return insets;
            });
        }

        LinearLayout side=stack(true);
        side.setBackgroundColor(0xfff8f6f4);
        sheet.addView(side,dp(160),-1);
        sheet.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int width=r-l;
            int sidebar=Math.min(Math.round(width*.38f),Math.max(dp(148),Math.min(dp(224),Math.round(width*.26f))));
            ViewGroup.LayoutParams p=side.getLayoutParams();
            if(p.width!=sidebar){p.width=sidebar;side.setLayoutParams(p);}
        });
        LinearLayout identity=stack(false);
        identity.setPadding(dp(14),0,dp(6),0);
        identity.addView(logo(),dp(32),dp(32));
        TextView brand=text("RoadView",16,INK);brand.setPadding(dp(8),0,0,0);
        identity.addView(brand,-2,-2);
        side.addView(identity,-1,dp(56));
        ScrollView navScroll=new ScrollView(host);
        navScroll.setScrollbarFadingEnabled(false);
        LinearLayout navigation=stack(true);
        navigation.setPadding(dp(8),0,dp(8),dp(8));
        navScroll.addView(navigation,-1,-2);
        side.addView(navScroll,new LinearLayout.LayoutParams(-1,0,1));
        for(int i=0;i<NAMES.length;i++){
            final int index=i;
            TextView tab=sectionTabs[i]=text(NAMES[i],15,INK);
            tab.setPadding(dp(12),dp(8),dp(6),dp(8));tab.setMinHeight(dp(48));
            tab.setContentDescription(NAMES[i]+" settings");
            tab.setOnClickListener(v->section(index));
            navigation.addView(tab,-1,-2);
        }
        LinearLayout right=stack(true);
        right.setPadding(dp(14),0,dp(14),dp(4));
        sheet.addView(right,new LinearLayout.LayoutParams(0,-1,1));
        LinearLayout header=stack(false);
        title=text("",19,INK);title.setAccessibilityHeading(true);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView done=text("Done",15,INK);done.setGravity(Gravity.CENTER);
        buttonLabel(done,true);done.setBackground(shape(ACCENT,12));done.setOnClickListener(v->dismiss());
        header.addView(done,dp(86),dp(44));right.addView(header,-1,dp(56));
        View rule=new View(host);rule.setBackgroundColor(RULE);right.addView(rule,-1,1);
        content=new FrameLayout(host);
        right.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        scroll=new ScrollView(host);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(true);
        LinearLayout body=stack(true);body.setGravity(Gravity.TOP);
        for(int i=0;i<sections.length;i++){
            if(i==CAMERA)continue;
            sections[i]=stack(true);sections[i].setPadding(0,dp(8),0,dp(12));
            sections[i].setGravity(Gravity.TOP);body.addView(sections[i],-1,-2);
        }
        scroll.addView(body,new ScrollView.LayoutParams(-1,-2));
        content.addView(scroll,-1,-1);
        detections(sections[0]);lanes(sections[1]);calibration(sections[2]);performance(sections[3]);signs(sections[4]);
        display(sections[DISPLAY]);
        privacy(sections[PRIVACY]);
        about(sections[ABOUT]);
        setContentView(host.usesSystemBars() ? Cc4Layout.wrap(outer) : outer);
        markDirection(mode());section(0);
    }
    @Override protected void onStart(){
        super.onStart();
        Window w=getWindow();
        if(w!=null){
            w.setLayout(-1,-1);
            if(host.usesSystemBars())Cc4Layout.showSystemBars(w);
            else w.getDecorView().setSystemUiVisibility(host.getWindow().getDecorView().getSystemUiVisibility());
        }
    }
    void openCameraSection(){section(CAMERA);}
    void pauseCamera(){if(camera!=null)camera.pauseScan();}
    void resumeCamera(){if(camera!=null)camera.resumePreview();}
    private void closeCamera(){
        if(camera==null)return;
        CameraSetup old=camera;camera=null;
        old.close();content.removeView(old);
    }
    @Override public void dismiss(){
        closeCamera();
        super.dismiss();
    }
    private void section(int current){
        if(current!=CAMERA)closeCamera();
        title.setText(NAMES[current]);
        for(int i=0;i<sections.length;i++){
            if(i!=CAMERA)sections[i].setVisibility(i==current?View.VISIBLE:View.GONE);
            decorate(sectionTabs[i],i==current);
        }
        TextView tab=sectionTabs[current];
        tab.post(()->{
            if(tab.isSelected())tab.requestRectangleOnScreen(new Rect(0,0,tab.getWidth(),tab.getHeight()),true);
        });
        scroll.setVisibility(current==CAMERA?View.GONE:View.VISIBLE);
        if(current==CAMERA && camera==null){
            camera=new CameraSetup(host);
            content.addView(camera,-1,-1);
        }
        scroll.post(()->scroll.scrollTo(0,0));
    }
    private ImageView logo(){
        ImageView mark=new ImageView(host);
        mark.setImageResource(R.drawable.interfaz_icon);
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mark.setPadding(dp(5),dp(5),dp(5),dp(5));
        mark.setBackground(shape(Color.BLACK,40));mark.setClipToOutline(true);
        return mark;
    }
    private void about(LinearLayout body){
        LinearLayout info=stack(false);
        info.setPadding(dp(6),dp(18),dp(6),dp(18));
        info.addView(logo(),dp(56),dp(56));
        LinearLayout details=stack(true);
        details.setPadding(dp(16),0,0,0);
        details.addView(text("Interfaz RoadView",20,INK));
        details.addView(text(host.versionLabel(),15,MUTED));
        info.addView(details);
        body.addView(info,-1,-2);
        TextView credit=text("Created by INTERFAZ SRL",15,INK);
        credit.setPadding(dp(6),dp(6),dp(6),dp(6));body.addView(credit,-1,-2);
    }
    // The same plain text is used to prepare the public policy page. No web view or network access.
    private void privacy(LinearLayout body){
        try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.InputStreamReader(
                host.getResources().openRawResource(R.raw.privacy),java.nio.charset.StandardCharsets.UTF_8))){
            boolean heading=true;
            String line;
            while((line=reader.readLine())!=null){
                if(line.isEmpty()){heading=true;continue;}
                TextView paragraph=text(line,heading?16:14,heading?INK:MUTED);
                paragraph.setAccessibilityHeading(heading);
                paragraph.setPadding(dp(6),dp(heading?10:4),dp(6),dp(4));
                if(!heading){
                    paragraph.setTypeface(Typeface.DEFAULT);
                    paragraph.setLineSpacing(0,1.15f);
                    paragraph.setTextIsSelectable(true);
                }
                body.addView(paragraph,-1,-2);
                heading=false;
            }
        }catch(java.io.IOException e){
            body.addView(text("Privacy policy unavailable. Reopen settings to try again.",14,INK));
        }
    }
    private void detections(LinearLayout body){
        heading(body,"VEHICLE DIRECTION");
        LinearLayout options=stack(false);options.setBackground(shape(WELL,12));
        options.setPadding(dp(3),dp(3),dp(3),dp(3));
        String[] names={"All traffic","Same direction","Oncoming"};
        for(int i=0;i<3;i++){
            final int index=i;
            TextView tab=directionTabs[i]=text(names[i],14,INK);tab.setGravity(Gravity.CENTER);
            tab.setOnClickListener(v->selectDirection(index));
            options.addView(tab,new LinearLayout.LayoutParams(0,dp(46),1));
        }
        body.addView(options,-1,-2);
        unknown=toggle(body,"Unknown direction",10,MUTED);
        heading(body,"ROAD USERS");
        toggle(body,"Cars",0,CYAN);toggle(body,"Pedestrians",1,GREEN);
        toggle(body,"Two-wheelers",2,PURPLE);toggle(body,"Trucks",3,CYAN);toggle(body,"Buses",4,CYAN);
        toggle(body,"Lead vehicle",11,ACCENT);
        heading(body,"ROAD SURFACE");
        toggle(body,"Potholes",18,0xffffcf25);
        heading(body,"SIDE-ON VEHICLES");
        crossing=toggle(body,"Crossing",13,0xffffb75a);
        still=toggle(body,"Stationary",14,MUTED);
        profile=toggle(body,"Unknown motion",15,0xffb6cfee);
        heading(body,"BOX APPEARANCE");
        toggle(body,"Inner glow",6,CYAN);toggle(body,"Orange corners",7,ORANGE);
    }
    private void lanes(LinearLayout body){
        toggle(body,"Lane boundaries",5,ACCENT);
        toggle(body,"Adjacent lines",12,0xff65ade3);
        heading(body,"LANE COLORS");
        LinearLayout modes=stack(false);modes.setBackground(shape(WELL,12));
        modes.setPadding(dp(3),dp(3),dp(3),dp(3));body.addView(modes,-1,-2);
        TextView paint=text("Road markings",14,INK),center=text("Lane centering",14,INK);
        for(TextView tab:new TextView[]{paint,center}){
            tab.setGravity(Gravity.CENTER);
            modes.addView(tab,new LinearLayout.LayoutParams(0,dp(46),1));
        }
        LinearLayout key=stack(true);key.setPadding(0,dp(8),0,0);body.addView(key,-1,-2);
        Runnable refresh=()->{
            boolean centering=(bits&(1<<16))!=0;
            decorate(paint,!centering);decorate(center,centering);
            key.removeAllViews();
            legend(key,0xffec372c,centering?"Near the edge":"Solid line or road edge");
            legend(key,0xff1ab45c,centering?"Centered":"Dashed line");
            legend(key,IDLE,"Uncertain");
            legend(key,0xff65ade3,"Adjacent lane");
        };
        paint.setOnClickListener(v->{bits&=~(1<<16);refresh.run();publish();});
        center.setOnClickListener(v->{bits|=1<<16;refresh.run();publish();});
        refresh.run();
    }
    private void legend(LinearLayout body,int color,String name){
        LinearLayout row=stack(false);
        View swatch=new View(host);swatch.setBackground(shape(color,3));
        row.addView(swatch,dp(22),dp(5));
        TextView label=text(name,14,INK);label.setPadding(dp(12),0,0,0);
        row.addView(label,-2,dp(36));body.addView(row,-1,-2);
    }
    private void calibration(LinearLayout body){
        TextView button=text("Calibrate center & horizon",16,INK);
        buttonLabel(button,true);button.setGravity(Gravity.CENTER);button.setBackground(shape(ACCENT,12));
        button.setOnClickListener(v->{dismiss();host.calibrateCamera();});
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(54));p.topMargin=dp(12);body.addView(button,p);
    }
    private void signs(LinearLayout body){
        toggle(body,"Traffic signs",17,ORANGE);
        heading(body,"VISIBILITY & DURATION");
        android.content.SharedPreferences prefs=host.getSharedPreferences("settings",0);
        int[] seconds=SignSettings.durations(prefs);
        for(int i=1;i<SignSettings.NAMES.length;i++){
            final int kind=i;
            Switch visible=new Switch(host);visible.setText(SignSettings.NAMES[i]);visible.setTextColor(INK);
            visible.setTextSize(15);styleSwitch(visible);visible.setMinHeight(dp(48));
            visible.setChecked((SignSettings.mask(prefs)&(1<<i))!=0);
            visible.setOnCheckedChangeListener((v,on)->{
                int mask=SignSettings.mask(prefs);
                prefs.edit().putInt("signDisplayMask",on?mask|(1<<kind):mask&~(1<<kind)).apply();
            });
            body.addView(visible,-1,-2);
            if(seconds[i]==0)continue;
            String basis=(i==2 || i==3)?"While moving":(i==6 || i==10 || i==11 || i==12 || i==13)?"After confirmation":"After last detection";
            LinearLayout timing=stack(false);
            timing.addView(text(basis,13,MUTED),-2,-2);
            TextView duration=text(seconds[i]+" s",14,ACTION_TEXT);
            duration.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            SeekBar slider=new SeekBar(host);slider.setProgressDrawable(host.getDrawable(R.drawable.road_track));
            slider.setMax(29);slider.setProgress(seconds[i]-1);
            slider.setContentDescription(SignSettings.NAMES[i]+" display duration");
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar s,int progress,boolean user){
                    duration.setText((progress+1)+" s");
                    if(user)prefs.edit().putInt("signSeconds"+kind,progress+1).apply();
                }
                public void onStartTrackingTouch(SeekBar s){}
                public void onStopTrackingTouch(SeekBar s){}
            });
            timing.addView(slider,new LinearLayout.LayoutParams(0,dp(48),1));
            timing.addView(duration,dp(46),-2);
            body.addView(timing,-1,-2);
        }
    }
    private void display(LinearLayout body){
        android.content.SharedPreferences prefs=host.getSharedPreferences("settings",0);
        heading(body,"INTERFACE SIZE");
        int recommended=Math.min(host.scaleLimit(),host.defaultScale());
        int initial=Math.max(65,Math.min(host.scaleLimit(),prefs.getInt("uiScale",recommended)));
        TextView scale=text(initial+"%",16,INK);
        LinearLayout sizing=stack(false);
        sizing.addView(scale,dp(52),dp(50));
        SeekBar size=new SeekBar(host);
        size.setContentDescription("Interface size");
        size.setMax((host.scaleLimit()-65)/5);size.setProgress((initial-65)/5);
        size.setProgressDrawable(host.getDrawable(R.drawable.road_track));
        sizing.addView(size,new LinearLayout.LayoutParams(0,dp(50),1));
        TextView reset=text("Reset",14,ACTION_TEXT);reset.setGravity(Gravity.CENTER);
        reset.setOnClickListener(v->size.setProgress((recommended-65)/5));
        sizing.addView(reset,dp(62),dp(48));
        TextView apply=text("Apply",14,INK);apply.setGravity(Gravity.CENTER);
        apply.setBackground(shape(ACCENT,12));buttonLabel(apply,true);
        apply.setOnClickListener(v->{
            int percent=65+5*size.getProgress();
            if(percent==initial)return;
            prefs.edit().putInt("uiScale",percent).apply();
            dismiss();host.recreate();
        });
        sizing.addView(apply,dp(72),dp(48));
        body.addView(sizing,-1,-2);
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int progress,boolean user){
                int percent=65+5*progress;scale.setText(percent+"%");
                apply.setEnabled(percent!=initial);apply.setAlpha(percent==initial?.45f:1f);
            }
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
        apply.setAlpha(.45f);apply.setEnabled(false);
        heading(body,"AUTO-HIDE");
        Switch hide=new Switch(host);hide.setText("Auto-hide controls");styleSwitch(hide);
        hide.setTextSize(15);hide.setTextColor(INK);hide.setChecked(prefs.getBoolean("hudAutoHide",true));
        body.addView(hide,-1,dp(48));
        LinearLayout timing=stack(false);
        timing.addView(text("After last touch",14,MUTED),-2,-2);
        int seconds=Math.max(1,Math.min(60,prefs.getInt("hudSeconds",5)));
        TextView duration=text(seconds+" s",15,ACTION_TEXT);
        duration.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        SeekBar delay=new SeekBar(host);
        delay.setContentDescription("Auto-hide delay");
        delay.setMax(59);delay.setProgress(seconds-1);
        delay.setProgressDrawable(host.getDrawable(R.drawable.road_track));
        delay.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int progress,boolean user){
                duration.setText((progress+1)+" s");
                if(user)prefs.edit().putInt("hudSeconds",progress+1).apply();
            }
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
        timing.addView(delay,new LinearLayout.LayoutParams(0,dp(48),1));
        timing.addView(duration,dp(52),dp(48));
        timing.setVisibility(hide.isChecked()?View.VISIBLE:View.GONE);
        hide.setOnCheckedChangeListener((v,on)->{
            prefs.edit().putBoolean("hudAutoHide",on).apply();
            timing.setVisibility(on?View.VISIBLE:View.GONE);
        });
        body.addView(timing,-1,-2);
        heading(body,"VISIBLE CONTROLS");
        visibility(body,"RoadView name and logo","uiBrand");
        visibility(body,"Performance statistics","uiStats");
        visibility(body,"Camera and video controls","uiSources");
        visibility(body,"Performance controls","uiPerformance");
    }
    private void visibility(LinearLayout body,String name,String key){
        android.content.SharedPreferences prefs=host.getSharedPreferences("settings",0);
        Switch sw=new Switch(host);
        sw.setText(name);sw.setTextSize(15);sw.setTextColor(INK);sw.setMinHeight(dp(48));
        sw.setSwitchPadding(dp(12));styleSwitch(sw);
        sw.setChecked(prefs.getBoolean(key,true));
        sw.setOnCheckedChangeListener((v,on)->{
            prefs.edit().putBoolean(key,on).apply();
            host.applyHudPreferences();
        });
        body.addView(sw,-1,-2);
    }
    private void performance(LinearLayout body){
        heading(body,"DETECTION PROFILE");
        RadioGroup profiles=new RadioGroup(host);profiles.setOrientation(RadioGroup.VERTICAL);
        String[] names={"Balanced","Fast","Detail (small objects)"};
        for(int i=0;i<names.length;i++){
            RadioButton radio=radio(names[i]);radio.setId(View.generateViewId());
            profiles.addView(radio,-1,dp(48));
            radio.setChecked(host.performanceProfile()==i);
            final int index=i;
            radio.setOnCheckedChangeListener((v,on)->{if(on)host.setPerformanceProfile(index);});
        }
        body.addView(profiles,-1,-2);
        heading(body,"PROCESSING");
        RadioGroup processors=new RadioGroup(host);processors.setOrientation(RadioGroup.VERTICAL);
        RadioButton automatic=radio("Auto (GPU when available)"),cpu=radio("CPU");
        automatic.setId(View.generateViewId());cpu.setId(View.generateViewId());
        processors.addView(automatic,-1,dp(48));processors.addView(cpu,-1,dp(48));
        automatic.setChecked(host.automaticCompute());cpu.setChecked(!host.automaticCompute());
        automatic.setOnCheckedChangeListener((v,on)->{if(on)host.setAutomaticCompute(true);});
        cpu.setOnCheckedChangeListener((v,on)->{if(on)host.setAutomaticCompute(false);});
        body.addView(processors,-1,-2);
    }
    private RadioButton radio(String title){
        RadioButton r=new RadioButton(host);r.setText(title);r.setTextSize(15);r.setTextColor(INK);
        r.setButtonTintList(tint());return r;
    }
    private int mode(){return (bits&768)==256?1:(bits&768)==512?2:0;}
    private void publish(){
        host.getSharedPreferences("settings",0).edit().putInt("trafficExtras"+mode(),bits&OPTIONAL).apply();
        update.accept(bits);
    }
    private void decorate(TextView tab,boolean selected){
        tab.setSelected(selected);buttonLabel(tab,selected);tab.setBackground(shape(selected?ACCENT:0,10));
    }
    private void markDirection(int current){
        for(int i=0;i<directionTabs.length;i++)decorate(directionTabs[i],i==current);
    }
    private void selectDirection(int index){
        if(index==mode())return;
        int extra=host.getSharedPreferences("settings",0).getInt("trafficExtras"+index,index==0?OPTIONAL:0)&OPTIONAL;
        bits=(bits&~(768|OPTIONAL))|(index==0?768:index==1?256:512)|extra;
        syncing=true;
        unknown.setChecked((extra&1024)!=0);crossing.setChecked((extra&8192)!=0);
        still.setChecked((extra&16384)!=0);profile.setChecked((extra&32768)!=0);
        syncing=false;markDirection(index);publish();
    }
    private ColorStateList tint(){
        return new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{ACCENT,IDLE});
    }
    private void styleSwitch(Switch sw){
        sw.setThumbTintList(tint());
        sw.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},
            new int[]{0xffffb598,RULE}));
    }
    private Switch toggle(LinearLayout parent,String title,int bit,int color){
        int mask=1<<bit;LinearLayout row=stack(false);
        View dot=new View(host);dot.setBackground(shape(color,3));row.addView(dot,dp(9),dp(9));
        TextView name=text(title,15,INK);name.setPadding(dp(9),0,dp(8),0);name.setSingleLine(false);
        row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        Switch sw=new Switch(host);sw.setChecked((bits&mask)!=0);sw.setContentDescription(title);
        styleSwitch(sw);
        sw.setOnCheckedChangeListener((button,on)->{if(syncing)return;bits=on?bits|mask:bits&~mask;publish();});
        row.addView(sw,-2,dp(48));row.setOnClickListener(v->sw.toggle());parent.addView(row,-1,-2);return sw;
    }
    private void heading(LinearLayout body,String title){
        TextView label=text(title,11,ACTION_TEXT);label.setLetterSpacing(.08f);
        body.addView(label,-1,dp(34));
    }
    private int dp(int value){return Math.round(value*host.getResources().getDisplayMetrics().density);}
    private LinearLayout stack(boolean vertical){
        LinearLayout v=new LinearLayout(host);v.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    private TextView text(String s,int size,int color){
        TextView t=new TextView(host);t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);return t;
    }
    private GradientDrawable shape(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
}
