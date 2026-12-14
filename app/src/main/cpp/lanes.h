#pragma once
#include "curb.h"
#include "lane_display.h"
#include "lane_departure.h"
#include "lane_contact.h"
#define RV_MULTILANE 1

namespace rv {
class Lanes {
    LaneHistory side[2];
#ifdef ROADVIEW_LANE_QA
    int reasons[2]={},fresh[2]={};
#endif
    PaintPaths paths;
    LaneDeparture departure;
    float previousReference=-1,previousHorizon=-1;
    cv::Mat previous;
    struct Meaning {LaneCurve::Style value=LaneCurve::Unknown,pending=LaneCurve::Unknown;
        float confidence=0,edgeConfidence=0;bool edge=false;float offset=0;
        int64_t seen=-1,lastDash=-1,lastEdge=-1,interiorSince=-1;};
    Meaning meaning[2];
    int64_t tipSeen[2]={-1,-1},baseSeen[2]={-1,-1};
    bool advanced[2]={false,false},followable[2]={false,false};
    static bool samePatch(const cv::Mat& a,const cv::Mat& b,Point p,Point q){
        int x=cvRound(p.x),y=cvRound(p.y),u=cvRound(q.x),v=cvRound(q.y);
        if(x<4 || y<4 || u<4 || v<4 || x+4>=a.cols || y+4>=a.rows ||
           u+4>=b.cols || v+4>=b.rows)return false;
        double sa=0,sb=0,aa=0,bb=0,ab=0,n=0;
        for(int dy=-4;dy<=4;dy++)for(int dx=-4;dx<=4;dx++){
            float av=a.at<uchar>(y+dy,x+dx),bv=b.at<uchar>(v+dy,u+dx);
            sa+=av;sb+=bv;aa+=av*av;bb+=bv*bv;ab+=av*bv;n++;
        }
        double va=aa-sa*sa/n,vb=bb-sb*sb/n,cov=ab-sa*sb/n;
        return va>n*9 && vb>n*9 && cov>.72*std::sqrt(va*vb);
    }
    // Keep geometry tied to measured image motion during a short dash gap.
    // Forward/backward optical flow rejects cuts, occlusions and stale paths.
    void advance(const cv::Mat& gray,int64_t time,const vector<Track>& tracks){
        advanced[0]=advanced[1]=false;
        if(previous.empty() || previous.size()!=gray.size())return;
        cv::Mat aFrame,bFrame,diff,tinyA,tinyB;
        cv::resize(previous,aFrame,{320,180},0,0,cv::INTER_AREA);
        cv::resize(gray,bFrame,{320,180},0,0,cv::INTER_AREA);
        cv::resize(aFrame,tinyA,{80,45});cv::resize(bFrame,tinyB,{80,45});
        cv::absdiff(tinyA,tinyB,diff);
        if(cv::mean(diff)[0]>34){for(auto& x:side)x={};for(auto& m:meaning)m={};return;}
        float sx=320.f/gray.cols,sy=180.f/gray.rows;
        vector<Point> points;vector<int> owner;int totals[2]={};
        for(int k=0;k<2;k++){
            auto& o=side[k];auto& p=o.line;
            if(!followable[k] || o.hits<2 || time<o.seen || time-o.seen>900)continue;
            cv::Mat mask=cv::Mat::zeros(aFrame.size(),CV_8U);
            vector<cv::Point> line;
            for(float y=p.top;y<=p.bottom;y+=4)line.emplace_back(cvRound(p.at(y)*sx),cvRound(y*sy));
            if(line.size()<2)continue;
            cv::polylines(mask,line,false,255,20);
            for(const auto& track:tracks)if(track.visible){
                auto r=track.box;cv::rectangle(mask,Rect(r.x*sx,r.y*sy,r.width*sx,r.height*sy)&Rect(0,0,320,180),0,cv::FILLED);
            }
            vector<Point> found;
            cv::goodFeaturesToTrack(aFrame,found,40,.02,4,mask);
            totals[k]=int(found.size());
            for(auto p:found){points.push_back(p);owner.push_back(k);}
        }
        if(points.size()<4)return;
        vector<Point> moved,back;vector<uchar> ok,ok2;vector<float> err,err2;
        // Build each pyramid once for both sides, at quarter of the pixel count.
        cv::calcOpticalFlowPyrLK(aFrame,bFrame,points,moved,ok,err,{15,15},2);
        cv::calcOpticalFlowPyrLK(bFrame,aFrame,moved,back,ok2,err2,{15,15},2);
        for(int k=0;k<2;k++){
            vector<float> dx,dy,rows;
            for(size_t i=0;i<points.size();i++)if(owner[i]==k && ok[i] && ok2[i] && err[i]<24 &&
                length(points[i]-back[i])<.75f && length(points[i]-moved[i])<13 &&
                samePatch(aFrame,bFrame,points[i],moved[i])){
                dx.push_back((moved[i].x-points[i].x)/sx);dy.push_back((moved[i].y-points[i].y)/sy);
                rows.push_back(points[i].y/sy);
            }
            if(dx.size()<4 || dx.size()<totals[k]*.45f)continue;
            auto mx=dx,my=dy;float x=median(mx),y=median(my);
            auto sortedRows=rows;float center=median(sortedRows);
            float low=*std::min_element(rows.begin(),rows.end()),high=*std::max_element(rows.begin(),rows.end());
            float xSlope=0,ySlope=0;
            // Road motion changes with depth. A single near-field translation
            // displaced far tips during dash gaps, especially while turning.
            // Fit only the motion observed in this frame, with robust pairwise
            // slopes and no extrapolation beyond the tracked feature depths.
            if(rows.size()>=6 && high-low>.14f*gray.rows){
                vector<float> xs,ys;
                for(size_t a=0;a<rows.size();a++)for(size_t b=a+1;b<rows.size();b++){
                    float distance=rows[b]-rows[a];if(std::abs(distance)<.07f*gray.rows)continue;
                    xs.push_back((dx[b]-dx[a])/distance);ys.push_back((dy[b]-dy[a])/distance);
                }
                if(xs.size()>=6){xSlope=std::clamp(median(xs),-.15f,.15f);ySlope=std::clamp(median(ys),-.15f,.15f);}
                for(size_t i=0;i<rows.size();i++){mx[i]=dx[i]-xSlope*(rows[i]-center);my[i]=dy[i]-ySlope*(rows[i]-center);}
                x=median(mx);y=median(my);
            }
            auto moveX=[&](float row){return x+xSlope*(std::clamp(row,low,high)-center);};
            auto moveY=[&](float row){return y+ySlope*(std::clamp(row,low,high)-center);};
            int consistent=0;for(size_t i=0;i<dx.size();i++)consistent+=std::abs(dx[i]-moveX(rows[i]))<4 && std::abs(dy[i]-moveY(rows[i]))<4;
            if(consistent<int(dx.size()*.65f))continue;
            auto& p=side[k].line;
            float baseX=moveX(p.bottom),baseY=moveY(p.bottom);
            for(auto& q:p.knots){q.x+=moveX(q.y);q.y+=moveY(q.y);}
            for(auto& q:p.strokes){q.first+=moveY(q.first);q.second+=moveY(q.second);}
            p.top=std::clamp(p.top+moveY(p.top),0.f,float(gray.rows-2));
            p.bottom=std::clamp(p.bottom+baseY,p.top+1,float(gray.rows-1));
            p.offset+=(k?1:-1)*baseX/gray.cols-p.slope*baseY/gray.rows;
            advanced[k]=true;
        }
    }
    static bool roadside(const LaneCurve& p,const cv::Mat& rgba,int w,int h,int sign,const vector<Track>& tracks={}){
        int evidence=0,rows=0,light=0,dark=0,shoulder=0;
        for(float y=std::min(p.bottom,.94f*h);y>std::max(p.top,.65f*h);y-=.025f*h){
            float x=p.at(y);
            // Probe across a narrow shoulder in perspective. A constant fraction
            // of image width misses the grass beyond nearby gravel, yet probes
            // too far beyond distant paint. Adjacent measured lines veto an edge.
            float step=std::max(w*(.014f+.05f*(y/h-.6f)),std::abs(x-.5f*w)*.16f);
            int green=0,checked=0,insideGreen=0;
            auto row=rgba.ptr<cv::Vec4b>(int(y*rgba.rows/h));
            for(int j=1;j<=4;j++){
                int outside=cvRound((x+sign*step*j)*rgba.cols/w);
                if(outside<0 || outside>=rgba.cols || occluded(outside*float(w)/rgba.cols,int(y),tracks))continue;
                auto c=row[outside];checked++;
                // Grass can be yellow/olive in sunlight or a filmed display.
                // Require chromatic vegetation across several ground samples,
                // rather than only pure green pixels.
                green+=c[1]>.84f*c[0] && c[1]>1.14f*c[2]+8 && std::max(c[0],c[1])-c[2]>24;
                int inner=cvRound((x-sign*step*j)*rgba.cols/w);
                if(inner>=0 && inner<rgba.cols){auto a=row[inner];insideGreen+=a[1]>.84f*a[0] && a[1]>1.14f*a[2]+8 && std::max(a[0],a[1])-a[2]>24;}
            }
            if(checked>=3){
                rows++;evidence+=green>=2 && insideGreen==0;
                float inside=0,outside=0,innerTexture=0,outerTexture=0;int samples=0;
                // Compare materials beyond the stripe itself. A paint edge
                // with asphalt on both sides must not become a road boundary.
                for(int j=2;j<=5;j++){
                    int a=cvRound((x-sign*step*j)*rgba.cols/w);
                    int b=cvRound((x+sign*step*j)*rgba.cols/w);
                    if(a<0 || b<0 || a>=rgba.cols || b>=rgba.cols)continue;
                    auto in=row[a],out=row[b];
                    inside+=(in[0]+2*in[1]+in[2])*.25f;
                    outside+=(out[0]+2*out[1]+out[2])*.25f;samples++;
                    if(a>3 && b>3 && a<rgba.cols-4 && b<rgba.cols-4){
                        auto luma=[&](int at){auto c=row[at];return (c[0]+2*c[1]+c[2])*.25f;};
                        innerTexture+=std::abs(luma(a-3)-luma(a+3));
                        outerTexture+=std::abs(luma(b-3)-luma(b+3));
                    }
                }
                if(samples>=3){
                    float delta=(outside-inside)/samples;
                    light+=delta>30;dark+=delta<-30;
                    shoulder+=outerTexture>innerTexture*1.8f+samples*8 && std::abs(delta)>6;
                }
            }
        }
#ifdef ROADVIEW_EDGE_QA
        if(sign>0)fprintf(stderr,"edge rows=%d green=%d light=%d dark=%d curb=%d top=%.0f bottom=%.0f x=%.0f\n",rows,evidence,light,dark,p.curb,p.top,p.bottom,p.at(std::min(p.bottom,.88f*h)));
#endif
        return rows>=5 && (evidence>=rows*.50f || (evidence+shoulder>=rows*.72f && evidence>=2) ||
            (p.curb && (light>=rows*.8f || dark>=rows*.8f)));
    }
    // Re-observe paint along an established curve when sparse LK features
    // disappear with a dash. Fit the measured transverse correction directly;
    // this is an image measurement, not a smoothed animation of old coordinates.
    bool reacquire(int k,const cv::Mat& gray,const vector<Track>& tracks,int64_t time){
        auto& state=side[k];auto& p=state.line;
        int w=gray.cols,h=gray.rows;
        if(state.hits<2 || time<state.seen || time-state.seen>900 || p.curb)return false;
        vector<Point> samples;
        for(int y=std::min(int(p.bottom),int(.967f*h));y>=std::max(int(p.top),int(.58f*h));y-=2){
            float expected=p.at(y);int x=cvRound(expected);
            int half=std::max(2,cvRound(1.5f+.009f*w*std::max(0.f,y/float(h)-.5f)));
            int radius=std::max(4,w/90),shoulder=half*2+3;
            if(x<radius+shoulder+1 || x>=w-radius-shoulder-1 || occluded(x,y,tracks))continue;
            const auto* row=gray.ptr(y);float best=12;int chosen=-1;
            for(int j=x-radius;j<=x+radius;j++){
                float core=(row[j-1]+row[j]+row[j+1])/3.f;
                float a=(row[j-shoulder]+row[j-shoulder-1])/2.f;
                float b=(row[j+shoulder]+row[j+shoulder+1])/2.f;
                float score=core-std::max(a,b)-.7f*std::abs(j-expected);
                if(score>best && core>70){best=score;chosen=j;}
            }
            if(chosen>=0)samples.emplace_back(float(y)/h,chosen-expected);
        }
        if(samples.size()<12 || samples.front().x-samples.back().x<.14f)return false;
        vector<float> residual;for(auto q:samples)residual.push_back(q.y);
        float middle=median(residual);double sy=0,sd=0,syy=0,syd=0,n=0;
        for(auto q:samples)if(std::abs(q.y-middle)<3.5f){sy+=q.x;sd+=q.y;syy+=q.x*q.x;syd+=q.x*q.y;n++;}
        if(n<12 || n<samples.size()*.7f)return false;
        double den=n*syy-sy*sy;if(den<.002)return false;
        float slope=float((n*syd-sy*sd)/den),offset=float((sd-slope*sy)/n);
        if(std::abs(slope)>24 || std::abs(offset+slope*p.top/h)>8 ||
           std::abs(offset+slope*p.bottom/h)>8)return false;
        for(auto& q:p.knots)q.x+=offset+slope*q.y/h;
        p.offset+=(k?1:-1)*(offset+slope*.9f)/w;
        return true;
    }
    struct PaintEvidence {LaneCurve::Style style=LaneCurve::Unknown;float span=0,longest=0,coverage=0;int gaps=0;};
    static PaintEvidence paintEvidence(const LaneCurve& p,const cv::Mat& gray,const vector<Track>& tracks){
        PaintEvidence e;int h=gray.rows,w=gray.cols;
        int near=std::min(cvRound(p.bottom),int(.967f*h)),far=std::max(cvRound(p.top),int(.57f*h));
        int present=0,valid=0,run=0,gap=0,maxGap=0,flanked=0,priorRun=0;
        for(int y=near;y>=far;y--){
            int x=cvRound(p.at(y)),width=std::max(2,cvRound(1.5f+.009f*w*std::max(0.f,y/float(h)-.5f)));
            // Horizontal sampling expands with the local path slope. A wide,
            // oblique stripe must not use its own bright paint as a road shoulder.
            float tilt=std::abs(p.at(y+2)-p.at(y-2))*.25f;
            int shoulder=cvRound((width*2+3)*std::min(2.4f,std::sqrt(1+tilt*tilt)));
            if(x<shoulder+1 || x>=w-shoulder-1 || occluded(x,y,tracks)){
                run=gap=priorRun=0;continue;
            }
            const auto* row=gray.ptr(y);int peak=0;
            for(int j=-width;j<=width;j++)peak=std::max(peak,int(row[x+j]));
            float left=(row[x-shoulder-1]+row[x-shoulder]+row[x-shoulder+1])/3.f;
            float right=(row[x+shoulder-1]+row[x+shoulder]+row[x+shoulder+1])/3.f;
            float contrast=peak-std::max(left,right);
            bool ink=contrast>10 && peak>65;
            // A gap needs matching unpainted material on both sides. A one-sided
            // bright edge (wide paint, curb or glare) is uncertain, not a dash gap.
            bool blank=contrast<6 && peak-std::min(left,right)<8 && std::abs(left-right)<9;
            if(!ink && !blank){run=0;continue;}
            valid++;
            if(ink){
                present++;run++;
                if(gap){
                    if(priorRun>=4 && gap>=.028f*h)flanked++;
                    maxGap=std::max(maxGap,gap);gap=0;
                }
                e.longest=std::max(e.longest,float(run));
            }else{
                if(!gap)priorRun=run;
                gap++;run=0;
            }
        }
        e.gaps=flanked;e.span=near-far;e.coverage=valid?float(present)/valid:0;
        if(e.span<.12f*h || valid<e.span*.65f)return e;
        if(flanked>=1 && maxGap>=.028f*h && e.coverage<.94f)e.style=LaneCurve::Dashed;
        else if(e.span>.22f*h && e.coverage>.88f && maxGap<.028f*h)e.style=LaneCurve::Solid;
        return e;
    }
    LaneCurve::Style classify(int k,const LaneCurve& p,const LaneCurve& geometry,const cv::Mat& rgba,
                             const cv::Mat& gray,const vector<Track>& tracks,int w,int h,int64_t time){
        auto& m=meaning[k];
        // Zebra paint deliberately suspends lane geometry. Preserve a matching
        // boundary's semantics through that known gap, without drawing a stale
        // path or carrying the identity across a seek/cut or lateral replacement.
        bool zebraGap=barsAt>=0 && time>=barsAt && time-barsAt<1200;
        if(time<m.seen || (m.seen>=0 && time-m.seen>(zebraGap?6000:1600)) || std::abs(p.offset-m.offset)>.11f)m={};
        float elapsed=m.seen>=0?std::clamp(float(time-m.seen),0.f,120.f):0.f;
        m.offset=p.offset;m.seen=time;
        bool outerPaint=false;
        for(auto& other:series[k])if(time-other.seen<150 && other.line.support){
            float near=std::min(geometry.bottom,other.line.bottom),far=std::max(geometry.top,other.line.top);
            if(near-far>.10f*h && (k?1:-1)*(other.line.at((near+far)/2)-geometry.at((near+far)/2))>.035f*w)outerPaint=true;
        }
        bool materialEdge=!outerPaint && roadside(geometry,rgba,w,h,k?1:-1,tracks);
        // Physical edge evidence is independent of the paint's dash pattern.
        // A curb-like luminance edge alone may be worn center paint.
        // Confirm the physical boundary from the ground on either side.
        bool edge=materialEdge;
        m.edgeConfidence=std::clamp(m.edgeConfidence+(edge?elapsed:-elapsed*2),0.f,700.f);
        if(edge)m.lastEdge=time;
        // Fresh paint outside this boundary proves that it is an interior
        // divider. A missing curb observation alone does not erase road edges.
        if(outerPaint && !materialEdge){
            if(m.interiorSince<0)m.interiorSince=time;
            if(time-m.interiorSince>=700){m.edge=false;m.edgeConfidence=0;}
        }else m.interiorSince=-1;
        if(m.edgeConfidence>=350 && !m.edge){
#ifdef ROADVIEW_LANE_QA
            fprintf(stderr,"Road edge confirmed: side=%d time=%lld\n",k,(long long)time);
#endif
            m.edge=true;
        }
        // Physical road-edge identity survives gaps in its paint. It is reset
        // only with a lost/replaced path, not because a dash has entered view.
        if(m.edge){m.value=LaneCurve::Solid;m.confidence=0;return m.value;}
        // Inspect a short continuation for paint style only. The visible geometry
        // is not lengthened: a single truncated dash must not look solid merely
        // because the next gap lies just beyond its fitted endpoints.
        auto styleProbe=geometry;
        if(styleProbe.knots.size()>=2){
            styleProbe.top=std::max(.57f*h,styleProbe.top-.08f*h);
            styleProbe.bottom=std::min(.967f*h,styleProbe.bottom+.09f*h);
        }
        auto evidence=paintEvidence(styleProbe,gray,tracks);
#ifdef ROADVIEW_STYLE_QA
        if(k==0 && time%330==0)fprintf(stderr,"style t=%lld candidate=%d span=%.1f coverage=%.2f gaps=%d prior=%d confidence=%.1f\n",(long long)time,evidence.style,evidence.span,evidence.coverage,evidence.gaps,m.value,m.confidence);
#endif
        auto candidate=evidence.style;
        if(candidate==LaneCurve::Solid && m.value==LaneCurve::Dashed && evidence.span<.29f*h)
            candidate=LaneCurve::Unknown;
        // One fully flanked gap is sufficient evidence when observed repeatedly.
        // Requiring two in one image permanently latched solid on long dashes.
        if(candidate==LaneCurve::Dashed)m.lastDash=time;
        if(candidate==LaneCurve::Unknown){m.confidence=std::max(0.f,m.confidence-elapsed*.25f);return m.value;}
        if(candidate==m.value){m.confidence=std::max(0.f,m.confidence-elapsed);return m.value;}
        if(candidate==LaneCurve::Solid && m.value==LaneCurve::Dashed && time-m.lastDash<900)return m.value;
        if(m.pending!=candidate){m.pending=candidate;m.confidence=0;}
        m.confidence+=elapsed;
        float threshold=m.value==LaneCurve::Unknown?(candidate==LaneCurve::Dashed?90.f:180.f):
                        (candidate==LaneCurve::Solid?700.f:450.f);
        if(m.confidence>=threshold){m.value=candidate;m.confidence=0;}
        return m.value;
    }
    // Keep the visible part of a path when the paint gets too close to
    // resolve. Far beyond the vanishing point both searches can pick up
    // the same bright edge. Never use that edge to reject the whole pair.
    static void trim(LaneCurve& a,float top) {
        if(!a.support || a.top>=top)return;
        if(a.bottom-top<3){a={};return;}
        float x=a.at(top);
        while(!a.knots.empty() && a.knots.back().y<=top)a.knots.pop_back();
        a.knots.emplace_back(x,top);
        a.top=top;
    }
    // Estimate the last visible road contact locally, following the path
    // instead of applying a single horizontal cutoff to the entire camera.
    // Probe the road-facing strip. Concrete and vegetation outside a curb
    // must not prevent a genuine curb on the edge of the asphalt.
    static void stopAtRoadEnd(LaneCurve& p,int sign,const cv::Mat& gray,const cv::Mat& rgba){
        if(!p.support || p.knots.size()<2)return;
        const int w=gray.cols,h=gray.rows;
        const float u=w/640.f;
        const int step=std::max(2,cvRound(h/128.f));
        int bad=0,hard=0,firstBad=0,good=0,rows=0;
        float stop=p.top;
        for(int y=int(p.bottom);y>=cvRound(p.top);y-=step){
            // Follow the bend even if the far edge has crossed the optical axis.
            const float center=p.at(y);
            const int scale=std::max(1,cvRound(u*(.86f+1.8f*std::max(.0f,y/float(h)-.56f))));
            const int inner=std::max(4,cvRound((p.curb?6.f:8.f)*scale));
            const auto* color=rgba.ptr<cv::Vec4b>(y*rgba.rows/h);
            const uchar* row=gray.ptr(y);
            int samples=0,nature=0,saturated=0,rough=0,sharp=0,extreme=0;
            for(int i=0;i<10;++i){
                const int x=cvRound(center)-sign*(inner+2*i*scale);
                if(x<scale || x>=w-scale)continue;
                auto c=color[x*rgba.cols/w];
                int r=c[0],g=c[1],b=c[2];
                int chroma=std::max({r,g,b})-std::min({r,g,b});
                // Green foliage, saturated sky and dry autumn foliage.
                nature+=(g>r+9 && g>b+12 && 2*g-r-b>32) ||
                        (b>r+45 && b>g+15 && b>130) ||
                        (r>b+50 && g>b+21 && r>g+9);
                saturated+=chroma>52;
                extreme+=row[x]<19 || row[x]>230;
                int a=std::abs(int(row[x-scale])-row[x]);
                int bdiff=std::abs(int(row[x+scale])-row[x]);
                rough+=a+bdiff>18 && std::min(a,bdiff)>3;
                sharp+=std::max(a,bdiff)>26;
                ++samples;
            }
            if(samples<5)continue;
            rows++;
            bool offRoad=nature*2>=samples || saturated*4>=samples*3 || extreme*5>=samples*4;
            bool busy=rough*10>=samples*4 || sharp*2>=samples;
            bool suspect=offRoad || busy || (saturated*2>=samples && rough*4>=samples);
            if(!suspect){
                good++;bad=hard=0;
                continue;
            }
            if(!bad)firstBad=y;
            bad++;
            hard+=offRoad;
            if(hard>=2 || bad>=4){
                if(firstBad>.82f*h && good<2 && hard<2)continue;
                stop=float(firstBad+step+1);
                break;
            }
        }
        if(bad>0 && hard && firstBad-p.top<=step*2)stop=std::max(stop,float(firstBad+step+1));
        if(stop>p.top){
            trim(p,stop);
            if(!p.support || p.bottom-p.top<.032f*h || (rows>=3 && good<2)){p={};return;}
            // A distant rejected section may have been separated by a gap.
            // Preserve only runs that still have visible evidence.
            while(!p.strokes.empty() && p.strokes.back().first<=p.top+1)p.strokes.pop_back();
            if(p.strokes.empty()){p={};return;}
            p.strokes.back().second=std::max(p.top,p.strokes.back().second);
            trim(p,p.strokes.back().second);
        }
    }
    static void constrain(LaneCurve& l,LaneCurve& r,int w,int h){
        if(!l.support || !r.support)return;
        float near=std::min(l.bottom,r.bottom),far=std::max(l.top,r.top);
        float sample=std::max(far,near-.145f*h);
        if(near-sample<.074f*h)return;
        float width=r.at(near)-l.at(near);
        float rate=(width-r.at(sample)+l.at(sample))/(near-sample);
        if(rate<.58f*w/h || rate>4.35f*w/h || width<.17f*w)return;
        float limit=near-(width-.048f*w)/rate;
        if(limit<.39f*h || limit>.77f*h)return;
        float stop=std::max(.485f*h,limit-.025f*h);
        for(float y=sample;y>=far;y-=2){
            float gap=r.at(y)-l.at(y),pred=width-rate*(near-y);
            if(gap<.044f*w || std::abs(gap-pred)>.072f*w){
                stop=std::max(stop,y+2);break;
            }
        }
        trim(l,stop);trim(r,stop);
    }
    static bool compatible(const LaneCurve& l,const LaneCurve& r,int w,int h){
        if(!l.support || !r.support)return false;
        float near=std::min(l.bottom,r.bottom),far=std::max(l.top,r.top);
        if(near-far<.044f*h)return false;
        float width=r.at(near)-l.at(near),distant=r.at(far)-l.at(far);
        if(width<.145f*w || width>.98f*w || distant<=.012f*w)return false;
        float rate=(width-distant)*h/((near-far)*w);
        if(rate<.49f || rate>4.45f || near/h-width/(rate*w)<.27f)return false;
        float bottom=std::min(.88f*h,near);
        if(l.at(bottom)>.48f*w || r.at(bottom)<.52f*w)return false;
        for(int i=1;i<5;++i){
            float f=i/5.f,y=near+(far-near)*f;
            float actual=r.at(y)-l.at(y);
            if(actual<.018f*w || std::abs(actual-(width+(distant-width)*f))>w*.072f)return false;
        }
        return true;
    }
    int lead=-1,proposal=-1,votes=0;
    int64_t lastMatch=-1;
    float laneFraction=-1;
    void select(const vector<Track>& tracks,int w,int h,int64_t now){
        int winner=-1;
        float best=-1,second=-1,frac=-1,unresolved=-1;
        bool retained=false;
        const LaneCurve& a=side[0].line;
        const LaneCurve& b=side[1].line;
        bool pair=side[0].hits>=2 && side[1].hits>=2 && compatible(a,b,w,h);
        for(const auto& t:tracks){
            if(!t.visible || t.person() || t.nonLongitudinal() || t.direction<0 || t.weak>1 || t.missed>2 ||
               t.hits<2)continue;
            // Inference age includes the time spent in the detector. Continue a
            // live, visually verified track between two slow observations.
            int horizon=t.weak==0 && t.missed<=1?std::clamp(t.latency*2+95,300,670):300;
            if(now-t.seen>horizon)continue;
            bool keep=t.id==lead && t.direction==1;
            if(keep)retained=true;
            if(!pair)continue;
            const auto contact=t.contact();
            const float y=contact.y,x=contact.x;
            float l=a.at(y),r=b.at(y),lane=r-l;
            if(lane<w*.044f || lane<.69f*t.box.width || y>.99f*h ||
               y<std::min(a.top,b.top)-.10f*h || y<std::max(a.top,b.top)-.175f*h ||
               y>std::min(a.bottom,b.bottom)+.16f*h)continue;
            float pos=(x-l)/lane;
            float share=(std::min(r,t.box.br().x)-std::max(l,t.box.x))/t.box.width;
            if(pos<(keep?.09f:.16f) || pos>(keep?.91f:.84f) || share<(keep?.5f:.62f))continue;
            // Rank by road contact in the current perspective, never by class or box area.
            if(t.direction==0){unresolved=std::max(unresolved,y/h);continue;}
            float rank=y/h+(keep?.015f:0);
            if(rank>best){second=best;best=rank;winner=t.id;frac=pos;}
            else if(rank>second)second=rank;
        }
        if(best-second<.016f || unresolved>=best-.015f)winner=-1;
        if(!retained || now-lastMatch>180 || (pair && winner<0)){
            lead=-1;laneFraction=-1;
        }
        if(winner<0){votes=0;proposal=-1;return;}
        if(lead!=winner){lead=-1;laneFraction=-1;}
        if(proposal!=winner){proposal=winner;votes=0;}
        if(++votes>=3 || winner==lead){lead=winner;laneFraction=frac;lastMatch=now;}
    }

