#pragma once
#include "curve.h"
#include <opencv2/video/tracking.hpp>
#include <deque>
namespace rv {
struct RoadDamage {Rect box;float score;int label;};
class RoadDamageModel {
    ncnn::Net net;
public:
    RoadDamageModel(const std::string& path,bool gpu){
        net.opt.num_threads=2;net.opt.use_vulkan_compute=gpu;
        net.opt.use_fp16_packed=true;net.opt.use_fp16_storage=true;
        if(net.load_param((path+"/road-damage.param").c_str()) || net.load_model((path+"/road-damage.bin").c_str()))
            throw std::runtime_error("Road surface model could not be loaded");
    }
    vector<RoadDamage> detect(const cv::Mat& rgba,const vector<Detection>& vehicles,cv::Size bounds,float horizon){
        int top=cvRound(std::max(.48f,horizon+.04f)*rgba.rows);
        top=std::clamp(top,0,rgba.rows-16);
        cv::Rect roi(0,top,rgba.cols,rgba.rows-top);
        const float scale=std::min(960.f/roi.width,288.f/roi.height);
        int rw=cvRound(roi.width*scale),rh=cvRound(roi.height*scale),ox=(960-rw)/2,oy=(288-rh)/2;
        cv::Mat rgb,small,canvas(288,960,CV_8UC3,cv::Scalar(114,114,114));
        cv::cvtColor(rgba(roi),rgb,cv::COLOR_RGBA2RGB);cv::resize(rgb,small,{rw,rh});small.copyTo(canvas(cv::Rect(ox,oy,rw,rh)));
        auto input=ncnn::Mat::from_pixels(canvas.data,ncnn::Mat::PIXEL_RGB,960,288);
        const float norm[]={1/255.f,1/255.f,1/255.f};input.substract_mean_normalize(nullptr,norm);
        auto ex=net.create_extractor();ncnn::Mat result;
        if(ex.input("in0",input) || ex.extract("out0",result))throw std::runtime_error("Road surface inference failed");
        if(result.dims!=2 || (result.h!=8 && result.w!=8))throw std::runtime_error("Unexpected road surface model output");
        bool rows=result.h==8;int count=rows?result.w:result.h;
        auto value=[&](int i,int c){return rows?result.row(c)[i]:result.row(i)[c];};
        vector<RoadDamage> found;
        for(int i=0;i<count;i++){
            int label=3;float score=value(i,7);
            // Other damage classes remain counterexamples, never warning icons.
            if(score<.35f || score<value(i,4) || score<value(i,5) || score<value(i,6))continue;
            float cx=value(i,0),cy=value(i,1),bw=value(i,2),bh=value(i,3);
            Rect box((cx-bw/2-ox)/scale,(cy-bh/2-oy)/scale+top,bw/scale,bh/scale);
            box&=Rect(0,float(top),float(rgba.cols),float(rgba.rows-top));
            if(box.width<6 || box.height<4 || box.width>rgba.cols*.85f || box.area()<48)continue;
            box.x*=float(bounds.width)/rgba.cols;box.width*=float(bounds.width)/rgba.cols;
            box.y*=float(bounds.height)/rgba.rows;box.height*=float(bounds.height)/rgba.rows;
            bool blocked=false;
            for(auto& car:vehicles)if((car.box&box).area()>.15f*box.area()){blocked=true;break;}
            if(!blocked)found.push_back({box,score,label});
        }
                std::sort(found.begin(),found.end(),[](auto& a,auto& b){return a.score>b.score;});
        vector<RoadDamage> kept;
        for(auto& d:found){
            bool duplicate=false;for(auto& old:kept)if(overlap(d.box,old.box)>.35f)duplicate=true;
            if(!duplicate)kept.push_back(d);
            if(kept.size()>=12)break;
        }
        return kept;
    }
};

class RoadDamageDisplay {
    struct Item {RoadDamage damage;int hits=1;int64_t seen=0;};
    struct Frame {cv::Mat gray;int64_t time;};
    vector<Item> items;std::deque<Frame> history;cv::Mat previous;int64_t last=-1;
    static void moveAll(vector<Rect>& boxes,const cv::Mat& a,const cv::Mat& b){
        if(a.empty() || a.size()!=b.size()){for(auto& box:boxes)box=Rect();return;}
        vector<Point> p,q,back;vector<size_t> ends;
        for(auto& box:boxes){
            // Corner extraction uses a small road-texture patch, while all
            // objects share one pair of image pyramids for each exposure.
            float margin=std::max(7.f,std::min(16.f,std::max(box.width,box.height)*.35f));
            cv::Rect roi=Rect(box.x-margin,box.y-margin,box.width+2*margin,box.height+2*margin);
            roi&=cv::Rect(0,0,a.cols,a.rows);
            if(box.area()>9 && roi.area()>=9){
                vector<Point> local;cv::goodFeaturesToTrack(a(roi),local,24,.012,3);
                for(auto point:local)p.push_back(point+Point(float(roi.x),float(roi.y)));
            }
            ends.push_back(p.size());
        }
        if(p.empty()){for(auto& box:boxes)box=Rect();return;}
        vector<uchar> ok,ok2;vector<float> err,err2;
        cv::calcOpticalFlowPyrLK(a,b,p,q,ok,err,{15,15},2);
        cv::calcOpticalFlowPyrLK(b,a,q,back,ok2,err2,{15,15},2);
        size_t begin=0;
        for(size_t n=0;n<boxes.size();n++){
            auto& box=boxes[n];vector<float> xs,ys;vector<Point> from,to;
            for(size_t i=begin;i<ends[n];i++)if(ok[i] && ok2[i] && err[i]<30 && length(p[i]-back[i])<1.2f && length(p[i]-q[i])<55){
                xs.push_back(q[i].x-p[i].x);ys.push_back(q[i].y-p[i].y);from.push_back(p[i]);to.push_back(q[i]);
            }
            begin=ends[n];
            if(xs.size()<3){box=Rect();continue;}
            float dx=median(xs),dy=median(ys);vector<float> scales;
            for(size_t i=0;i<from.size();i++)for(size_t j=i+1;j<from.size();j++){
                float d=length(from[i]-from[j]);if(d>6)scales.push_back(length(to[i]-to[j])/d);
            }
            float scale=scales.size()>=4?std::clamp(median(scales),.75f,1.5f):1.f;
            Point center(box.x+box.width*.5f+dx,box.y+box.height*.5f+dy);
            box.width*=scale;box.height*=scale;box.x=center.x-box.width*.5f;box.y=center.y-box.height*.5f;
            box&=Rect(0,0,float(b.cols),float(b.rows));
        }
    }
    void project(vector<Rect>& boxes,const cv::Mat& source,const cv::Mat& current,int64_t captured,int64_t now)const{
        // Follow intermediate exposures instead of one large, stale jump.
        cv::Mat cursor=source;int64_t stamp=captured;
        for(const auto& frame:history){
            if(frame.time<=stamp || frame.time>=now || frame.time-stamp<25)continue;
            moveAll(boxes,cursor,frame.gray);cursor=frame.gray;stamp=frame.time;
        }
        if(now!=stamp)moveAll(boxes,cursor,current);
    }
public:
    void reset(){items.clear();history.clear();previous.release();last=-1;}
    void advance(const cv::Mat& gray,int64_t time){
        if(last>=0 && (time<last || time-last>500)){reset();}
        vector<Rect> boxes;for(auto& item:items)boxes.push_back(item.damage.box);
        if(!previous.empty() && time!=last)moveAll(boxes,previous,gray);
        for(size_t i=0;i<items.size();i++)items[i].damage.box=boxes[i];
        // Keep flow-valid association a little longer than visible warnings. A new
        // delayed observation may confirm a track after its old icon expired.
        items.erase(std::remove_if(items.begin(),items.end(),[&](const Item& item){return time-item.seen>1300 || item.damage.box.area()<=9;}),items.end());
        if(history.empty() || time>history.back().time){
            history.push_back({gray.clone(),time});
            while(!history.empty() && (time-history.front().time>650 || history.size()>32))history.pop_front();
        }
        previous=history.empty()?gray.clone():history.back().gray;last=time;
    }
    void observe(const vector<RoadDamage>& detections,const cv::Mat& source,const cv::Mat& current,int64_t captured,int64_t now){
        if(now<captured || now-captured>650)return;
        vector<Rect> boxes;for(auto& d:detections)boxes.push_back(d.box);
        if(now!=captured)project(boxes,source,current,captured,now);
        vector<bool> used(items.size());
        for(size_t index=0;index<detections.size();index++){
            auto d=detections[index];d.box=boxes[index];
            if(d.box.area()<=9)continue;
            int winner=-1;float best=.12f;
            for(int i=0;i<int(used.size());i++)if(!used[i] && items[i].damage.label==d.label){
                float match=overlap(d.box,items[i].damage.box);if(match>best){best=match;winner=i;}
            }
            if(winner>=0){used[winner]=true;auto& i=items[winner];i.damage=d;i.seen=captured;i.hits=std::min(4,i.hits+1);}
            else items.push_back({d,1,captured});
        }
    }
    int draw(cv::Mat& out,cv::Size bounds,int flags,const vector<Track>& tracks)const{
        int count=0;
        for(auto& i:items){
            const auto& d=i.damage;
            if(last-i.seen>650 || d.label!=3 || !(flags&262144) || (i.hits<2 && d.score<.60f))continue;
            Point center(d.box.x+d.box.width*.5f,d.box.y+d.box.height*.5f);
            if(occluded(center.x,cvRound(center.y),tracks))continue;
            center.x*=float(out.cols)/bounds.width;center.y*=float(out.rows)/bounds.height;
            float radius=std::clamp(out.rows*.025f,9.f,25.f);
            cv::Point triangle[3]={{cvRound(center.x),cvRound(center.y-radius)},
                {cvRound(center.x-radius*.88f),cvRound(center.y+radius*.55f)},
                {cvRound(center.x+radius*.88f),cvRound(center.y+radius*.55f)}};
            // Local glow around the icon only; never draw the detector box.
            cv::Rect area(cvRound(center.x-radius*1.6f),cvRound(center.y-radius*1.6f),cvRound(radius*3.2f),cvRound(radius*3.2f));
            area&=cv::Rect(0,0,out.cols,out.rows);
            for(int y=area.y;y<area.br().y;y++)for(int x=area.x;x<area.br().x;x++){
                float distance=std::hypot(x-center.x,y-center.y)/radius;
                float alpha=.32f*std::exp(-distance*distance*1.4f);
                auto& px=out.at<cv::Vec4b>(y,x);cv::Vec3b tint(255,123,12);
                for(int c=0;c<3;c++)px[c]=cvRound(px[c]*(1-alpha)+tint[c]*alpha);
            }
            cv::fillConvexPoly(out,triangle,3,{255,211,37,255},cv::LINE_AA);
            cv::polylines(out,vector<cv::Point>(triangle,triangle+3),true,{255,143,12,255},2,cv::LINE_AA);
            cv::line(out,{cvRound(center.x),cvRound(center.y-radius*.42f)},{cvRound(center.x),cvRound(center.y+radius*.04f)},{35,29,5,255},std::max(2,cvRound(radius*.13f)),cv::LINE_AA);
            cv::circle(out,{cvRound(center.x),cvRound(center.y+radius*.3f)},std::max(1,cvRound(radius*.08f)),{35,29,5,255},cv::FILLED,cv::LINE_AA);
            ++count;
        }
        return count;
    }
};
}
