package com.interfaz.roadview;

import static com.interfaz.roadview.RoadPalette.*;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** A single foreground test preview. All thumbnails die with the dialog. */
final class CameraSetup extends Dialog implements Cc4Scanner.Listener {
    private static final int[] COMMON={5,0,1,2,3,7};
    private static final int[] ALL={5,0,1,2,3,7,4,6,8,9,10,11};
    private final Activity host;
    private final CameraAssignments wiring;
    private final EnumMap<Cc4Input,Integer> saved;
    private final Map<Integer,Cc4Scanner.Result> results=new LinkedHashMap<>();
    private final String previous;
    private final LinearLayout cards,roles;
    private final ScrollView gallery;
    private final TextView test,extended,save,exit,progress,hint,export;
    private final ProgressBar bar;
    private Dialog detail;
    private Cc4Scanner scan;
    private int current=-1,total,completed;

    CameraSetup(Activity activity,String last){
        super(activity,R.style.RoadTheme);
        host=activity;
        previous=last==null?"":last;
        wiring=new CameraAssignments(host);
        saved=new EnumMap<>(wiring.overrides);
        Cc4Layout.showSystemBars(getWindow());
        LinearLayout shell=column();
        shell.setPadding(dp(16),dp(8),dp(16),dp(10));
        shell.setBackgroundColor(SHEET);
        LinearLayout head=row();
        head.addView(text("Camera setup",21,INK,true),weight(1));
        export=button("Export report",false,v->exportReport());
        exit=button("Close",false,v->dismiss());
        save=button("Save",true,v->{
            CameraAssignments.save(host,wiring.overrides);
            saved.clear();saved.putAll(wiring.overrides);
            refresh();
            Toast.makeText(host,"Saved in RoadView",Toast.LENGTH_SHORT).show();
        });
        head.addView(export);head.addView(exit);head.addView(save);shell.addView(head);
        LinearLayout content=row();
        content.setGravity(Gravity.TOP);
        LinearLayout left=column(),right=column();
        left.setPadding(0,0,dp(14),0);
        content.addView(left,new LinearLayout.LayoutParams(0,-1,1.9f));
        content.addView(right,new LinearLayout.LayoutParams(0,-1,1));
        shell.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout run=row();
        test=button("Test 6",true,v->{if(scan!=null)pauseScan();else start(COMMON);});
        extended=button("All 12",false,v->start(ALL));
        run.addView(test);run.addView(extended);
        progress=text("",13,MUTED,true);progress.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        run.addView(progress,weight(1));left.addView(run);
        bar=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
        left.addView(bar,-1,dp(8));
        hint=text("",13,MUTED,false);
        hint.setPadding(dp(4),dp(4),0,dp(8));left.addView(hint);
        gallery=new ScrollView(host);cards=column();gallery.addView(cards);
        left.addView(gallery,new LinearLayout.LayoutParams(-1,0,1));

        ScrollView scroll=new ScrollView(host);
        right.addView(scroll,-1,-1);
        LinearLayout panel=column();scroll.addView(panel);
        LinearLayout positions=row();
        positions.addView(text("Positions",16,INK,true),weight(1));
        positions.addView(button("Reset",false,v->{wiring.overrides.clear();refresh();}));
        panel.addView(positions);
        roles=column();panel.addView(roles);
        TextView note=text("Tap a position to choose its input. Two positions can share one camera.",13,MUTED,false);
        note.setPadding(dp(5),dp(9),dp(5),dp(12));panel.addView(note);
        if(!previous.isEmpty()){
            panel.addView(text("Front preview history",14,INK,true));
            panel.addView(text(last,12,MUTED,false));
        }
        panel.addView(text("Reports stay in Downloads/RoadView. No images are exported.",12,MUTED,false));
        setContentView(Cc4Layout.wrap(shell));
        refresh();
    }
    private int dp(int value){return Math.round(value*host.getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout box=new LinearLayout(host);box.setOrientation(LinearLayout.VERTICAL);return box;}
    private LinearLayout row(){LinearLayout box=new LinearLayout(host);box.setGravity(Gravity.CENTER_VERTICAL);return box;}
    private LinearLayout.LayoutParams weight(float w){return new LinearLayout.LayoutParams(0,-2,w);}
    private GradientDrawable fill(int color){
        GradientDrawable bg=new GradientDrawable();bg.setCornerRadius(dp(12));bg.setColor(color);return bg;
    }
    private TextView text(String value,int size,int color,boolean bold){
        TextView t=new TextView(host);t.setText(value);t.setTextColor(color);t.setTextSize(size);
        t.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        t.setGravity(Gravity.CENTER_VERTICAL);return t;
    }
    private TextView button(String title,boolean primary,View.OnClickListener action){
        TextView t=text(title,14,INK,true);
        t.setBackground(fill(primary?ACCENT:WELL));buttonLabel(t,primary);
        t.setGravity(Gravity.CENTER);t.setPadding(dp(14),dp(8),dp(14),dp(8));t.setMinHeight(dp(44));
        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(-2,-2);size.setMargins(dp(3),dp(4),dp(3),dp(4));
        t.setLayoutParams(size);t.setOnClickListener(action);return t;
    }
    private void exportReport(){
        CameraReport.export(host,CameraReport.create(host,wiring.front,new ArrayList<>(results.values()),saved,previous));
    }
    private void start(int... requested){
        if(scan!=null)return;
        total=requested.length;completed=0;
        if(total>1){results.clear();gallery.scrollTo(0,0);}
        else results.remove(requested[0]);
        scan=new Cc4Scanner(host,this);
        scan.start(requested);
        refresh();
    }
    @Override public void started(int channel){current=channel;refresh();}
    @Override public void done(Cc4Scanner.Result result){
        results.put(result.channel,result);completed++;current=-1;refresh();
    }
    @Override public void finished(){pauseScan();}
    void pauseScan(){
        if(scan==null)return;
        scan.close();scan=null;current=-1;refresh();
    }
    @Override public void dismiss(){
        if(detail!=null)detail.dismiss();
        pauseScan();
        super.dismiss();
    }
    private void refresh(){
        boolean running=scan!=null,dirty=!saved.equals(wiring.overrides);
        test.setText(running?"Stop test":"Test 6");
        extended.setVisibility(running?View.GONE:View.VISIBLE);
        save.setVisibility(dirty?View.VISIBLE:View.GONE);
        save.setEnabled(!running);save.setAlpha(running?.45f:1f);
        exit.setText(dirty?"Cancel":"Close");
        export.setEnabled(!running && !dirty);
        export.setAlpha(export.isEnabled()?1f:.45f);
        bar.setMax(Math.max(1,total));bar.setProgress(completed);
        int live=0;
        for(Cc4Scanner.Result r:results.values())if(r.live())live++;
        progress.setText(running?(current<0?"Testing":"DVR "+current)+"   "+completed+" / "+total:
                results.isEmpty()?"":live+" live  /  "+results.size()+" tested");
        hint.setText(running?"Checking one input at a time…":dirty?"Save to apply your choices before export.":
                results.isEmpty()?"Test while parked. Other camera previews may pause.":"Tap an image to inspect or assign it.");
        cards.removeAllViews();
        LinearLayout group=null;
        for(int i=0;i<ALL.length;i++){
            int id=ALL[i];
            if(i%3==0){group=row();cards.addView(group);}
            Cc4Scanner.Result r=results.get(id);
            LinearLayout tile=column();
            tile.setBackground(fill(current==id?PEACH:WELL));
            tile.setPadding(dp(5),dp(5),dp(5),dp(7));
            int width=host.getResources().getDisplayMetrics().widthPixels;
            int h=Math.max(dp(76),Math.min(dp(140),Math.round(width*.105f)));
            if(r!=null && r.preview!=null){
                ImageView image=new ImageView(host);image.setImageBitmap(r.preview);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                tile.addView(image,-1,h);
            }else{
                TextView state=text(current==id?"Testing…":r==null?"Tap to test":r.status,13,MUTED,true);
                state.setGravity(Gravity.CENTER);state.setBackground(fill(SHEET));
                tile.addView(state,-1,h);
            }
            LinearLayout footer=row();
            footer.setPadding(dp(6),dp(5),dp(6),0);
            footer.addView(text("DVR "+id,14,INK,true),weight(1));
            if(r!=null && r.preview!=null)footer.addView(text(r.status,12,r.live()?0xff17754a:MUTED,true));
            tile.addView(footer);
            tile.setContentDescription("DVR "+id+" "+(r==null?"test":r.status));
            if(!running)tile.setOnClickListener(v->{if(r==null)start(id);else inspect(r);});
            LinearLayout.LayoutParams size=weight(1);size.setMargins(dp(3),dp(3),dp(3),dp(3));
            group.addView(tile,size);
        }
        roles.removeAllViews();
        for(Cc4Input role:CameraAssignments.ROLES){
            int id=wiring.resolve(role);
            boolean manual=wiring.overrides.containsKey(role);
            LinearLayout line=row();
            line.setMinimumHeight(dp(51));line.setPadding(dp(12),dp(7),dp(12),dp(7));
            line.setBackground(fill(manual?PEACH:WELL));
            line.addView(text(role.label,14,INK,true),weight(1));
            LinearLayout value=column();
            value.addView(text("DVR "+id,14,manual?ACTION_TEXT:INK,true));
            value.addView(text(manual?"Manual":"Original",11,MUTED,false));
            line.addView(value);
            line.setContentDescription("Assign "+role.label);
            if(!running)line.setOnClickListener(v->choose(role));
            LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(-1,-2);size.setMargins(0,dp(3),0,dp(3));
            roles.addView(line,size);
        }
        Cc4Scanner.Result front=results.get(wiring.resolve(Cc4Input.FRONT));
        if(!running && front!=null && !front.live()){
            int other=front.channel==5?0:5;
            Cc4Scanner.Result alt=results.get(other);
            if(alt!=null && alt.live())roles.addView(button("Check DVR "+other+" for ADAS front",false,v->inspect(alt)));
        }
    }

    private LinearLayout sheet(String title){
        Dialog d=new Dialog(host,R.style.RoadTheme);detail=d;
        Cc4Layout.showSystemBars(d.getWindow());
        d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x77000000));
        LinearLayout body=column();body.setPadding(dp(16),dp(12),dp(16),dp(16));
        LinearLayout heading=row();heading.addView(text(title,18,INK,true),weight(1));
        heading.addView(button("Back",false,v->d.dismiss()));body.addView(heading);
        ScrollView scroll=new ScrollView(host);scroll.setBackground(fill(SHEET));scroll.addView(body);
        FrameLayout root=new FrameLayout(host);
        root.addView(scroll,new FrameLayout.LayoutParams(Math.min(dp(560),Math.max(dp(240),getWindow().getDecorView().getWidth()-dp(20))),-2,Gravity.CENTER));
        d.setContentView(Cc4Layout.wrap(root));d.show();
        d.getWindow().setLayout(-1,-1);
        return body;
    }
    private void assign(Cc4Input role,int id){
        if(id<0)wiring.overrides.remove(role);else wiring.overrides.put(role,id);
        detail.dismiss();refresh();
    }
    private void inspect(Cc4Scanner.Result result){
        int id=result.channel;
        LinearLayout body=sheet("DVR "+id+"  ·  "+result.status);
        if(result.preview!=null){
            ImageView image=new ImageView(host);image.setImageBitmap(result.preview);
            body.addView(image,-1,dp(172));
        }
        LinearLayout actions=row();
        actions.addView(text(result.fresh+" distinct frames  ·  "+result.elapsedMs+" ms",13,MUTED,false),weight(1));
        actions.addView(button("Test again",false,v->{detail.dismiss();start(id);}));
        body.addView(actions);
        if(!result.live())return;
        body.addView(text("Assign DVR "+id+" to",15,INK,true));
        LinearLayout pair=null;
        for(int i=0;i<CameraAssignments.ROLES.length;i++){
            if(i%2==0){pair=row();body.addView(pair);}
            Cc4Input role=CameraAssignments.ROLES[i];
            pair.addView(button(role.label,wiring.resolve(role)==id,v->assign(role,id)),cell());
        }
    }
    private LinearLayout.LayoutParams cell(){
        LinearLayout.LayoutParams p=weight(1);p.setMargins(dp(3),dp(3),dp(3),dp(3));return p;
    }
    private void choose(Cc4Input role){
        LinearLayout body=sheet(role.label);
        int suggested=role.suggestedChannel(wiring.front,wiring.reverse);
        TextView recommended=button("Original  ·  DVR "+role.channel,!wiring.overrides.containsKey(role),v->assign(role,-1));
        body.addView(recommended,-1,dp(48));
        if(suggested>=0 && suggested!=role.channel){
            Cc4Scanner.Result candidate=results.get(suggested);
            if(candidate==null || candidate.live())
                body.addView(button("Suggested  ·  DVR "+suggested,false,v->assign(role,suggested)),-1,dp(48));
        }
        TextView caption=text("Manual input",14,MUTED,true);
        caption.setPadding(dp(4),dp(12),0,dp(6));body.addView(caption);
        LinearLayout group=null;
        for(int i=0;i<12;i++){
            if(i%3==0){group=row();body.addView(group);}
            int id=i;
            Cc4Scanner.Result result=results.get(id);
            String status=result==null?"":result.live()?"  ·  Live":"  ·  Check";
            group.addView(button("DVR "+i+status,wiring.overrides.getOrDefault(role,-1)==id,v->assign(role,id)),cell());
        }
    }
}
