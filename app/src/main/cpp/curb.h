#pragma once
#include "curve.h"

namespace rv {
// Trace a raised road edge from the contact on the pavement side.
// A fence above a sidewalk is not the contact. Require an asphalt apron,
// persistent material change beyond the lip and converging near-field support.
class CurbPaths {
public:
    // Bare shoulders can have no vertical lip. Follow a sustained transition
    // from a smooth asphalt apron to vegetation or textured gravel.
    static LaneCurve shoulder(const cv::Mat& gray,const cv::Mat& rgba,
                              const vector<Track>& tracks,int sign){
        const int w=gray.cols,h=gray.rows;
        if(w<400 || h<185)return {};
        int step=std::max(2,h/120);
        vector<Point> points;
        float rate=0;
        for(int y=int(h*.96f);y>h*.59f;y-=step){
            auto row=gray.ptr(y);
            auto rgb=rgba.ptr<cv::Vec4b>(y*rgba.rows/h);
            const int d=std::max(2,cvRound(w*(.003f+.014f*(float(y)/h-.6f))));
            int begin=w/12,end=w/2-9*d;
            float expected=0;
            if(!points.empty()){
                float gap=points.back().y-y;
                if(gap>.055f*h)break;
                expected=sign*(points.back().x-w/2)-rate*gap;
                float tolerance=points.size()==1?4*gap+2:.013f*w+.55f*gap;
                begin=std::max(begin,cvFloor(expected-tolerance));
                end=std::min(end,cvCeil(expected+tolerance));
            }
            int best=-1;
            float score=0;
            for(int i=begin;i<end;++i){
                int x=w/2+sign*i;
                auto v=[&](int off){return int(row[x+off*sign]);};
                if(std::abs(v(-d)-v(d))<12)continue;
                int base=v(-2*d),lo=base,hi=base;
                if(base<38 || base>205)continue;
                int greens=0,rough=0,different=0;
                for(int j=1;j<=7;++j){
                    int inner=v(-j*d);
                    lo=std::min(lo,inner);hi=std::max(hi,inner);
                    int u=j*d;
                    auto c=rgb[(x+sign*u)*rgba.cols/w];
                    greens+=int(c[1])>c[0]+5 && int(c[1])>c[2]+9;
                    rough+=std::abs(v(u-1)-v(u+1))>=8;
                    different+=std::abs(v(u)-base)>15;
                }
                if(hi-lo>24 || different<5 || (greens<5 && rough<4))continue;
                auto in=rgb[(x-sign*4*d)*rgba.cols/w];
                if(std::max({in[0],in[1],in[2]})-std::min({in[0],in[1],in[2]})>37)continue;
                if(occluded(x,y,tracks))continue;
                float cost=points.empty()?0:.9f*std::abs(i-expected);
                float q=std::min(50,std::abs(v(-d)-v(d)))+greens*2-(hi-lo)*.5f-cost;
                if(q>score){best=x;score=q;}
            }
            if(best<0)continue;
            if(!points.empty()){
                float dy=points.back().y-y;
                float local=sign*(points.back().x-best)/dy;
                if(local<-.4f || local>4.7f)continue;
                rate=points.size()==1?local:.72f*rate+.28f*local;
            }
            points.emplace_back(float(best),float(y));
        }
        if(points.size()<12)return {};
        float low=points.front().y,high=points.back().y,span=low-high;
        if(low<.76f*h || span<.13f*h || points.size()*step<.65f*span)return {};
        float slope=sign*(points.front().x-points.back().x)*h/(span*w);
        if(slope<.38f || slope>2.9f)return {};
        float offset=sign*(points.front().x/w-.5f)+slope*(.9f-low/h);
        float horizon=.9f-offset/slope;
        if(offset<.145f || offset>.79f || horizon<.32f || horizon>.73f)return {};
        LaneCurve out;
        out.curb=true;out.style=LaneCurve::Solid;out.roadScore=.82f;
        out.top=high;out.bottom=low;out.offset=offset;out.slope=slope;
        out.strength=out.support=int(points.size());
        out.strokes={{low,high}};
        for(size_t i=0;i<points.size();i+=3){
            Point q=points[i];
            if(i && i+1<points.size())q.x=(points[i-1].x+2*q.x+points[i+1].x)*.25f;
            out.knots.push_back(q);
        }
        if(out.knots.back().y>high)out.knots.push_back(points.back());
        return out;
    }

