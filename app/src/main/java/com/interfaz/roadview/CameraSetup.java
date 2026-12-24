package com.interfaz.roadview;

import static com.interfaz.roadview.RoadPalette.*;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;

/** Exclusive owner of the setup preview until the user leaves this settings page. */
final class CameraSetup extends LinearLayout implements AutoCloseable {
    private static final int[] CHANNELS={5,0,1,2,3,7,4,6,8,9,10,11};
    private final RoadView host;
    private final boolean dvr;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final LinearLayout body;
    private final TextView assigned,viewport;
    private final LinkedHashMap<String,Input> inputs=new LinkedHashMap<>();
    private final List<Cc4Scanner.Result> results=new ArrayList<>();
    private Cc4Scanner dvrScan;
    private PhoneScanner phoneScan;
    private ViewportEditor editor;
    private String selected,testing;
    private boolean adjusting,loading,paused,closed,scanned,needsPermission;
    private boolean releasing=true;
    private int query;
    private AlertDialog choice;
    private LinearLayout rows;
    private TextView scan,summary,reset,export;
    private ProgressBar bar;

    private static final class Input {
        final String id,label;
        final int channel;
        String status;
        Bitmap frame;
        Input(String id,String label,int channel){this.id=id;this.label=label;this.channel=channel;}
    }

    CameraSetup(RoadView host){
        super(host);
        this.host=host;dvr=host.usesSystemBars();
        setOrientation(VERTICAL);
        LinearLayout tabs=line();
        tabs.setBackground(shape(WELL,12));
        tabs.setPadding(dp(3),dp(3),dp(3),dp(3));
        assigned=button("Assigned sources",v->switchTo(false,null));
        viewport=button("Viewport adjustment",v->switchTo(true,null));
        tabs.addView(assigned,weight());tabs.addView(viewport,weight());
        LayoutParams margins=new LayoutParams(-1,-2);margins.topMargin=dp(6);
        addView(tabs,margins);
        body=column();addView(body,new LayoutParams(-1,0,1));
        readAssignments();
        body.addView(text("Preparing cameras…",14,MUTED),-1,dp(60));
        host.beginCameraSetup(()->{
            releasing=false;
            if(!closed && !paused)resumePreview();
        });
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LayoutParams weight(){return new LayoutParams(0,-2,1);}
    private GradientDrawable shape(int color,int radius){
        GradientDrawable bg=new GradientDrawable();bg.setCornerRadius(dp(radius));bg.setColor(color);return bg;
    }
    private LinearLayout column(){LinearLayout box=new LinearLayout(host);box.setOrientation(VERTICAL);return box;}
    private LinearLayout line(){
        LinearLayout box=new LinearLayout(host);box.setGravity(Gravity.CENTER_VERTICAL);return box;
    }
    private TextView text(String value,int size,int color){
        TextView t=new TextView(host);t.setText(value);t.setTextSize(size);t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);return t;
    }
    private TextView button(String title,OnClickListener tap){
        TextView b=text(title,14,ACTION_TEXT);
        b.setGravity(Gravity.CENTER);b.setPadding(dp(10),dp(5),dp(10),dp(5));
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setMinHeight(dp(42));b.setOnClickListener(tap);return b;
    }
    private void style(TextView label,boolean active){
        label.setSelected(active);buttonLabel(label,active);
        label.setBackground(shape(active?ACCENT:0,10));
    }
    private EnumMap<Cc4Input,Integer> dvrRoles;
    private EnumMap<Cc4Input,String> phoneRoles;
    private int frontFormat;
    private void readAssignments(){
        if(dvr){
            dvrRoles=CameraAssignments.read(host);frontFormat=Cc4Input.frontFormat(host);
        }else phoneRoles=CameraAssignments.phone(host);
    }
    private boolean running(){return dvrScan!=null || phoneScan!=null;}
    private void stopEditor(){
        if(editor!=null){editor.close();editor=null;}
    }
    private void stopScan(){
        if(dvrScan!=null){dvrScan.close();dvrScan=null;}
        if(phoneScan!=null){phoneScan.close();phoneScan=null;}
        testing=null;
    }
    void pauseScan(){
        paused=true;query++;loading=false;
        ui.removeCallbacksAndMessages(null);stopScan();stopEditor();
        if(choice!=null){choice.dismiss();choice=null;}
        body.removeAllViews();
    }
    void resumePreview(){
        if(closed)return;
        if(releasing){paused=false;return;}
        if(!paused && body.getChildCount()>0 && !needsPermission && (loading || !inputs.isEmpty()))return;
        paused=false;
        if(host.permission() && inputs.isEmpty() && !dvr){enumerate(false);return;}
        if(dvr && inputs.isEmpty()){
            for(int channel:CHANNELS){
                String id=Integer.toString(channel);
                inputs.put(id,new Input(id,"DVR "+id,channel));
            }
        }
        render();
    }
    @Override public void close(){
        if(closed)return;
        closed=true;pauseScan();inputs.clear();results.clear();
        host.endCameraSetup();
    }