    vector<LaneHistory> series[2];
    int visibleCount=0,dashCount=0;
    bool pair=false;
    int64_t barsAt=-1;
    struct Anchor {float offset=0;int64_t seen=-1;};
    Anchor anchor[2];
    static float distance(const LaneCurve& a,const LaneCurve& b,int w,int h){
        float near=std::min(a.bottom,b.bottom),far=std::max(a.top,b.top);
        if(near<far-.055f*h)return 1;
        float y=near,other=std::max(near-.08f*h,std::min(far,near));
        return .49f*std::abs(a.at(y)-b.at(y))/w+.31f*std::abs(a.at(other)-b.at(other))/w+
               .2f*std::abs(a.offset-b.offset);
    }
    static bool substantial(const LaneCurve& p,int h){
        return p.support>=10 && p.bottom-p.top>.086f*h && p.strength>8;
    }
    static bool plausible(const LaneCurve& p,int h){
        if(p.bottom<.68f*h)return false;
        if(substantial(p,h))return true;
        return p.roadScore>.73f && p.support>=5 && p.bottom>=.70f*h;
    }
    void associate(int k,vector<LaneCurve> pathsIn,int w,int h,int64_t time){
        vector<LaneHistory> next;
        auto& prev=series[k];
        for(auto& a:prev)if(time<a.seen || time-a.seen>145)a.hits=0;
        for(auto& p:pathsIn){
            if(!plausible(p,h))continue;
            if(!p.curb && p.roadScore<.61f && p.bottom<.81f*h)continue;
            if(!p.curb && p.slope<.27f && p.offset>.18f &&
               p.bottom/h-p.offset/std::max(.01f,p.slope)<.21f)continue;
            LaneHistory* match=nullptr;
            float best=.044f;
            for(auto& old:prev)if(old.hits){
                float d=distance(old.line,p,w,h);
                if(d<best){best=d;match=&old;}
            }
            int hits=1;
            if(match){
                hits=std::min(6,match->hits+1);
                if(p.style==LaneCurve::Unknown && match->line.style==LaneCurve::Dashed)p.style=LaneCurve::Dashed;
                match->hits=0;
            }
            next.push_back({std::move(p),time,hits});
        }
        // Only current observations generate new strokes. A very brief miss
        // keeps the previous identity for associating the next frame.
        for(auto& old:prev)if(old.hits && next.size()<10)next.push_back(std::move(old));
        prev.swap(next);
    }
    static void clipRoad(LaneCurve& p,int w,int h){
        if(p.bottom-p.top<.09f*h)return;
        float base=p.bottom,unit=float(w)/h;
        float dir=p.at(base)>w*.5f?1.f:-1.f;
        for(float y=base-.05f*h;y>p.top+.042f*h;y-=.012f*h){
            float a=dir*(p.at(y+.041f*h)-p.at(y))/(.041f*h*unit);
            float b=dir*(p.at(y)-p.at(y-.041f*h))/(.041f*h*unit);
            if((a>.34f && std::abs(b)<.105f && std::abs(a-b)>.42f) ||
               (std::abs(b-a)>.68f && p.roadScore<.72f)){
                trim(p,y);return;
            }
        }
    }
    // At a double marking, follow the stripe facing the current lane. The
    // paint scanner can alternate between the two runs as their widths vary.
    static void resolvePair(LaneCurve& p,const cv::Mat& gray,int sign){
        int w=gray.cols,h=gray.rows;
        if(p.curb || p.bottom-p.top<.16f*h || p.bottom<.75f*h)return;
        vector<Point> inner;
        int pairs=0,step=std::max(2,h/150);
        float first=0,last=0;
        for(int y=int(p.bottom);y>=p.top;y-=step){
            int x=cvRound(p.at(y));
            int d=std::max(3,cvRound(w*.083f*(float(y)/h-.48f)));
            if(x<1 || x>=w-1)continue;
            int inward=sign<0?w-1-x:x;
            int outward=w-1-inward;
            if(inward<4*d+2)continue;
            auto row=gray.ptr(y);
            auto v=[&](int i){return int(row[x-sign*i]);};
            int base=(v(4*d)+v(4*d+1)+v(4*d+2))/3;
            int threshold=std::max(110,base+30);
            int start=-std::min(outward,2*d),previous=-1;
            int innerPeak=-1;
            for(int i=start;i<=4*d;++i){
                if(v(i)>=threshold)continue;
                int width=i-start;
                if(width>=std::max(2,d/4) && width<2*d){
                    int mid=start+width/2;
                    if(previous>=0 && mid+2*d-previous>=d && mid+2*d-previous<2.8f*d)
                        innerPeak=mid+2*d;
                    previous=mid+2*d;
                }
                start=i+1;
            }
            if(innerPeak>=0){
                if(!pairs)first=y;
                last=y;++pairs;
                inner.emplace_back(x-sign*(innerPeak-2*d),float(y));
            }else if(previous>=0 && std::abs(previous-2*d)<d*.75f)
                inner.emplace_back(x-sign*(previous-2*d),float(y));
        }
        if(pairs<10 || first-last<h*.095f || inner.size()*step<.85f*(p.bottom-p.top))return;
        // A single row can lose one peak because of glare or worn paint.
        // Interpolate isolated outliers only when both neighbours agree.
        for(size_t i=1;i+1<inner.size();++i){
            Point a=inner[i-1],b=inner[i+1];
            float t=(a.y-inner[i].y)/(a.y-b.y);
            float expected=a.x+(b.x-a.x)*t;
            if(a.y-b.y<=step*3 && std::abs(a.x-b.x)<4*(a.y-b.y) &&
               std::abs(inner[i].x-expected)>.01f*w)inner[i].x=expected;
        }
        float worstGap=0;
        for(size_t i=1;i<inner.size();++i){
            float dy=inner[i-1].y-inner[i].y;
            if(std::abs(inner[i].x-inner[i-1].x)>5*dy+.009f*w)return;
            worstGap=std::max(worstGap,dy);
        }
        if(worstGap>.035f*h)return;
        p.knots.clear();
        for(size_t i=0;i<inner.size();++i){
            Point q=inner[i];
            if(i && i+1<inner.size())q.x=(inner[i-1].x+2*q.x+inner[i+1].x)*.25f;
            p.knots.push_back(q);
        }
        p.top=inner.back().y;p.bottom=inner.front().y;
        p.style=LaneCurve::Solid;
        p.strokes={{p.bottom,p.top}};
        float anchor=std::min(.9f*h,p.bottom);
        p.offset=sign*(p.at(anchor)/w-.5f)+p.slope*(.9f-anchor/h);
    }

