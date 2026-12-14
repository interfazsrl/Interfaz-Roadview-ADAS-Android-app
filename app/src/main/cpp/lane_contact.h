#pragma once
#include "curve.h"
namespace rv {
// Current-frame paint contact, limited to the far field. Missing paint does
// not pull a point towards a fixed vanishing point or a neighbouring stripe.
class LaneContact {
public:
    static void refine(LaneCurve& path,const cv::Mat& gray,const vector<Track>& tracks,float horizon){
        if(path.curb || path.support<5 || path.knots.size()<2)return;
        const int w=gray.cols,h=gray.rows;
        float anchor=std::min(.77f*h,path.top+.48f*(path.bottom-path.top));
        float top=std::max(path.top,horizon*h+4);
        if(anchor-top<8)return;
        struct Sample {Point p;bool measured;};vector<Sample> samples;
        int step=std::max(2,h/180),radius=std::max(3,cvRound(w*.009f));
        float highest=anchor,lastOffset=0;
        for(int y=cvFloor(anchor);y>=cvCeil(top);y-=step){
            float expected=path.at(float(y));float best=-1,found=expected;
            if(y<2 || y>=h-2)continue;
            auto value=[&](int x){return (gray.at<uchar>(y-1,x)+2.f*gray.at<uchar>(y,x)+gray.at<uchar>(y+1,x))*.25f;};
            int begin=std::max(radius+4,cvRound(expected)-radius),end=std::min(w-radius-5,cvRound(expected)+radius);
            for(int x=begin;x<=end;x++){
                if(occluded(float(x),y,tracks))continue;
                float core=value(x);
                if(core<80)continue;
                int a=x,b=x;
                while(a>x-radius && value(a-1)>core-14)--a;
                while(b<x+radius && value(b+1)>core-14)++b;
                int width=b-a+1;
                if(width>radius*1.6f || a<3 || b>w-4)continue;
                float l=(value(a-2)+value(a-3))*.5f,r=(value(b+2)+value(b+3))*.5f;
                float contrast=core-std::max(l,r),center=(a+b)*.5f;
                if(contrast<12 || std::abs(l-r)>45 || std::abs(center-expected)>radius)continue;
                float score=contrast-2.8f*std::abs(center-expected)-1.4f*std::abs(center-expected-lastOffset);
                if(score>best){best=score;found=center;}
            }
            bool measured=best>8;
            if(measured){highest=y;lastOffset=found-expected;}
            samples.push_back({{measured?found:expected,float(y)},measured});
        }
        int confirmed=0;for(auto& s:samples)confirmed+=s.measured;
        if(confirmed<4)return;
        // End at the highest supported paint. A short gap is retained, but a
        // historical tip cannot climb beyond the current image evidence.
        float supported=highest;
        for(auto run:path.strokes)supported=std::min(supported,run.second);
        float stop=std::max(top,supported-std::min(6.f,.016f*h));
        vector<Point> knots;
        for(auto p:path.knots)if(p.y>anchor)knots.push_back(p);
        for(auto& s:samples)if(s.p.y>=stop)knots.push_back(s.p);
        if(knots.size()<2)return;
        path.top=knots.back().y;path.knots=std::move(knots);
    }
};
}