    private void enumerate(boolean probe){
        final int token=++query;
        loading=true;render();
        new Thread(()->{
            List<PhoneCameras.Entry> list=PhoneCameras.list(host.getApplicationContext());
            ui.post(()->{
                if(closed || paused || token!=query)return;
                inputs.clear();loading=false;
                for(PhoneCameras.Entry e:list)inputs.put(e.id,new Input(e.id,e.label,-1));
                if(probe && !inputs.isEmpty())startScan();
                else render();
            });
        },"RoadView camera list").start();
    }
    private void switchTo(boolean edit,String id){
        if(edit==adjusting && (id==null || id.equals(selected)))return;
        if(releasing || running() || loading)return;
        stopEditor();adjusting=edit;
        if(id!=null)selected=id;
        render();
    }
    private void render(){
        if(paused || closed)return;
        body.removeAllViews();
        style(assigned,!adjusting);style(viewport,adjusting);
        needsPermission=!host.permission();
        if(needsPermission){
            body.addView(button("Allow camera access",v->host.askCameraPermission()),-1,dp(64));
        }else if(loading){
            body.addView(text("Checking cameras…",14,MUTED),-1,dp(60));
        }else if(adjusting)showEditor();
        else showInputs();
    }
    private void showInputs(){
        if(dvr){
            TextView notice=text("Scan while parked. Other camera previews may pause.",13,MUTED);
            notice.setPadding(dp(4),dp(6),0,0);
            body.addView(notice,-1,-2);
        }
        LinearLayout toolbar=line();
        toolbar.setPadding(0,dp(6),0,dp(4));
        scan=button("Scan camera sources",v->{
            if(running()){stopScan();updateRows();return;}
            if(dvr)startScan();else enumerate(true);
        });
        style(scan,true);
        toolbar.addView(scan);
        summary=text("",13,MUTED);
        summary.setGravity(Gravity.CENTER);toolbar.addView(summary,weight());
        reset=button("Reset",v->resetAssignments());
        export=button("Export report",v->CameraReport.export(host,CameraReport.create(host,
                Cc4Input.frontFormat(host),results,CameraAssignments.read(host),host.frontHistory())));
        toolbar.addView(reset);if(dvr)toolbar.addView(export);
        body.addView(toolbar,-1,-2);
        bar=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(Math.max(1,inputs.size()));body.addView(bar,-1,dp(6));
        ScrollView scroll=new ScrollView(host);scroll.setScrollbarFadingEnabled(false);
        rows=column();scroll.addView(rows,-1,-2);
        body.addView(scroll,new LayoutParams(-1,0,1));updateRows();
    }
    private void startScan(){
        if(running() || !host.permission())return;
        scanned=true;results.clear();
        for(Input in:inputs.values()){in.frame=null;in.status=null;}
        if(dvr){
            dvrScan=new Cc4Scanner(host,new Cc4Scanner.Listener(){
                public void started(int channel){testing=Integer.toString(channel);updateRows();}
                public void done(Cc4Scanner.Result r){
                    results.add(r);received(Integer.toString(r.channel),r.preview,r.status);
                }
                public void finished(){stopScan();updateRows();}
            });
            render();dvrScan.start(CHANNELS);
        }else{
            phoneScan=new PhoneScanner(host,new ArrayList<>(inputs.keySet()),new PhoneScanner.Listener(){
                public void started(String id){testing=id;updateRows();}
                public void result(String id,Bitmap preview,String status){received(id,preview,status);}
                public void finished(){stopScan();updateRows();}
            });
            render();phoneScan.start();
        }
    }
    private void received(String id,Bitmap image,String status){
        Input input=inputs.get(id);
        input.frame=image;input.status=status;testing=null;updateRows();
    }
    private void updateRows(){
        if(closed || paused || adjusting)return;
        rows.removeAllViews();
        boolean busy=running();
        viewport.setEnabled(!busy);viewport.setAlpha(busy?.5f:1f);
        reset.setVisibility(busy?GONE:VISIBLE);export.setVisibility(busy?GONE:VISIBLE);
        scan.setText(busy?"Stop scan":"Scan camera sources");
        bar.setVisibility(busy?VISIBLE:GONE);
        int found=0,checked=0;
        for(Input input:inputs.values()){
            if(input.frame!=null)found++;
            if(input.status!=null)checked++;
            addInput(input,busy);
        }
        bar.setProgress(checked);
        summary.setText(busy?checked+" / "+inputs.size():scanned?found+" found":"");
        if(inputs.isEmpty())rows.addView(text("No cameras available. Connect a camera and scan again.",14,MUTED));
        if(dvr){
            TextView detail=text("Reports stay in Downloads/RoadView.",13,MUTED);
            detail.setPadding(dp(6),dp(10),dp(6),dp(12));rows.addView(detail);
            if(!host.frontHistory().isEmpty())rows.addView(text(host.frontHistory(),13,MUTED));
        }
    }
    private boolean assignedTo(Input in,Cc4Input role){
        if(dvr)return dvrRoles.getOrDefault(role,role.channel)==in.channel;
        return in.id.equals(phoneRoles.get(role));
    }
    private Cc4Input firstRole(Input in){
        for(Cc4Input role:CameraAssignments.ROLES)if(assignedTo(in,role))return role;
        return null;
    }
    private String roleNames(Input in){
        List<String> all=new ArrayList<>();
        for(Cc4Input role:CameraAssignments.ROLES)if(assignedTo(in,role))all.add(role.label);
        return String.join(", ",all);
    }
    private void addInput(Input in,boolean busy){
        LinearLayout card=line();card.setPadding(dp(8),dp(7),dp(8),dp(7));
        card.setBackground(shape(WELL,12));
        int width=Math.min(dp(156),Math.max(dp(82),getResources().getDisplayMetrics().widthPixels/8));
        int height=width*9/16;
        if(in.frame!=null){
            ImageView image=new ImageView(host);image.setBackgroundColor(0xff191817);
            image.setImageBitmap(in.frame);image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setContentDescription("Adjust "+in.label);
            if(!busy)image.setOnClickListener(v->switchTo(true,in.id));
            card.addView(image,width,height);
        }else{
            TextView empty=text(in.id.equals(testing)?"Testing…":in.status==null?"Preview":in.status,12,MUTED);
            empty.setBackground(shape(SHEET,8));empty.setGravity(Gravity.CENTER);card.addView(empty,width,height);
        }
        LinearLayout meta=column();
        meta.setPadding(dp(10),0,dp(4),0);
        TextView name=text(in.label,15,INK);name.setTypeface(Typeface.DEFAULT_BOLD);
        meta.addView(name);
        if(in.frame!=null)meta.addView(text(in.status,12,MUTED));
        if(dvr && in.channel==0 && frontFormat==2)
            meta.addView(text("Suggested for ADAS front",12,ACTION_TEXT));
        card.addView(meta,weight());
        String names=roleNames(in);
        TextView role=button("Assign to  ▾"+(names.isEmpty()?"":"\n"+names),v->assign(in));
        role.setContentDescription("Assign "+in.label+(names.isEmpty()?"":" · "+names));
        role.setBackground(shape(SHEET,9));role.setEnabled(!busy);role.setAlpha(busy?.5f:1f);
        card.addView(role,new LayoutParams(0,-2,1.08f));
        LayoutParams p=new LayoutParams(-1,-2);p.topMargin=dp(6);rows.addView(card,p);
    }
    private void assign(Input in){
        Cc4Input[] roles=CameraAssignments.ROLES;
        String[] names=new String[roles.length];
        boolean[] checked=new boolean[roles.length];
        for(int i=0;i<roles.length;i++){
            Cc4Input role=roles[i];
            checked[i]=assignedTo(in,role);
            names[i]=role.label;
            if(dvr && in.channel==role.channel)names[i]+="  ·  Original";
        }
        choice=new AlertDialog.Builder(host)
                .setTitle("Assign "+in.label+" to")
                .setMultiChoiceItems(names,checked,(dialog,i,on)->checked[i]=on)
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Save",(dialog,ok)->{
                    EnumMap<Cc4Input,Integer> target=CameraAssignments.read(host);
                    EnumMap<Cc4Input,String> phone=CameraAssignments.phone(host);
                    for(int i=0;i<roles.length;i++){
                        Cc4Input role=roles[i];
                        if(dvr){
                            if(checked[i] && in.channel!=role.channel)target.put(role,in.channel);
                            else if(assignedTo(in,role) || checked[i])target.remove(role);
                        }else if(checked[i])phone.put(role,in.id);
                        else if(assignedTo(in,role))phone.remove(role);
                    }
                    if(dvr)CameraAssignments.save(host,target);
                    else CameraAssignments.savePhone(host,phone);
                    readAssignments();updateRows();
                }).show();
        // Removing a CC4 override restores the original channel for that position.
        if(dvr){
            for(int i=0;i<roles.length;i++){
                if(in.channel==roles[i].channel && checked[i]){
                    final int pos=i;
                    choice.getListView().setOnItemClickListener((parent,v,index,id)->{
                        if(index==pos)choice.getListView().setItemChecked(pos,true);
                        checked[index]=choice.getListView().isItemChecked(index);
                    });
                }
            }
        }
    }
    private void resetAssignments(){
        choice=new AlertDialog.Builder(host).setTitle("Restore original camera assignments?")
                .setNegativeButton("Cancel",null).setPositiveButton("Reset",(dialog,ok)->{
                    if(dvr)CameraAssignments.save(host,new EnumMap<>(Cc4Input.class));
                    else CameraAssignments.savePhone(host,new EnumMap<>(Cc4Input.class));
                    readAssignments();updateRows();
                }).show();
    }
    private void showEditor(){
        List<Input> options=new ArrayList<>();
        for(Input in:inputs.values())if(in.frame!=null || in.status==null)options.add(in);
        if(options.isEmpty()){
            body.addView(button("No preview available  ·  Scan again",v->switchTo(false,null)),-1,dp(56));
            return;
        }
        String preferred=selected!=null?selected:dvr?Integer.toString(new CameraAssignments(host).resolve(host.setupPosition())):
                PhoneCameras.selected(host);
        Input current=inputs.get(preferred);
        Input in=options.contains(current)?current:options.get(0);
        selected=in.id;
        String[] labels=new String[options.size()];
        for(int i=0;i<options.size();i++){
            Input candidate=options.get(i);
            String roles=roleNames(candidate);
            labels[i]=candidate.label+(roles.isEmpty()?"":"   ·   "+roles);
        }
        LinearLayout row=line();row.setPadding(0,dp(4),0,dp(4));
        TextView pick=button(labels[options.indexOf(in)]+"  ▾",v->{
            choice=new AlertDialog.Builder(host).setTitle("Camera source")
                    .setSingleChoiceItems(labels,options.indexOf(in),(dialog,i)->{
                        dialog.dismiss();switchTo(true,options.get(i).id);
                    }).setNegativeButton("Cancel",null).show();
        });
        pick.setContentDescription("Select viewport source");pick.setBackground(shape(WELL,10));pick.setTextColor(INK);
        pick.setSingleLine(true);pick.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(pick,weight());
        Cc4Input role=dvr && assignedTo(in,host.setupPosition())?host.setupPosition():firstRole(in);
        if(!dvr || role!=null)row.addView(button("Use camera",v->{
            if(editor!=null && editor.dirty())editor.save();
            host.useCamera(in.id,role);
        }));
        body.addView(row,-1,-2);
        // Allow the previous source to release its capture session before switching.
        ui.postDelayed(()->{
            if(closed || paused || !adjusting || !in.id.equals(selected) || editor!=null || !host.permission())return;
            editor=new ViewportEditor(host,dvr?null:in.id,in.channel);
            body.addView(editor,new LayoutParams(-1,0,1));
        },250);
    }
}
