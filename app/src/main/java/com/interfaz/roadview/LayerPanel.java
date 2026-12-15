package com.interfaz.roadview;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import java.util.function.IntConsumer;

/** Sectioned settings; drawing options apply without restarting the camera. */
final class LayerPanel extends Dialog {
    private static final int CYAN=0xff20d9ff, MINT=0xff30efd5, GREEN=0xff58e59b,
        PURPLE=0xffce9aff, ORANGE=0xffffa500, LIGHT=0xffeef5fb, MUTED=0xffa4b8c6, BASE=0xff101b24;
    private static final int OPTIONAL=1024|8192|16384|32768;
    private final RoadView host;
    private final IntConsumer update;
    private final TextView[] directionTabs=new TextView[3],sectionTabs=new TextView[5];
    private final LinearLayout[] sections=new LinearLayout[5];
    private Switch unknown,crossing,still,profile;
    private ScrollView scroll;
    private int bits;
    private boolean syncing;

    LayerPanel(RoadView activity,int flags,IntConsumer cb){
        super(activity,android.R.style.Theme_Material_NoActionBar);
        host=activity;bits=flags;update=cb;
        Window window=getWindow();
        window.setBackgroundDrawable(new ColorDrawable(0x66000000));
        FrameLayout outer=new FrameLayout(host);
        outer.setOnClickListener(v->dismiss());
        LinearLayout sheet=stack(true);sheet.setClickable(true);
        sheet.setPadding(dp(18),dp(12),dp(18),dp(12));sheet.setBackground(shape(0xfa101b24,22));
        FrameLayout.LayoutParams panel=new FrameLayout.LayoutParams(
            Math.min(dp(720),host.getResources().getDisplayMetrics().widthPixels-dp(24)),
            Math.min(dp(540),host.getResources().getDisplayMetrics().heightPixels-dp(24)),Gravity.CENTER);
        outer.addView(sheet,panel);
        if(!host.usesSystemBars())outer.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        outer.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int w=Math.max(dp(160),Math.min(dp(720),r-l-v.getPaddingLeft()-v.getPaddingRight()-dp(24)));
            int h=Math.max(dp(160),Math.min(dp(540),b-t-v.getPaddingTop()-v.getPaddingBottom()-dp(24)));
            FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)sheet.getLayoutParams();
            if(p.width!=w || p.height!=h){p.width=w;p.height=h;sheet.setLayoutParams(p);}
        });
        LinearLayout header=stack(false),identity=stack(true);
        identity.addView(text("RoadView",19,LIGHT));
        identity.addView(text(host.versionLabel(),12,MUTED));
        header.addView(identity,new LinearLayout.LayoutParams(0,dp(52),1));
        TextView done=text("Done",15,MINT);done.setGravity(Gravity.CENTER);
        done.setBackground(shape(0x2030efd5,12));done.setOnClickListener(v->dismiss());
        header.addView(done,dp(76),dp(48));sheet.addView(header,-1,-2);
        LinearLayout navigation=stack(false);
        navigation.setBackground(shape(0xff071017,12));navigation.setPadding(dp(3),dp(3),dp(3),dp(3));
        String[] names={"Detections","Lanes","Calibration","Performance","Signs"};
        for(int i=0;i<names.length;i++){
            final int index=i;
            TextView tab=sectionTabs[i]=text(names[i],13,LIGHT);tab.setGravity(Gravity.CENTER);
            tab.setContentDescription(names[i]+" settings");
            tab.setOnClickListener(v->section(index));
            navigation.addView(tab,new LinearLayout.LayoutParams(0,dp(48),1));
        }
        sheet.addView(navigation,-1,-2);
        scroll=new ScrollView(host);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(true);
        LinearLayout body=stack(true);body.setGravity(Gravity.TOP);
        for(int i=0;i<sections.length;i++){
            sections[i]=stack(true);sections[i].setPadding(0,dp(8),0,dp(12));
            sections[i].setGravity(Gravity.TOP);body.addView(sections[i],-1,-2);
        }
        scroll.addView(body,new ScrollView.LayoutParams(-1,-2));
        sheet.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        detections(sections[0]);lanes(sections[1]);calibration(sections[2]);performance(sections[3]);signs(sections[4]);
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
    private void section(int current){
        for(int i=0;i<sections.length;i++){
            sections[i].setVisibility(i==current?View.VISIBLE:View.GONE);
            decorate(sectionTabs[i],i==current);
        }
        scroll.post(()->scroll.scrollTo(0,0));
    }
    private void detections(LinearLayout body){
        heading(body,"VEHICLE DIRECTION");
        LinearLayout options=stack(false);options.setBackground(shape(0xff071017,12));
        options.setPadding(dp(3),dp(3),dp(3),dp(3));
        String[] names={"All traffic","Same direction","Oncoming"};
        for(int i=0;i<3;i++){
            final int index=i;
            TextView tab=directionTabs[i]=text(names[i],14,LIGHT);tab.setGravity(Gravity.CENTER);
            tab.setOnClickListener(v->selectDirection(index));
            options.addView(tab,new LinearLayout.LayoutParams(0,dp(46),1));
        }
        body.addView(options,-1,-2);
        unknown=toggle(body,"Uncertain direction",10,MUTED);
        heading(body,"ROAD USERS");
        toggle(body,"Cars",0,CYAN);toggle(body,"Pedestrians",1,GREEN);
        toggle(body,"Two-wheelers",2,PURPLE);toggle(body,"Trucks",3,CYAN);toggle(body,"Buses",4,CYAN);
        toggle(body,"Lead vehicle",11,MINT);
        heading(body,"ROAD SURFACE");
        toggle(body,"Potholes",18,0xffffcf25);
        note(body,"Yellow warning triangles mark visible potholes. Cracks and worn asphalt are excluded; depth is not measured.");
        heading(body,"SIDE VIEWS");
        crossing=toggle(body,"Crossing",13,0xffffb75a);
        still=toggle(body,"Likely stationary",14,MUTED);
        profile=toggle(body,"Motion unclear",15,0xffb6cfee);
        heading(body,"BOX APPEARANCE");
        toggle(body,"Inner glow",6,CYAN);toggle(body,"Orange corners",7,ORANGE);
    }
    private void lanes(LinearLayout body){
        heading(body,"LANE DISPLAY");
        toggle(body,"Lane boundaries",5,MINT);toggle(body,"Adjacent lines",12,0xffb4e4ff);
        toggle(body,"Lane centering colors",16,GREEN);
        note(body,"Paint colors: red for solid markings and physical road edges; green for dashed markings; gray when uncertain. Blue shows adjacent boundaries.");
        heading(body,"LINE CROSSING");
        note(body,"The vertical panels pulse red on the crossed side: five smooth pulses per second for two seconds. This uses the calibrated camera reference crossing a tracked boundary; it does not measure tire position.");
        heading(body,"CENTERING COLORS");
        note(body,"This mode replaces the paint colors. Both sides are green at the lane center. A side gradually turns red as the camera approaches it. Gray means the boundary pair is uncertain.");
        note(body,"Set the reference point and horizon in the Calibration section.");
        heading(body,"LEAD VEHICLE PROXIMITY");
        note(body,"Side panels gradually turn from green to red as the lead vehicle occupies more image height. This visual estimate is not a calibrated distance or collision warning.");
    }
    private void calibration(LinearLayout body){
        heading(body,"CAMERA REFERENCE");
        note(body,"Move the reference point to set the horizontal center and horizon. Guide lines are visible only during calibration and disappear after saving.");
        TextView button=text("Calibrate center & horizon",16,MINT);
        button.setGravity(Gravity.CENTER);button.setBackground(shape(0x2030efd5,12));
        button.setOnClickListener(v->{dismiss();host.calibrateCamera();});
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(54));p.topMargin=dp(12);body.addView(button,p);
    }
    private void signs(LinearLayout body){
        heading(body,"SIGN DISPLAY");
        toggle(body,"Traffic signs",17,ORANGE);
        note(body,"Choose which detected signs are shown. End markers still clear restrictions when their icons are hidden. Times use video time during playback.");
        android.content.SharedPreferences prefs=host.getSharedPreferences("settings",0);
        int[] seconds=SignSettings.durations(prefs);
        for(int i=1;i<SignSettings.NAMES.length;i++){
            final int kind=i;
            Switch visible=new Switch(host);visible.setText(SignSettings.NAMES[i]);visible.setTextColor(LIGHT);
            visible.setTextSize(15);visible.setThumbTintList(tint());visible.setMinHeight(dp(48));
            visible.setChecked((SignSettings.mask(prefs)&(1<<i))!=0);
            visible.setOnCheckedChangeListener((v,on)->{
                int mask=SignSettings.mask(prefs);
                prefs.edit().putInt("signDisplayMask",on?mask|(1<<kind):mask&~(1<<kind)).apply();
            });
            body.addView(visible,-1,-2);
            if(seconds[i]==0){note(body,"Until an ending event or a replacement restriction.");continue;}
            String basis=(i==2 || i==3)?"Moving time without detection":(i==6 || i==10 || i==11 || i==12 || i==13)?"After confirmation":"After last detection";
            TextView duration=text(basis+": "+seconds[i]+" s",13,MUTED);body.addView(duration,-1,dp(30));
            SeekBar slider=new SeekBar(host);slider.setMax(29);slider.setProgress(seconds[i]-1);
            slider.setContentDescription(SignSettings.NAMES[i]+" display duration");
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar s,int progress,boolean user){
                    duration.setText(basis+": "+(progress+1)+" s");
                    if(user)prefs.edit().putInt("signSeconds"+kind,progress+1).apply();
                }
                public void onStartTrackingTouch(SeekBar s){}
                public void onStopTrackingTouch(SeekBar s){}
            });
            body.addView(slider,-1,dp(48));
        }
    }
    private void performance(LinearLayout body){
        heading(body,"DETECTION PROFILE");
        RadioGroup profiles=new RadioGroup(host);profiles.setOrientation(RadioGroup.VERTICAL);
        String[] names={"Balanced","Fast","Detail"};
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
        note(body,"Changes apply to the current camera or video. Fast favors speed; Detail favors smaller objects.");
        heading(body,"VERSION");note(body,host.versionLabel());
    }
    private RadioButton radio(String title){
        RadioButton r=new RadioButton(host);r.setText(title);r.setTextSize(15);r.setTextColor(LIGHT);
        r.setButtonTintList(tint());return r;
    }
    private int mode(){return (bits&768)==256?1:(bits&768)==512?2:0;}
    private void publish(){
        host.getSharedPreferences("settings",0).edit().putInt("trafficExtras"+mode(),bits&OPTIONAL).apply();
        update.accept(bits);
    }
    private void decorate(TextView tab,boolean selected){
        tab.setSelected(selected);tab.setTextColor(selected?BASE:LIGHT);tab.setBackground(shape(selected?MINT:0,10));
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
        return new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{MINT,0xff97a8b4});
    }
    private Switch toggle(LinearLayout parent,String title,int bit,int color){
        int mask=1<<bit;LinearLayout row=stack(false);
        View dot=new View(host);dot.setBackground(shape(color,3));row.addView(dot,dp(9),dp(9));
        TextView name=text(title,15,LIGHT);name.setPadding(dp(9),0,dp(8),0);name.setSingleLine(false);
        row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        Switch sw=new Switch(host);sw.setChecked((bits&mask)!=0);sw.setContentDescription(title);
        sw.setThumbTintList(tint());
        sw.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{0xff197467,0xff344650}));
        sw.setOnCheckedChangeListener((button,on)->{if(syncing)return;bits=on?bits|mask:bits&~mask;publish();});
        row.addView(sw,-2,dp(48));row.setOnClickListener(v->sw.toggle());parent.addView(row,-1,-2);return sw;
    }
    private void heading(LinearLayout body,String title){body.addView(text(title,11,MUTED),-1,dp(34));}
    private void note(LinearLayout body,String content){
        TextView v=text(content,13,MUTED);v.setSingleLine(false);v.setPadding(0,dp(8),0,dp(8));body.addView(v,-1,-2);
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
