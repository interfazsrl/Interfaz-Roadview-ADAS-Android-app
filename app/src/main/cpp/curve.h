#pragma once
#include "tracker.h"
#include "lane_weights.h"

namespace rv {
// Knots are measured in the tracking image, ordered from near to far.
struct LaneCurve {
    vector<Point> knots;
    // Pairs of near and far rows supported by actual paint.
    vector<std::pair<float,float>> strokes;
    enum Style {Unknown,Solid,Dashed} style=Unknown;
    float offset=0,slope=0,roadScore=0;
    bool curb=false;
    bool insideStroke(float y) const{
        for(auto run:strokes)if(y<=run.first && y>=run.second)return true;
        return false;
    }
    float top=0,bottom=0,strength=0;
    int support=0;
    float at(float y) const {
        if(knots.size()<2)return 0;
        auto i=std::lower_bound(knots.begin(),knots.end(),y,[](Point p,float row){return p.y>row;});
        if(i==knots.begin())++i;
        if(i==knots.end())--i;
        auto a=*(i-1),b=*i;
        return a.x+(y-a.y)*(b.x-a.x)/(b.y-a.y);
    }
};
struct LaneHistory {LaneCurve line; int64_t seen=-1;int hits=0;};
inline bool occluded(float x,int y,const vector<Track>& tracks){
    for(const auto& t:tracks)if(t.visible && t.box.contains(Point(x,y)))return true;
    return false;
}
class PaintPaths {
    struct Stripe {float x,y,width,q,leftRoad,rightRoad,pavement;};
    std::array<float,10> features(const Stripe& p,int sign)const{
        float inside=sign<0?p.rightRoad:p.leftRoad,outside=sign<0?p.leftRoad:p.rightRoad;
        float depth=std::max(.035f,p.y/h-.5f);
        float width=std::min(2.f,p.width/(w*(.009f+.084f*depth)));
        return {1.f,p.q,inside,outside,width,width*width,p.q*inside,p.pavement,std::min(inside,outside),p.pavement*p.q};
    }
    struct Link {float score=0,run=0,slope=0;int prev=-1,count=0;};
    vector<Stripe> paint;
    int w,h,step;
    // White paint has a bright core with darker shoulders. A tree or rail has
    // texture and color on the road-facing side. Test both sides independently.
    static float road(const uchar* row,int x,int delta,int limit,int reference){
        int lo=255,hi=0,p=x,dev=0;
        for(int i=0;i<6;i++){
            if(p<0 || p>=limit)return 0;
            int a=row[p];lo=std::min(lo,a);hi=std::max(hi,a);
            dev+=std::abs(a-reference);p+=delta;
        }
        return std::clamp(1.25f-(hi-lo)/60.f-dev/380.f,0.f,1.f);
    }
    // A stripe needs to sit on the road. Sample the shoulders beyond
    // the edge kernel to reject rails, painted posts and window trim.
    float surface(const uchar* row,const cv::Vec4b* rgb,int cols,int a,int b,int l,int r,int y)const{
        float s=0; int n=0;
        int stride=std::max(2,int((float(y)/h-.38f)*w*.014f));
        for(int dir:{-1,1}){
            int ref=dir<0?l:r;
            float ok=0;int valid=0;
            for(int i=0;i<5;++i){
                int x=(dir<0?a:b)+dir*(4+i*stride);
                if(x<0 || x>=w)break;
                auto c=rgb[x*cols/w];
                int chroma=std::max({c[0],c[1],c[2]})-std::min({c[0],c[1],c[2]});
                float dev=std::max(0,std::abs(row[x]-ref)-9)/26.f;
                ok+=std::max(0.f,1.f-dev-std::max(0,chroma-34)/37.f);valid++;
            }
            if(valid>=2){s+=ok/valid;n++;}
        }
        return n?s/n*std::clamp(1.16f-std::abs(l-r)/100.f,.18f,1.f):0;
    }
    void scan(const cv::Mat& gray,const cv::Mat& color,const vector<Track>& tracks) {
        w=gray.cols;h=gray.rows;step=std::max(2,h/162);paint.clear();
        for(int y=int(h*.972f);y>int(h*.475f);y-=step){
            const uchar* row=gray.ptr(y);
            const auto* rgb=color.ptr<cv::Vec4b>(y*color.rows/h);
            int widest=std::clamp(int(w*(.011f+.141f*(float(y)/h-.48f))),6,55);
            int left=-1,rise=0;
            for(int x=5;x<w-6;++x){
                int diff=row[x]+row[x+1]-row[x-1]-row[x-2];
                int edgeThreshold=row[x]>110?16:21;
                if(diff>=edgeThreshold && (left<0 || x-left>widest || diff>rise || row[x-1]<row[left-1])){
                    left=x;rise=diff;continue;
                }
                if(left<0 || diff>-edgeThreshold || x-left<2)continue;
                int a=left;left=-1;
                if(x-a>widest)continue;
                if(row[x+2]-row[x-1]<diff/2)++x;
                // Downsampled/defocused white paint can have a multi-pixel
                // falling edge. Follow its short descent to the road shoulder
                // rather than measuring the shoulder inside the bright stripe.
                int endFall=std::min({x+8,w-6,a+widest}),floor=255;
                for(int j=x;j<=endFall;j++)floor=std::min(floor,int(row[j]));
                for(int j=x;j<=endFall;j++){
                    int lo=std::min({int(row[j]),int(row[j+1]),int(row[j+2])});
                    int hi=std::max({int(row[j]),int(row[j+1]),int(row[j+2])});
                    if(row[j]<=floor+4 && hi-lo<=8){x=j;break;}
                }
                // A close double stripe can share a bright inner shoulder. Treat the
                // painted pair as one boundary only when both bands are wide,
                // white, and separated by a shallow (not black) trough.
                if(x-a>=3 && row[(a+x)/2]>175 && x+5<w){
                    int peak=row[(a+x)/2],d=x-a;
                    int end=std::min(w-5,a+widest),low=255;
                    for(int j=x;j<end && j<=x+d+3;++j){
                        low=std::min(low,int(row[j]));
                        if(low<row[a-3]-5 || low<85)break;
                        if(row[j]<peak-30 || row[j]<low+22)continue;
                        int k=j;
                        while(k<end && row[k]>low+15)++k;
                        if(k-j>=std::max(2,d/2) && k-j<=d*2 && row[k]<peak-30)x=k;
                        break;
                    }
                }
                int mid=(a+x)/2;
                int l=(row[a-4]+row[a-3]+row[a-2])/3;
                int r=(row[x+1]+row[x+2]+row[x+3])/3;
                int m=(row[mid]+row[(a+mid)/2]+row[(x+mid)/2])/3;
                int contrast=m-std::max(l,r);
#ifdef ROADVIEW_PAINT_QA
                if(mid>150 && mid<290 && y>245 && y<285)
                    fprintf(stderr,"stripe x=%d y=%d width=%d m=%d l=%d r=%d contrast=%d\n",mid,y,x-a,m,l,r,contrast);
#endif
                bool weakPaint=contrast<17;
                if(m<78 || contrast<12 || (weakPaint && m<110) || std::abs(l-r)>std::max(48,contrast*2))continue;
                const auto c=rgb[mid*color.cols/w];
                if(std::abs(c[0]-c[1])>45 || c[1]+34<c[2] || c[1]<65 || c[0]+24<c[1])continue;
                // Specular rail heads sit beside a dark flangeway. Paint normally
                // falls back to road luminance on both shoulders.
                if(x-a<=std::max(6,w/75) && a>=8 && x+8<w){
                    int dark=255;
                    for(int i=0;i<4;i++)dark=std::min({dark,int(row[a-i-1]),int(row[x+i])});
                    int floor=std::min((row[a-8]+row[a-7])/2,(row[x+7]+row[x+8])/2);
                    if(dark+22<floor || (dark+12<floor && m<floor+45))continue;
                }
                int delta=std::max(1,(x-a)/6);
                float lRoad=road(row,a-3,-delta,w,l),rRoad=road(row,x+3,delta,w,r);
                if(std::max(lRoad,rRoad)<.34f || occluded(mid,y,tracks))continue;
                float q=std::clamp((contrast-10)/50.f,.2f,1.f);
                float pavement=surface(row,rgb,color.cols,a,x,l,r,y);
                // Faint paint needs smooth pavement on both sides; do not lower
                // acceptance for rail grooves, textured grass or dark cracks.
                if(weakPaint && (std::min(lRoad,rRoad)<.60f || pavement<.65f))continue;
                paint.push_back({.5f*(a+x-1),float(y),float(x-a),q,lRoad,rRoad,pavement});
#ifdef ROADVIEW_PAINT_QA
                if(mid>150 && mid<290 && y>245 && y<285){auto v=paint.back();fprintf(stderr,"ACCEPT width=%.1f roads=%.2f/%.2f surface=%.2f\n",v.width,v.leftRoad,v.rightRoad,v.pavement);}
#endif
            }
        }
    }
    // Several wide bright bars at the same depth and regular intervals
    // indicate a crosswalk. Never use those rows to choose a lead.
    bool crossingBars(const cv::Mat& gray){
        crosswalkFar=crosswalkNear=-1;
        int rows=0,prev=0;float near=-1;
        for(size_t first=0;first<paint.size();){
            size_t end=first+1;
            while(end<paint.size() && paint[first].y==paint[end].y)++end;
            float y=paint[first].y;
            if(y<h*.645f)break;
            bool periodic=false;
            float minWidth=w*(.012f+.033f*(y/h-.65f));
            for(size_t i=first;i+3<end && !periodic;++i){
                const auto& a=paint[i];
                if(a.width<minWidth)continue;
                for(size_t j=i+1;j+2<end && !periodic;++j){
                    float gap=paint[j].x-a.x,unit=a.width;
                    if(gap>3.45f*unit || gap>.163f*w)break;
                    if(gap<1.28f*unit || gap<.035f*w || std::abs(paint[j].width-unit)>.5f*unit)continue;
                    int n=2;float last=paint[j].x;
                    for(size_t k=j+1;k<end;k++){
                        if(paint[k].x-last>1.36f*gap)break;
                        if(paint[k].x-last<.66f*gap || std::abs(paint[k].width-unit)>.54f*unit)continue;
                        last=paint[k].x;
                        if(++n>=4 && a.x<.55f*w && last>.45f*w){periodic=true;break;}
                    }
                }
            }
            // Worn bars may fall below the stripe threshold. In a regular
            // run, test weaker alternating regions on the raw road pixels.
            if(!periodic && y>h*.70f && end-first>=2){
                auto lum=gray.ptr(int(y));
                for(size_t i=first;i<end && !periodic;++i){
                    if(paint[i].width<minWidth)continue;
                    for(int dir:{-1,1})for(int g=int(w*.043f);g<=w*.134f;g+=3){
                        if(g<paint[i].width*1.42f || g>paint[i].width*3.7f)continue;
                        int x=cvRound(paint[i].x);
                        int last=x+dir*3*g;
                        if(std::min(x,last)<g/6 || std::max(x,last)+g/6>=w ||
                           std::min(x,last)>.55f*w || std::max(x,last)<.45f*w)continue;
                        auto value=[&](int u){return (lum[u-g/7]+lum[u]+lum[u+g/7])/3;};
                        int hi=value(x),lo=0;
                        for(int k=1;k<=3;k++){
                            hi=std::min(hi,value(x+dir*k*g));lo=std::max(lo,value(x+dir*(k*g-g/2)));
                        }
                        if(hi>lo+12){periodic=true;break;}
                    }
                }
            }
            if(periodic){
                if(!rows || prev-y>step*4){rows=1;near=y;}else rows++;prev=int(y);
                if(rows>=5 && near/h>crosswalkNear){crosswalkNear=near/h;crosswalkFar=y/h;}
                else if(rows>=5 && near/h==crosswalkNear)crosswalkFar=y/h;
            }
            first=end;
        }
        return crosswalkFar>=0;
    }
    // Weighted spatial fits over overlapping windows. Only interpolate between
    // confirmed samples. A distant segment may turn back across the image.
    LaneCurve curve(const vector<Stripe>& path,float merit) const {
        LaneCurve out;
        out.top=path.back().y;out.bottom=path.front().y;
        out.support=int(path.size());out.strength=merit;
        float start=path.front().y,prev=start;
        for(auto& p:path){
            if(prev-p.y>step*3){
                if(start-prev>=step)out.strokes.emplace_back(start+1,prev-1);
                start=p.y;
            }
            prev=p.y;out.roadScore+=p.pavement;
        }
        if(start-prev>=step)out.strokes.emplace_back(start+1,prev-1);
        out.roadScore/=path.size();
        float ink=0;
        for(auto run:out.strokes)ink+=run.first-run.second;
        int breaks=0;
        for(int i=1;i<int(out.strokes.size());++i){
            auto a=out.strokes[i-1],b=out.strokes[i];
            if(a.second-b.first>=.026f*h && a.first-a.second>=step*2 && b.first-b.second>=step*2)++breaks;
        }
        if(breaks && ink<.92f*(out.bottom-out.top))out.style=LaneCurve::Dashed;
        else if(out.bottom-out.top>.14f*h && ink>.93f*(out.bottom-out.top))out.style=LaneCurve::Solid;
        const float radius=std::max(8.f,.042f*h);
        for(int i=0;i<int(path.size());i+=2){
            const auto& v=path[i];
            float sw=0,sx=0,sy=0,syy=0,sxy=0;
            for(auto p:path){
                float dy=p.y-v.y;
                if(std::abs(dy)>radius)continue;
                float a=1-dy*dy/(radius*radius),q=a*a*(.5f+p.q);
                sw+=q;sx+=q*p.x;sy+=q*dy;syy+=q*dy*dy;sxy+=q*dy*p.x;
            }
            float d=sw*syy-sy*sy;
            float x=d>1?(sx*syy-sy*sxy)/d:v.x;
            out.knots.push_back({std::clamp(x,v.x-2.f,v.x+2.f),v.y});
        }
        if(out.knots.back().y!=out.top)out.knots.push_back({path.back().x,out.top});
        return out;
    }
public:
    bool crosswalk=false;
    float crosswalkFar=-1,crosswalkNear=-1;
    void observe(const cv::Mat& gray,const cv::Mat& color,const vector<Track>& tracks){
        scan(gray,color,tracks);
        crosswalk=crossingBars(gray);
    }
#ifdef ROADVIEW_LANE_SAMPLES
    template<class Sink> void forTraining(Sink sample)const{
        for(const auto& p:paint)for(int sign:{-1,1}){
            if(sign*(p.x/w-.50f)<-.23f)continue;
            sample(sign,p.x/w,p.y/h,p.width/w,features(p,sign));
        }
    }
#endif
    vector<LaneCurve> find(int sign,const LaneHistory& old)const{
        if(paint.size()<5)return {};
        vector<Link> best(paint.size());
        float ratio=float(w)/h,unit=w/640.f;
        vector<std::pair<float,int>> candidates;
        for(int i=0;i<int(paint.size());i++){
            auto p=paint[i];
            float smooth=sign<0?p.rightRoad:p.leftRoad;
            if(smooth<.25f || p.pavement<.16f)continue;
            float side=sign*(p.x/w-.50f);
            if(side<-.23f || (p.y>.76f*h && side<.008f))continue;
            float merit=.15f+.38f*p.q+.43f*smooth+.23f*p.pavement;
            if constexpr(laneModelEnabled){
                auto f=features(p,sign);float score=0;
                for(size_t j=0;j<f.size();++j)score+=laneModel[j]*f[j];
                merit*=1.f+std::clamp(.065f*score,-.24f,.18f);
            }
            if(old.hits && p.y>=old.line.top && p.y<=old.line.bottom &&
               std::abs(old.line.at(p.y)-p.x)<.018f*w)merit+=.21f;
            auto& k=best[i];
            if(p.y>=h*.667f && side>.028f && side<.49f){
                k.score=merit;k.count=1;
            }
            for(int j=i-1;j>=0;--j){
                auto q=paint[j];
                float gap=q.y-p.y;
                if(gap>h*.205f)break;
                if(gap<=0 || best[j].count==0)continue;
                auto& prev=best[j];
                float dx=(q.x-p.x)*sign;
                float slope=dx/(gap*ratio);
                if(slope>4.9f || slope< -1.36f)continue;
                if(p.y>h*.737f && slope<-.05f)continue;
                if(prev.count==1 && (gap>step*3 || slope<.01f))continue;
                float penalty=0;
                if(prev.count>=2){
                    float bend=std::abs(prev.slope-slope);
                    const float allow=.27f+1.8f/(gap*ratio)+gap/h*3.8f;
                    if(bend>allow)continue;
                    if(gap>.078f*h && (p.pavement<.63f || q.pavement<.63f ||
                       bend>.20f+2.2f/(gap*ratio) || slope<.025f))continue;
                    penalty=bend*.68f;
                }
                const float widthRatio=(p.width+2)/(q.width+2);
                if(widthRatio>1.85f || (gap<h*.04f && widthRatio<.51f))continue;
                if(gap>3*step && prev.count<3)continue;
                penalty+=.33f*std::abs(widthRatio-1)+.080f*std::max(0.f,gap/step-1);
                float value=prev.score+merit-penalty;
                if(value<=k.score)continue;
                k.score=value;k.count=prev.count+1;k.prev=j;k.run=prev.run+gap;
                k.slope=prev.count>1?.60f*prev.slope+.40f*slope:slope;
            }
            if(k.count>=5 && k.run>.024f*h && k.score>3.7f)candidates.push_back({k.score,i});
        }
        std::sort(candidates.rbegin(),candidates.rend());
        vector<LaneCurve> found;
        vector<unsigned char> taken(paint.size());
        for(auto [merit,id]:candidates){
            if(taken[id])continue;
            vector<Stripe> p;
            for(int j=id;j>=0;j=best[j].prev){
                if(taken[j]){p.clear();break;}
                p.push_back(paint[j]);
            }
            if(p.size()<5)continue;
            std::reverse(p.begin(),p.end());
            while(p.size()>5 && p[p.size()-3].y-p.back().y>h*.051f)p.pop_back();
            float span=p.front().y-p.back().y;
            if(span<h*.024f)continue;
            int lower=0,longest=0,streak=0;
            float widths=0,ground=0,bright=0,rough=0,surface=0,last=0;
            for(auto v:p){
                streak=last-v.y>1.5f*step?1:streak+1;longest=std::max(streak,longest);last=v.y;
                if(v.y>=p.front().y-.33f*span){widths+=v.width;lower++;}
                ground+=sign<0?v.rightRoad:v.leftRoad;
                rough+=std::min(v.leftRoad,v.rightRoad);bright+=v.q;surface+=v.pavement;
            }
            float n=float(p.size()),meanWidth=widths/std::max(1,lower);
            bool clean=rough>n*.67f && ground>n*.75f && surface>n*.69f;
#ifdef ROADVIEW_PAINT_QA
            if(sign<0 && p.front().x>110 && p.front().x<300)
                fprintf(stderr,"candidate x=%.1f y=%.1f span=%.1f n=%.0f width=%.2f ground=%.2f surface=%.2f bright=%.2f longest=%d clean=%d\n",p.front().x,p.front().y,span,n,meanWidth,ground/n,surface/n,bright/n,longest,clean);
#endif
            if(ground<.60f*n || bright<.25f*n || surface<.48f*n || meanWidth<2.65f*unit)continue;
            if(longest<(clean?4:7) || (!clean && (step*n<.50f*span || span<.092f*h)))continue;
            // Estimate the tangent at the near end even on a partially cropped
            // stripe. Average over its support instead of following individual pixels.
            int k=1;
            while(k+1<int(p.size()) && p.front().y-p[k].y<std::max(.035f*h,.37f*span))++k;
            float nearSlope=sign*(p.front().x-p[k].x)/(p.front().y-p[k].y)/ratio;
            if(nearSlope<.105f || nearSlope>4.65f)continue;
            // A polished rail can have no visible groove in the glare.
            // Flag long hairline reflections that stay far narrower than a
            // lane stripe at near range, including the diverging switch rail.
            if(nearSlope>.94f && p.front().y>.775f*h){
                int fine=0,seen=0;
                for(auto sample:p)if(sample.y>.755f*h){
                    float widthFloor=w*(.0046f+.025f*(sample.y/h-.68f));
                    ++seen;fine+=sample.width<widthFloor;
                }
                if(seen>=4 && fine*4>=seen*3 && meanWidth<.0105f*w)continue;
            }
            float anchor=sign*(p.front().x/w-.5f)+nearSlope*(.90f-p.front().y/h);
            float projected=anchor-nearSlope*.29f;
            if(anchor<.036f || anchor>1.35f || projected<-.56f || projected>.20f)continue;
            if(!clean && (anchor<.08f || nearSlope<.18f || surface<.56f*n))continue;
            float crossing=p.front().y/h-sign*(p.front().x/w-.50f)/nearSlope;
            if(span<.088f*h && (crossing<.35f || crossing>.765f || p.front().y<.695f*h))continue;
            // Discard short noisy paths and paths that turn abruptly up a post.
            if(span<.105f*h){
                float maxDev=0;
                for(auto v:p){
                    float expected=p.front().x+(p.back().x-p.front().x)*(p.front().y-v.y)/span;
                    maxDev=std::max(maxDev,std::abs(v.x-expected));
                }
                if(maxDev>.006f*w || meanWidth<3.f*unit)continue;
            }
            auto path=curve(p,merit);
            if(path.strokes.empty())continue;
            path.offset=anchor;path.slope=nearSlope;
            // Keep the strongest chain at each measured position. Two close
            // stripes of a double line are handled as a single boundary here.
            bool duplicate=false;
            for(auto& a:found){
                float y=std::min(path.bottom,a.bottom),end=std::max(path.top,a.top);
                if((y>end && std::abs(a.at(y)-path.at(y))<.036f*w &&
                    std::abs(a.at(.5f*(end+y))-path.at(.5f*(end+y)))<.04f*w) ||
                    std::abs(anchor-a.offset)<.045f)duplicate=true;
            }
            if(duplicate)continue;
            for(int j=id;j>=0;j=best[j].prev)taken[j]=1;
            found.emplace_back(std::move(path));
            if(found.size()>=6)break;
        }
        return found;
    }
};
} // namespace rv