    static LaneCurve find(const cv::Mat& gray,const cv::Mat& rgba,
                          const vector<Track>& tracks,int sign){
        const int w=gray.cols,h=gray.rows;
        const float unit=w/640.f;
        if(w<400 || h<185)return {};
        const int step=std::max(2,h/135);
        struct Edge{Point p;float score;int prev=-1,hits=1;float slope=0;};
        vector<Edge> edges;
        edges.reserve(120);
        for(int y=int(.971f*h);y>h*.635f;y-=step){
            const auto* row=gray.ptr(y);
            const auto* rgb=rgba.ptr<cv::Vec4b>(y*rgba.rows/h);
            const int d=std::max(2,cvRound(unit*(2.6f+9*(float(y)/h-.68f))));
            int accepted=0;
            for(int i=w/14;i<w/2-8*d;++i){
                int x=w/2+sign*i;
                auto v=[&](int u){return int(row[x+sign*u]);};
                int base=v(-d);
                if(base<39 || base>197 || std::abs(v(2)-base)<23)continue;
                int rise=(v(2)+v(1)-v(-1)-v(-2))/2;
                if(std::abs(rise)<14 || std::abs(v(1)-v(-1))<8)continue;
                auto lip=rgb[(x+sign*2*d)*rgba.cols/w];
                if(std::max({lip[0],lip[1],lip[2]})-std::min({lip[0],lip[1],lip[2]})>47 ||
                   int(lip[1])>std::max(lip[0],lip[2])+6)continue;
                // A dark strip of grass is not a raised lip. A dark contact
                // needs a visible lighter concrete face on the outside.
                if(rise<0 && std::max(v(3*d),v(4*d))<base+12)continue;
                int lo=base,hi=base;
                for(int j=2;j<=7;j++){lo=std::min(lo,v(-j*d));hi=std::max(hi,v(-j*d));}
                if(hi-lo>29)continue;
                auto c=rgb[(x-sign*3*d)*rgba.cols/w];
                if(std::max({c[0],c[1],c[2]})-std::min({c[0],c[1],c[2]})>40)continue;
                // Do not turn narrow reflective lines or rail grooves into curbs.
                int outward=0;
                for(int j=1;j<=6;j++)outward+=(rise>0?v(j*d)-hi:lo-v(j*d))>14;
                if(rise>0 && (outward<3 || v(2*d)-hi<17))continue;
                if(rise<0 && (v(d)>lo-16 || v(2*d)>lo-10))continue;
                if(std::abs(v(d)-v(2*d))>37 || occluded(x,y,tracks))continue;
                // A wide white stripe with two similar asphalt shoulders is paint.
                if(std::abs(v(6*d)-base)<14 && std::abs(v(7*d)-base)<14 &&
                   std::abs(v(5*d)-base)<17)continue;
                float value=.75f+.08f*outward-.01f*(hi-lo);
                Edge hit{{float(x),float(y)},value};
                for(int j=int(edges.size())-1;j>=0;j--){
                    auto& old=edges[j];float dy=old.p.y-y;
                    if(dy>h*.039f)break;
                    if(dy<=0)continue;
                    float slope=sign*(old.p.x-x)/dy*h/w;
                    if(slope<.26f || slope>3.8f)continue;
                    if(old.hits>1 && std::abs(slope-old.slope)>.19f+2.8f*h/(dy*w))continue;
                    float score=value+old.score-.27f*(dy/step-1);
                    if(score>hit.score){
                        hit.prev=j;hit.hits=old.hits+1;hit.score=score;
                        hit.slope=old.hits>1?.75f*old.slope+.25f*slope:slope;
                    }
                }
                edges.push_back(hit);i+=d;
                if(++accepted>=10)break;
            }
        }
        LaneCurve best;
        for(int j=0;j<int(edges.size());++j){
            if(edges[j].score<=std::max(11.f,best.strength) || edges[j].hits<12)continue;
            vector<Point> pts;
            for(int k=j;k>=0;k=edges[k].prev)pts.push_back(edges[k].p);
            float low=pts.back().y,high=pts.front().y,span=low-high;
            if(low<.792f*h || span<.104f*h || step*pts.size()<span*.55f)continue;
            float slope=sign*(pts.back().x-pts.front().x)*h/(span*w);
            float offset=sign*(pts.back().x/w-.5f)+slope*(.90f-low/h);
            if(offset<.128f || offset>1.18f || slope<.40f)continue;
            float cross=.9f-offset/slope;
            if(cross<.38f || cross>.762f)continue;
            float deviation=0;
            for(auto v:pts)deviation=std::max(deviation,std::abs(v.x-pts.back().x+sign*slope*w/h*(low-v.y)));
            if(deviation>.012f*w)continue;
            LaneCurve out;
            out.curb=true;out.style=LaneCurve::Solid;out.roadScore=.84f;
            out.strength=edges[j].score;out.support=int(pts.size());
            out.top=high;out.bottom=low;out.slope=slope;out.offset=offset;
            out.strokes={{low,high}};
            for(int k=int(pts.size())-1;k>=0;k-=3){
                Point v=pts[k];
                if(k>0 && k+1<int(pts.size()))v=(v+pts[k-1]+pts[k+1])/3.f;
                out.knots.push_back(v);
            }
            if(out.knots.back().y>high)out.knots.push_back(pts.front());
            best=std::move(out);
        }
        if(best.support && best.bottom-best.top>.29f*h)return best;
        LaneCurve arc=relief(gray,rgba,tracks,sign);
        if(!best.support)return arc;
        if(arc.support && arc.bottom-arc.top>best.bottom-best.top+.025f*h){
            float y=std::min(arc.bottom,best.bottom);
            if(y>std::max(arc.top,best.top) && std::abs(arc.at(y)-best.at(y))<.025f*w)return arc;
        }
        return best;
    }
    // A concrete lip can have a very dark face or a sunlit top. Require a
    // low-texture asphalt apron, a coherent profile across the contact and
    // a second change or a persistent material change beyond. No paint needed.
    static LaneCurve relief(const cv::Mat& gray,const cv::Mat& rgba,const vector<Track>& tracks,int sign){
        const int w=gray.cols,h=gray.rows,step=std::max(2,h/155);
        const float unit=w/640.f;
        struct Edge{Point p;float score,rate;int prev,count,mode;};
        vector<Edge> candidates;
        candidates.reserve(180);
        for(int y=int(.966f*h);y>=.56f*h;y-=step){
            const uchar* row=gray.ptr(y);
            const auto* rgb=rgba.ptr<cv::Vec4b>(y*rgba.rows/h);
            int d=std::max(2,cvRound(unit*(2+8*(float(y)/h-.59f))));
            int end=w/2-8*d-3,found=0;
            // Search across the image centre only in the distance. An inside
            // curb in a bend may cross the camera axis above the near field.
            const int first=int(w*std::clamp(.63f*(float(y)/h-.74f),-.115f,.0625f));
            for(int i=first;i<end;i++){
                int x=w/2+sign*i;
                auto v=[&](int a){return int(row[x+sign*a]);};
                int change=v(2)+v(1)-v(-2)-v(-1);
                if(std::abs(change)<25 && !(change>=12 && v(d)-v(-d)>18 && v(2*d)>v(-2*d)+26))continue;
                bool dark=change<0;
                if(!dark && (v(2)<v(-2)+7 || v(d)<v(-d)+15))continue;
                int lo=255,hi=0,sum=0;
                for(int j=4;j<=9;++j){int val=v(-d*j);lo=std::min(lo,val);hi=std::max(hi,val);sum+=val;}
                int base=sum/6;
                if(hi-lo>26 || base<36 || base>191)continue;
                auto col=rgb[(x-sign*6*d)*rgba.cols/w];
                if(std::max({col[0],col[1],col[2]})-std::min({col[0],col[1],col[2]})>41)continue;
                int trough=255,peak=0,where=0,similar=0,lip=0,neutral=0;
                for(int j=1;j<2*d;j++)trough=std::min(trough,v(j));
                if(dark && (base-trough<19 || v(-1)<base-18 || v(-d)<base-14))continue;
                for(int j=1;j<=8;j++){
                    int val=(v(j*d-1)+v(j*d)+v(j*d+1))/3;
                    if(peak<val){peak=val;where=j;}
                    if(j>=5 && std::abs(val-base)<11)similar++;
                    if(val>=base+13)lip++;
                    auto c=rgb[(x+sign*j*d)*rgba.cols/w];
                    if(std::max({c[0],c[1],c[2]})-std::min({c[0],c[1],c[2]})<55 &&
                       int(c[1])<=std::max(c[0],c[2])+9)++neutral;
                }
                if(neutral<5 || similar>=3)continue;
                // A curb in a tight turn can have a long near-black face.
                // Only extend the search after observing real relief.
                if(dark && base-trough>=35 && (peak<base+11 || lip<2)){
                    int beyond=std::min(13,(w/2-i-2)/d);
                    for(int j=9;j<=beyond;j++){
                        int val=(v(j*d-1)+v(j*d)+v(j*d+1))/3;
                        auto c=rgb[(x+sign*j*d)*rgba.cols/w];
                        if(std::max({c[0],c[1],c[2]})-std::min({c[0],c[1],c[2]})>47)break;
                        if(peak<val){peak=val;where=j;}
                        if(val>=base+13)lip++;
                    }
                }
                if(dark){
                    if(peak<base+11 || peak-trough<37 || where<2 || lip<2)continue;
                    if(std::max(v(1),v(2))>base-9 || v(-2)>base+65)continue;
                }else{
                    if(peak<base+27 || lip<4 || v(-1)>base+55 || v(-d)<base-11)continue;
                    // Reject isolated paint on dark asphalt, including reflective rails.
                    if(v(6*d)<base+9 && v(7*d)<base+10 && v(8*d)<base+10)continue;
                    if(v(2*d)<base+13 || v(3*d)<base+10 || v(4*d)<base+6)continue;
                }
                if(occluded(x,y,tracks))continue;
                float quality=1.f+.075f*lip-.008f*(hi-lo)+.16f*dark;
                Edge current{{float(x),float(y)},quality,0,-1,1,int(dark)};
                for(int j=int(candidates.size())-1;j>=0;--j){
                    const auto& old=candidates[j];
                    float dy=old.p.y-y;
                    if(dy>.04f*h)break;
                    if(dy<=0 || old.mode!=int(dark))continue;
                    float rate=sign*(old.p.x-x)*h/(w*dy);
                    if(rate<0 || rate>4.35f)continue;
                    float bend=old.count>1?std::abs(rate-old.rate):0;
                    if(bend>.42f+2.6f*unit/dy)continue;
                    float total=old.score+quality-.21f*(dy/step-1)-.24f*bend;
                    if(total<=current.score)continue;
                    current.prev=j;current.score=total;current.count=old.count+1;
                    current.rate=old.count>1?.68f*old.rate+.32f*rate:rate;
                }
                candidates.push_back(current);
                i+=std::max(2,d-1);
                if(++found>=10)break;
            }
        }
        LaneCurve best;
        for(int k=int(candidates.size())-1;k>=0;--k){
            auto& last=candidates[k];
            if(last.count<12 || last.score<std::max(14.f,best.strength))continue;
            vector<Point> pts;
            for(int j=k;j>=0;j=candidates[j].prev)pts.push_back(candidates[j].p);
            float top=pts.front().y,bottom=pts.back().y,span=bottom-top;
            if(bottom<.765f*h || span<.097f*h || step*pts.size()<span*.53f)continue;
            float slope=sign*(pts.back().x-pts.front().x)*h/(w*span);
            float offset=sign*(pts.back().x/w-.5f)+slope*(.90f-bottom/h);
            if(offset<.164f || offset>.98f || slope<.26f)continue;
            if(!last.mode && span<.155f*h)continue;
            // Estimate the vanishing direction from a near tangent on long
            // arcs. A chord across the whole arc underestimates convergence.
            float rateNear=slope;
            if(span>.20f*h){
                const auto& near=pts[pts.size()-1-std::min(size_t(pts.size()/3),size_t(12))];
                rateNear=sign*(pts.back().x-near.x)*h/((bottom-near.y)*w);
            }
            float rateCheck=std::max(slope,rateNear);
            if(rateCheck<.405f || .9f-offset/rateCheck<.32f || .9f-offset/slope>.776f)continue;
            // Reject zigzags by fitting overlapping chords. A real bend can
            // deviate strongly from the single chord connecting its endpoints.
            bool rough=false;
            float previous=-1;
            for(size_t i=0;i+6<pts.size();i+=3){
                auto a=pts[i],b=pts[std::min(i+7,pts.size()-1)];
                float dx=(b.x-a.x)/(b.y-a.y);
                float rate=dx*sign*h/w;
                if(previous>=0 && std::abs(previous-rate)>.58f){rough=true;break;}
                previous=rate;
                for(size_t j=i+1;j<i+7 && j<pts.size();++j)
                    if(std::abs(pts[j].x-a.x-dx*(pts[j].y-a.y))>unit*(3.3f+.65f*rate)){rough=true;break;}
                if(rough)break;
            }
            if(rough)continue;
            LaneCurve line;
            line.curb=true;line.style=LaneCurve::Solid;line.roadScore=.82f;
            line.strength=last.score;line.support=int(pts.size());line.top=top;line.bottom=bottom;
            line.offset=offset;line.slope=slope;line.strokes={{bottom,top}};
            for(int i=int(pts.size())-1;i>=0;i-=3){
                auto p=pts[i];
                if(i>0 && i+1<int(pts.size())){
                    auto a=pts[i-1],b=pts[i+1];
                    p.x=.5f*p.x+.5f*(a.x+(b.x-a.x)*(p.y-a.y)/(b.y-a.y));
                }
                line.knots.push_back(p);
            }
            if(line.knots.back().y!=top)line.knots.push_back(pts.front());
            best=std::move(line);
        }
        return best;
    }
};
} // namespace rv
