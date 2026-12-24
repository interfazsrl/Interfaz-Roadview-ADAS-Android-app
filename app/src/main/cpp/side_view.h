#pragma once
#include "detector.h"

namespace rv {
// A downward-facing mirror camera can show the side of a nearby car as a
// strong arc. Re-sample a tilted cylindrical view for the same YOLOX model.
// The main preview and tracker always use the user's original orientation.
class SideView {
    cv::Mat map, panorama;
    cv::Size source;
    int64_t last=-1000;

    static Point project(float u,float v) {
        // Nominal 30 degree downward mount, 160 degree horizontal sweep.
        // Angles here model the optics, not distances from the car.
        const float angle=(u-.5f)*2.8f;
        const float x=std::sin(angle), z=std::cos(angle), y=(v-.5f)*1.6f;
        const float up=.8660254f*y-.5f*z, forward=.5f*y+.8660254f*z;
        const float radius=std::hypot(x,up);
        const float k=radius<1.e-5f?.24f:.24f*std::atan2(radius,forward)/radius;
        return {.5f+k*x,.5f+k*up*(16.f/9)};
    }
    void prepare(cv::Size size) {
        if(size==source)return;
        map.create(360,640,CV_32FC2);
        for(int y=0;y<map.rows;++y){
            auto row=map.ptr<cv::Vec2f>(y);
            for(int x=0;x<map.cols;++x){
                Point p=project(float(x)/(map.cols-1),float(y)/(map.rows-1));
                row[x]={p.x*(size.width-1),p.y*(size.height-1)};
            }
        }
        source=size;
    }
    static Rect region(Rect box,cv::Size bounds) {
        // Project the curved perimeter, including extrema between the corners.
        float left=1,top=1,right=0,bottom=0;
        auto include=[&](float x,float y){
            Point p=project(x/bounds.width,y/bounds.height);
            left=std::min(left,p.x);right=std::max(right,p.x);
            top=std::min(top,p.y);bottom=std::max(bottom,p.y);
        };
        for(int i=0;i<=24;++i){
            float t=i/24.f;
            include(box.x+t*box.width,box.y);include(box.x+t*box.width,box.br().y);
            include(box.x,box.y+t*box.height);include(box.br().x,box.y+t*box.height);
        }
        return Rect(left*bounds.width,top*bounds.height,(right-left)*bounds.width,
                    (bottom-top)*bounds.height)&Rect(0,0,bounds.width,bounds.height);
    }
public:
    void supplement(const Detector& detector,const cv::Mat& rgba,cv::Size bounds,
                    int64_t time,vector<Detection>& objects) {
        if(time>=last && time-last<180)return;
        for(const auto& d:objects)
            if(!d.person() && !d.bike() && d.score>=.55f && d.box.width>.45f*bounds.width)return;
        prepare(rgba.size());
        cv::remap(rgba,panorama,map,cv::noArray(),cv::INTER_LINEAR,cv::BORDER_CONSTANT);
        auto side=detector.detect(panorama,bounds);
        last=time;
        for(auto d:side){
            if(d.label!=2 || d.score<.55f || d.box.width<bounds.width*.40f)continue;
            d.box=region(d.box,bounds);
            d.front=.5f;
            auto existing=std::find_if(objects.begin(),objects.end(),[&](const Detection& prior){
                return !prior.person() && !prior.bike() && overlap(d.box,prior.box)>.4f;
            });
            if(existing==objects.end())objects.push_back(d);
            else if(existing->score<d.score)*existing=d;
        }
    }
};
}