    static void renderAdjacent(cv::Mat& out,const LaneCurve& path,const vector<Track>& tracks,
                               int w,int h,float limit){
        vector<cv::Point> poly;
        int thickness=std::max(2,out.rows/260);
        auto color=path.curb?cv::Scalar(255,60,55,255):cv::Scalar(180,228,255,255);
        auto flush=[&]{
            if(poly.size()>1){
                cv::polylines(out,poly,false,{9,33,50,255},thickness+2,cv::LINE_AA);
                cv::polylines(out,poly,false,color,thickness,cv::LINE_AA);
            }
            poly.clear();
        };
        for(auto [near,far]:path.strokes){
            if(near<limit)break;
            float end=std::max({far,path.top,limit});
            for(int y=cvRound(std::min(near,path.bottom));y>=cvRound(end);--y){
                float x=path.at(y);
                if(x<0 || x>=w || occluded(x,y,tracks)){flush();continue;}
                poly.emplace_back(cvRound(x*out.cols/w),cvRound(float(y)*out.rows/h));
            }
            flush();
        }
    }
public:
    bool paired()const{return pair;}
    bool knownBoundary(int k)const{return followable[k] && side[k].hits>=2 && side[k].line.knots.size()>=2;}
    bool physicalEdge(int k)const{return meaning[k].edge || side[k].line.curb;}
    LaneCurve::Style stableStyle(int k)const{return meaning[k].value;}
    // Three independently observed boundaries are needed to support another
    // lane across the left divider. Two ego-lane edges alone are insufficient.
    // Use shared image depths on curves; do not infer lane count from paint color.
    static bool laneAcrossLeft(const LaneCurve& outer,const LaneCurve& left,const LaneCurve& right,int height){
        if(left.curb || !outer.support || !left.support || !right.support ||
           outer.knots.size()<2 || left.knots.size()<2 || right.knots.size()<2 || outer.roadScore<.65f)return false;
        float near=std::min({outer.bottom,left.bottom,right.bottom,.92f*height});
        float far=std::max({outer.top,left.top,right.top,.60f*height});
        if(near-far<.12f*height)return false;
        float nearGap=0,farGap=0;
        for(int j=0;j<=4;j++){
            float y=far+(near-far)*j/4.f;
            float own=right.at(y)-left.at(y),other=left.at(y)-outer.at(y);
            if(own<height*.045f || other<own*.55f || other>own*1.65f)return false;
            if(j==0)farGap=other;if(j==4)nearGap=other;
        }
        return nearGap>farGap*1.20f;
    }
    bool anotherLaneAcrossLeft(int height,int64_t time)const{
        if(!pair || !knownBoundary(0) || !knownBoundary(1) || physicalEdge(0))return false;
        for(const auto& outer:series[0])if(outer.hits>=3 && time>=outer.seen && time-outer.seen<=200 &&
            laneAcrossLeft(outer.line,side[0].line,side[1].line,height))return true;
        return false;
    }
    int bendEvidence(int height)const{
        if(!pair || !knownBoundary(0) || !knownBoundary(1))return -1;
        float low=std::min(side[0].line.bottom,side[1].line.bottom);
        float high=std::max(side[0].line.top,side[1].line.top);
        if(low-high<height*.22f)return -1;
        float middle=(low+high)*.5f;
        auto centerAt=[&](float y){return (side[0].line.at(y)+side[1].line.at(y))*.5f;};
        float departure=std::abs(centerAt(middle)-(centerAt(low)+centerAt(high))*.5f)/height;
        return departure>.018f?1:departure<.007f?0:-1;
    }
#ifdef ROADVIEW_LANE_QA
    LaneCurve::Style displayStyle(int k)const{return meaning[k].value;}
    int reason(int k)const{return reasons[k];}
    float departureOpacity(int k,int64_t time)const{return departure.opacity(k,time);}
    int candidates(int k)const{return fresh[k];}
#endif
    int target()const{return lead;}
    float position()const{return laneFraction;}
    const LaneCurve& boundary(int k)const{return side[k].line;}
    int markings()const{return visibleCount;}
    int dashes()const{return dashCount;}
    void reset(){
        pair=false;barsAt=-1;anchor[0]={};anchor[1]={};
        departure.reset();previousReference=previousHorizon=-1;
        previous.release();meaning[0]={};meaning[1]={};advanced[0]=advanced[1]=false;
        followable[0]=followable[1]=false;
        for(auto& s:side)s=LaneHistory{};
        for(auto& list:series)list.clear();
        lead=proposal=-1;votes=0;lastMatch=-1;laneFraction=-1;visibleCount=dashCount=0;
    }
    int draw(cv::Mat& out,const cv::Mat& gray,const vector<Track>& tracks,int64_t time,bool render=true,bool adjacent=true,bool centering=false,float referenceX=.5f,float horizon=.48f,int displayFlags=262143){
        const auto occluders=displayOccluders(tracks,displayFlags);
        int w=gray.cols,h=gray.rows;visibleCount=dashCount=0;
#ifdef ROADVIEW_LANE_QA
        reasons[0]=reasons[1]=0;fresh[0]=fresh[1]=0;
#endif
        if(w<160 || h<100 || w<h){reset();return 0;}
        if(previousReference<0 || std::abs(referenceX-previousReference)>.0005f || std::abs(horizon-previousHorizon)>.0005f)departure.reset();
        previousReference=referenceX;previousHorizon=horizon;
        advance(gray,time,tracks);
        for(int k=0;k<2;k++)if(reacquire(k,gray,tracks,time))advanced[k]=true;
        gray.copyTo(previous);
        for(int k=0;k<2;k++)if(time<side[k].seen || time-side[k].seen>(advanced[k]?900:130))side[k]={};
        paths.observe(gray,out,tracks);
        if(paths.crosswalk){
            for(auto& x:side)x={};
            for(auto& x:series)x.clear();
            for(int k=0;k<2;k++)departure.observe(k,false,0,time);
            pair=false;lead=proposal=-1;laneFraction=-1;barsAt=time;return 0;
        }
        if(barsAt>=0 && time>=barsAt && time-barsAt<=230)return 0;
        int chosen[2]={-1,-1};
        for(int k=0;k<2;k++){
            int sign=k?1:-1;
            auto list=paths.find(sign,side[k]);
            auto edge=CurbPaths::find(gray,out,tracks,sign);
            // Inspect primary, adjacent and unpainted boundaries before
            // association, convergence checks, target selection and drawing.
            for(auto& p:list){
                resolvePair(p,gray,sign);
                stopAtRoadEnd(p,sign,gray,out);
            }
            stopAtRoadEnd(edge,sign,gray,out);
            if(!edge.support && std::none_of(list.begin(),list.end(),[&](const LaneCurve& q){return plausible(q,h);})){
                edge=CurbPaths::shoulder(gray,out,tracks,sign);
                stopAtRoadEnd(edge,sign,gray,out);
            }
            if(edge.support){
                bool outside=true;
                for(auto& q:list){
                    if(!plausible(q,h))continue;
                    float y=std::min(edge.bottom,q.bottom);
                    float far=std::max({edge.top,q.top,.67f*h});
                    // A painted edge must follow the raised edge throughout a
                    // substantial near-field arc, not merely meet it at one point.
                    if(y>.83f*h && y-far>.12f*h){
                        float worst=0;
                        for(int j=0;j<=5;j++){
                            float row=far+(y-far)*j/5.f;
                            worst=std::max(worst,std::abs(edge.at(row)-q.at(row)));
                        }
                        if(worst<.021f*w){
                            bool outer=true;
                            for(const auto& other:list){
                                if(&other==&q || !plausible(other,h))continue;
                                float at=std::min(q.bottom,other.bottom);
                                if(at>std::max(q.top,other.top) &&
                                   sign*(other.at(at)-q.at(at))>.07f*w)outer=false;
                            }
                            float run=0;
                            for(auto stroke:q.strokes)run=std::max(run,stroke.first-stroke.second);
                            auto probe=q;probe.curb=true;
                            if(outer && ((q.style==LaneCurve::Solid && run>.22f*h) ||
                                         roadside(probe,out,w,h,sign,tracks))){
                                q.curb=true;q.style=LaneCurve::Solid;
                            }

                        }
                    }
                    if(y>=std::max(edge.top,q.top) && sign*(edge.at(y)-q.at(y))<.039f*w)
                        outside=false;
                    if(q.offset>=edge.offset-.054f)outside=false;
                }
                if(outside)list.push_back(std::move(edge));
            }
            for(auto& q:list){
                bool outerPaint=false;
                for(auto& other:list){
                    if(&other==&q || !plausible(other,h))continue;
                    float near=std::min(q.bottom,other.bottom),far=std::max(q.top,other.top);
                    if(near-far>.10f*h && sign*(other.at((near+far)/2)-q.at((near+far)/2))>.035f*w)outerPaint=true;
                }
                if(!outerPaint && roadside(q,out,w,h,sign,tracks)){q.curb=true;q.style=LaneCurve::Solid;}
            }
            associate(k,std::move(list),w,h,time);
            auto& stripes=series[k];float best=2;
#ifdef ROADVIEW_LANE_QA
            fresh[k]=stripes.size();
#endif
            for(int i=0;i<int(stripes.size());i++){
                auto& obs=stripes[i];auto& p=obs.line;
                if(obs.seen!=time || p.offset>(p.curb?.79f:.54f) || p.bottom<.727f*h)continue;
                if(p.curb && obs.hits<3)continue;
                // A dash disappearing must not immediately enlarge our own
                // lane to include the next lane over.
                if(anchor[k].seen>=0 && time>=anchor[k].seen && time-anchor[k].seen<=490 &&
                   p.offset>anchor[k].offset+.125f && p.offset>anchor[k].offset*1.67f)continue;
                bool steady=side[k].hits && distance(side[k].line,p,w,h)<.04f;
                if(!substantial(p,h) && obs.hits<2 && !steady)continue;
                float score=p.offset-(steady?.043f:0.f)-.04f*std::min(1.f,p.strength/25);
                if(score<best){best=score;chosen[k]=i;}
            }
        }
        LaneCurve hit[2],typeObservation[2];
        for(int k=0;k<2;k++)if(chosen[k]>=0){
            hit[k]=series[k][chosen[k]].line;

        }
        constrain(hit[0],hit[1],w,h);
        bool pair=compatible(hit[0],hit[1],w,h);
        for(int k=0;k<2;k++){
            auto& old=side[k];auto& p=hit[k];
            if(!p.support)continue;
#ifdef ROADVIEW_LANE_QA
            reasons[k]=1;
#endif
            bool close=old.hits && distance(old.line,p,w,h)<.05f;
            auto& obs=series[k][chosen[k]];
            bool crisp=p.roadScore>.73f && p.bottom>.75f*h && obs.hits>=3;
            if(!pair){
                clipRoad(p,w,h);
                trim(p,.57f*h);
                if(!p.support || (!close && !crisp &&
                   (p.bottom<.818f*h || p.bottom-p.top<.128f*h || p.strength<13)))continue;
            }
            if(close || old.hits<2 || time-old.seen>90 || obs.hits>=2){
                typeObservation[k]=p;
#ifdef ROADVIEW_LANE_QA
                reasons[k]=2;
#endif
                // Extend across brief paint gaps only with independently verified
                // frame motion. Endpoint evidence has its own expiry.
                float overlapNear=std::min(p.bottom,old.line.bottom);
                float overlapFar=std::max(p.top,old.line.top);
                float mismatch=0,variation=0;
                if(close && overlapNear-overlapFar>.065f*h){
                    float first=p.at(overlapFar)-old.line.at(overlapFar);
                    for(int j=0;j<=4;j++){
                        float y=overlapFar+(overlapNear-overlapFar)*j/4.f;
                        float delta=p.at(y)-old.line.at(y);
                        mismatch=std::max(mismatch,std::abs(delta));
                        variation=std::max(variation,std::abs(delta-first));
                    }
                }else mismatch=w;
                bool measuredMotion=close && mismatch<.018f*w && variation<.009f*w;
                if(close && (advanced[k] || measuredMotion)){
                    auto extend=p.knots;
                    if(p.top>old.line.top+2 && time-tipSeen[k]<=900 && p.top-old.line.top<h*.10f){
                        float shift=p.at(p.top)-old.line.at(p.top);
                        for(auto q:old.line.knots)if(q.y<p.top){q.x+=shift;extend.push_back(q);}
                        p.top=old.line.top;
                    }else tipSeen[k]=time;
                    if(p.bottom<old.line.bottom-2 && time-baseSeen[k]<=1800){
                        float shift=p.at(p.bottom)-old.line.at(p.bottom);
                        for(auto q:old.line.knots)if(q.y>p.bottom){q.x+=shift;extend.push_back(q);}
                        p.bottom=old.line.bottom;
                    }else baseSeen[k]=time;
                    std::sort(extend.begin(),extend.end(),[](Point a,Point b){return a.y>b.y;});
                    p.knots=std::move(extend);
                }else tipSeen[k]=baseSeen[k]=time;
                LaneContact::refine(p,gray,tracks,horizon);
                old={p,time,close?std::min(6,old.hits+1):obs.hits};
            }
        }
        // At 30 fps a solid path can survive two missed observations.
        // Re-check against the current frame before reusing a held curve.
        for(int k=0;k<2;++k)if(side[k].hits && side[k].seen!=time){
            stopAtRoadEnd(side[k].line,k?1:-1,gray,out);
            if(!side[k].line.support)side[k]={};
        }
        bool aligned=side[0].hits>=2 && side[1].hits>=2 && compatible(side[0].line,side[1].line,w,h);
        LaneCurve::Style appearance[2]={LaneCurve::Unknown,LaneCurve::Unknown};
        for(int k=0;k<2;k++)if(side[k].hits>=2){
            // Vote only with fresh paint, never with an extended or held ribbon.
            appearance[k]=typeObservation[k].support?
                classify(k,typeObservation[k],side[k].line,out,gray,tracks,w,h,time):meaning[k].value;
        }
        for(int k=0;k<2;k++){
            const auto& obs=side[k];const auto& p=obs.line;float row=.86f*h;
            bool measured=obs.hits>=3 && p.support && p.knots.size()>=2 &&
                (obs.seen==time || advanced[k]) && p.top<=row && p.bottom>=row;
            float distance=measured?(k?1.f:-1.f)*(p.at(row)-referenceX*w)/w:0;
            departure.observe(k,measured,distance,time);
        }
        float clearance[2]={-2,-2};
        this->pair=aligned;
        if(centering && aligned){
            float y=std::min({side[0].line.bottom,side[1].line.bottom,.88f*h});
            float a=side[0].line.at(y),b=side[1].line.at(y),width=b-a;
            float camera=std::clamp(referenceX,.15f,.85f)*w;
            if(width>.12f*w){
                clearance[0]=std::clamp(2*(camera-a)/width,0.f,1.f);
                clearance[1]=std::clamp(2*(b-camera)/width,0.f,1.f);
            }
        }
        // Both rendered tips stop at the same measured depth. Do not extend an
        // uncertain far tip independently into the sky or the opposite lane.
        float sharedTop=aligned?std::max(side[0].line.top,side[1].line.top):0;
        LaneCurve displayPath[2]={side[0].line,side[1].line};
        if(aligned)LaneDisplay::coupleTips(displayPath[0],displayPath[1],h,horizon);
        select(tracks,w,h,time);
        float proximity=-1;
        for(const auto& t:tracks)if(t.id==lead && displayed(t,displayFlags))
            proximity=std::clamp((t.box.height/h-.17f)/.30f,0.f,1.f);
        int count=0;
        for(int k=0;k<2;++k){
            const auto& obs=side[k];const auto& p=obs.line;
            bool primary=obs.hits>=2 && time-obs.seen<=(advanced[k]?900:85);
            if(primary){
                if(obs.seen==time && obs.hits>=3)anchor[k]={p.offset,time};
                ++count;
                if(obs.seen==time || advanced[k] || p.style==LaneCurve::Solid){
                    ++visibleCount;dashCount+=p.style==LaneCurve::Dashed;
                    if(render)LaneDisplay::draw(out,displayPath[k],occluders,w,h,k?1:-1,std::max(sharedTop,(aligned?.485f:.57f)*h),
                                               appearance[k],centering?clearance[k]:-1.f,horizon,departure.opacity(k,time),proximity);
                }
            }
            if(!adjacent)continue;
            for(auto& extra:series[k]){
                const auto& q=extra.line;
                if(extra.seen!=time || extra.hits<(!q.curb && substantial(q,h)?2:3))continue;
                if(primary && (q.offset<=p.offset+.082f || distance(p,q,w,h)<.06f))continue;
                if(!primary && q.offset<.45f && !(anchor[k].seen>=0 && time-anchor[k].seen<=490 &&
                    q.offset>anchor[k].offset+.125f))continue;
                if(q.roadScore<.62f || q.bottom<.69f*h)continue;
                float limit=.54f*h;
                if(primary){
                    float near=std::min(p.bottom,q.bottom),far=std::max(p.top,q.top);
                    if(near-far>.034f*h){
                        float sign=k?1.f:-1.f;
                        float gap=sign*(q.at(near)-p.at(near)),dist=sign*(q.at(far)-p.at(far));
                        if(gap<.05f*w || gap<dist+.015f*w)continue;
                        float convergence=near-gap*(near-far)/(gap-dist);
                        if(convergence<.26f*h || convergence>.79f*h)continue;
                        limit=std::max(limit,convergence+.016f*h);
                    }else if(q.offset-p.offset<.16f || q.roadScore<.76f)continue;
                }
                if(q.bottom-limit<.022f*h || q.slope<.21f)continue;
                ++visibleCount;dashCount+=q.style==LaneCurve::Dashed;
                if(render)renderAdjacent(out,q,occluders,w,h,limit);
            }
        }
        for(int k=0;k<2;k++)followable[k]=side[k].hits && (side[k].seen==time || advanced[k]);
        return count;
    }
};
} // namespace rv
