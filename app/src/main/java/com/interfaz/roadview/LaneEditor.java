package com.interfaz.roadview;

import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;

// Annotations are stored against the decoded image, without UI or predictions.
final class LaneEditor extends LinearLayout {
    private static final int INK=0xff091117, PANEL=0xff192930, WHITE=0xffeff9ff;
    private static final int[] COLORS={0xff29efd1,0xffffb959};
    private final Bitmap frame;
    private final long ms;
    private final String source,group;
    private final Runnable close;
    private final Sheet sheet;
    private final TextView[] tabs=new TextView[2];
    private final TextView hint,save,negative,undo;
    private int active;
    private boolean saving=false;
    static final class Side {
        final ArrayList<PointF> points=new ArrayList<>();
        boolean absent;
        Side copy(){
            Side s=new Side();
            for(PointF p:points)s.points.add(new PointF(p.x,p.y));
            s.absent=absent;return s;
        }
        void sort(){points.sort((a,b)->Float.compare(b.y,a.y));}
        String state(){return absent?"absent":points.isEmpty()?"unknown":"visible";}
        String suffix(){return absent?"off":points.isEmpty()?"-":String.valueOf(points.size());}
        boolean valid(){
            if(points.isEmpty())return true;
            if(points.size()<3)return false;
            for(int i=1;i<points.size();++i)if(points.get(i-1).y-points.get(i).y<.002f)return false;
            return true;
        }
        JSONObject json() throws JSONException {
            JSONArray pts=new JSONArray();
            for(PointF p:points)pts.put(new JSONArray().put(p.x).put(p.y));
            return new JSONObject().put("state",state()).put("points",pts);
        }
    }
    private final Side[] sides={new Side(),new Side()};
    private final ArrayDeque<Side[]> history=new ArrayDeque<>();
    private void remember(){
        if(history.size()==80)history.removeFirst();
        history.addLast(new Side[]{sides[0].copy(),sides[1].copy()});
    }
    private int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private GradientDrawable bg(int fill){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(14));return d;
    }
    private TextView text(String name){
        TextView t=new TextView(getContext());t.setGravity(Gravity.CENTER);t.setSingleLine();
        t.setTextColor(WHITE);t.setTextSize(14);t.setText(name);
        t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;
    }
    private TextView button(LinearLayout row,String name,float weight,Runnable task){
        TextView t=text(name);t.setBackground(bg(PANEL));
        t.setOnClickListener(v->{if(!saving)task.run();});
        LayoutParams lp=new LayoutParams(0,dp(42),weight);lp.setMargins(dp(3),0,dp(3),0);
        row.addView(t,lp);return t;
    }
    private LinearLayout bar(){
        LinearLayout r=new LinearLayout(getContext());r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(7),dp(4),dp(7),dp(4));addView(r,-1,dp(52));return r;
    }
    LaneEditor(Context c,Bitmap image,long time,String kind,String id,Runnable onClose){
        super(c);frame=image;ms=time;source=kind;group=id;close=onClose;
        setOrientation(VERTICAL);setBackgroundColor(INK);setClickable(true);
        LinearLayout top=bar();
        button(top,"Cancel",1f,close);
        String stamp=kind.equals("video")?String.format(Locale.US,"%d:%02d.%03d",ms/60000,ms/1000%60,ms%1000):"Camera";
        TextView title=text("Mark lanes   /   "+stamp);
        top.addView(title,new LayoutParams(0,-1,3.8f));
        save=button(top,"Save",1f,this::save);
        sheet=new Sheet(c);
        addView(sheet,new LayoutParams(-1,0,1f));
        hint=text("");hint.setTextSize(12);hint.setTextColor(0xffb8cdd6);addView(hint,-1,dp(24));
        LinearLayout row=bar();
        tabs[0]=button(row,"Left",1.10f,()->select(0));
        tabs[1]=button(row,"Right",1.10f,()->select(1));
        negative=button(row,"No marking",1.38f,()->{
            remember();Side s=sides[active];s.points.clear();s.absent=!s.absent;refresh();
        });
        undo=button(row,"Undo",.85f,()->{
            if(history.isEmpty())return;
            Side[] prev=history.removeLast();sides[0]=prev[0];sides[1]=prev[1];refresh();
        });
        button(row,"Clear",.85f,()->{remember();sides[active]=new Side();refresh();});
        refresh();
    }
    boolean busy(){return saving;}
    void cancel(){if(!saving)close.run();}
    private void select(int k){active=k;refresh();}
    private void refresh(){
        for(int k=0;k<2;k++){
            tabs[k].setText((k==0?"Left  ":"Right  ")+sides[k].suffix());
            tabs[k].setBackground(bg(k==active?COLORS[k]:PANEL));
            tabs[k].setTextColor(k==active?INK:COLORS[k]);
        }
        boolean absent=sides[active].absent;
        negative.setBackground(bg(absent?COLORS[active]:PANEL));negative.setTextColor(absent?INK:WHITE);
        undo.setEnabled(!history.isEmpty());undo.setAlpha(history.isEmpty()?.4f:1);
        boolean any=false,valid=true;
        String msg=absent?"No visible paint on this side. Tap again to undo.":"Tap 3+ points along the painted line, near to far. Drag to adjust.";
        for(int i=0;i<2;i++){
            Side s=sides[i];any|=s.absent || !s.points.isEmpty();
            if(!s.valid()){
                valid=false;String label=i==0?"Left":"Right";
                msg=s.points.size()<3?label+(s.points.size()==1?" needs two more points.":" needs one more point.")+" Mark at different heights.":
                    label+" has points at the same height. Drag one or undo.";
            }
        }
        save.setEnabled(!saving && valid && any);save.setAlpha(save.isEnabled()?1f:.45f);
        save.setBackground(bg(COLORS[0]));save.setTextColor(INK);
        hint.setText(saving?"Saving to Download/RoadView...":msg);sheet.invalidate();
    }
    private final class Sheet extends View {
        private final RectF dst=new RectF();
        private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private final Path outline=new Path();
        private PointF selected;
        private float dx,dy;
        Sheet(Context c){super(c);setContentDescription("Lane marking canvas");}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            float f=Math.min((float)w/frame.getWidth(),(float)h/frame.getHeight());
            float hw=f*frame.getWidth()/2,hh=f*frame.getHeight()/2;
            dst.set(w/2f-hw,h/2f-hh,w/2f+hw,h/2f+hh);
        }
        float px(PointF p){return dst.left+p.x*dst.width();}
        float py(PointF p){return dst.top+p.y*dst.height();}
        @Override protected void onDraw(Canvas c){
            pen.setColor(Color.WHITE);pen.setStyle(Paint.Style.FILL);
            c.drawBitmap(frame,null,dst,pen);
            pen.setStrokeJoin(Paint.Join.ROUND);
            for(int k=0;k<2;k++){
                Side side=sides[k];outline.reset();boolean first=true;
                for(PointF p:side.points){
                    if(first)outline.moveTo(px(p),py(p));else outline.lineTo(px(p),py(p));first=false;
                }
                pen.setStyle(Paint.Style.STROKE);
                pen.setColor(0xba03131c);pen.setStrokeWidth(dp(4));c.drawPath(outline,pen);
                pen.setColor(COLORS[k]);pen.setStrokeWidth(dp(2));c.drawPath(outline,pen);
                pen.setStyle(Paint.Style.FILL);
                for(PointF p:side.points){
                    pen.setColor(INK);c.drawCircle(px(p),py(p),dp(6),pen);
                    pen.setColor(COLORS[k]);c.drawCircle(px(p),py(p),dp(4),pen);
                    pen.setColor(INK);c.drawCircle(px(p),py(p),dp(1.5f),pen);
                }
            }
            if(selected!=null){
                float x=px(selected),y=py(selected),rr=dp(42);
                float cx=x>getWidth()/2f?rr+dp(8):getWidth()-rr-dp(8),cy=rr+dp(8);
                outline.reset();outline.addCircle(cx,cy,rr,Path.Direction.CW);
                c.save();c.clipPath(outline);c.drawColor(INK);c.translate(cx,cy);c.scale(2.7f,2.7f);
                c.translate(-x,-y);pen.setColor(Color.WHITE);c.drawBitmap(frame,null,dst,pen);c.restore();
                pen.setStyle(Paint.Style.STROKE);pen.setColor(COLORS[active]);pen.setStrokeWidth(dp(2));
                c.drawCircle(cx,cy,rr,pen);c.drawCircle(cx,cy,dp(5),pen);
            }
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override public boolean onTouchEvent(MotionEvent e){
            if(saving)return true;
            float x=e.getX(),y=e.getY();Side s=sides[active];
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    if(!dst.contains(x,y))return false;
                    remember();selected=null;s.absent=false;
                    float best=dp(12);
                    for(PointF p:s.points){
                        float d=(float)Math.hypot(x-px(p),y-py(p));
                        if(d<best){selected=p;best=d;}
                    }
                    if(selected==null){
                        selected=new PointF((x-dst.left)/dst.width(),(y-dst.top)/dst.height());
                        s.points.add(selected);
                    }
                    dx=px(selected)-x;dy=py(selected)-y;s.sort();refresh();break;
                case MotionEvent.ACTION_MOVE:
                    if(selected==null)break;
                    selected.x=Math.max(0,Math.min(1,(x+dx-dst.left)/dst.width()));
                    selected.y=Math.max(0,Math.min(1,(y+dy-dst.top)/dst.height()));
                    s.sort();refresh();break;
                case MotionEvent.ACTION_UP:
                    selected=null;performClick();invalidate();break;
                case MotionEvent.ACTION_CANCEL:
                    if(selected!=null && !history.isEmpty()){
                        Side[] prev=history.removeLast();sides[0]=prev[0];sides[1]=prev[1];
                    }
                    selected=null;refresh();break;
                default:break;
            }
            return true;
        }
    }

    private void save(){
        final String json;
        try {
            json=new JSONObject().put("format","roadview-lanes-1").put("source",source)
                .put("group",group).put("time_ms",ms).put("width",frame.getWidth())
                .put("height",frame.getHeight()).put("coordinates","normalized_xy")
                .put("left",sides[0].json()).put("right",sides[1].json()).toString(2);
        } catch(JSONException bad){hint.setText("Check the points and try again.");return;}
        saving=true;refresh();
        Context app=getContext().getApplicationContext();
        new Thread(()->{
            try {
                LaneArchive.write(app,json,frame,source,ms);
                post(()->{
                    Toast.makeText(app,"Saved in Download/RoadView",Toast.LENGTH_SHORT).show();
                    saving=false;close.run();
                });
            } catch(Exception error){
                post(()->{saving=false;refresh();hint.setText("Save failed. Check free storage and try again.");});
            }
        },"RoadView export").start();
    }
}
