#pragma once
#include "gate.h"
#include "facing.h"
#include "roadside_artifacts.h"
#include <net.h>
#include <layer.h>
#include <gpu.h>
#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <algorithm>
#include <array>
#include <cmath>
#include <string>
#include <stdexcept>
#include <vector>

namespace rv {
using Rect = cv::Rect2f;
using Point = cv::Point2f;
using std::vector;

struct Detection {
    Rect box;
    float score;
    int label;
    float front=.5f;
    bool bike() const {return label==1 || label==3;}
    bool person() const { return label == 0; }
};
inline float overlap(const Rect& a, const Rect& b) {
    const float area = (a & b).area();
    return area / std::max(1.f, a.area() + b.area() - area);
}

// Original YOLOX input ordering: 00, 10, 01, 11, each in RGB order.
class Focus final : public ncnn::Layer {
public:
    Focus() { one_blob_only = true; }
    int forward(const ncnn::Mat& src, ncnn::Mat& dst, const ncnn::Option& opt) const override {
        if (src.c != 3 || src.elempack != 1 || src.elemsize != 4) return -1;
        dst.create(src.w/2, src.h/2, 12, 4u, 1, opt.blob_allocator);
        if (dst.empty()) return -100;
        for (int plane = 0; plane < 12; ++plane) {
            const auto input = src.channel(plane%3);
            auto output = dst.channel(plane);
            const int yOffset = (plane/3)%2;
            const int xOffset = plane/6;
            for (int y = 0; y < dst.h; ++y) {
                const float* row = input.row(y*2 + yOffset);
                float* target = output.row(y);
                for (int x = 0; x < dst.w; ++x) target[x] = row[x*2 + xOffset];
            }
        }
        return 0;
    }
};
DEFINE_LAYER_CREATOR(Focus)

// Match the lower body to the two-wheeler at exposure time. Only a
// one-to-one pair can raise a weak bicycle/motorcycle score.
inline vector<Detection> riders(vector<Detection> objects) {
    vector<bool> paired(objects.size());
    for(auto& vehicle:objects)if(vehicle.bike()){
        const auto b=vehicle.box;
        float best=.0f;
        int person=-1;
        for(int i=0;i<int(objects.size());i++){
            auto& p=objects[i];
            if(paired[i] || !p.person() || p.score<.20f)continue;
            float dx=std::abs((p.box.x+.5f*p.box.width)-(b.x+.5f*b.width));
            float feet=(p.box.br().y-b.y)/b.height;
            float ratio=p.box.height/b.height;
            float horizontal=std::min(p.box.br().x,b.br().x)-std::max(p.box.x,b.x);
            if(horizontal<.43f*std::min(p.box.width,b.width) || dx>.51f*b.width ||
               feet<.08f || feet>1.30f || ratio<.61f || ratio>4.4f ||
               p.box.y>b.y+.14f*b.height || p.box.width>b.width*1.55f)continue;
            float match=p.score+.38f*(1-dx/b.width)-.22f*std::abs(feet-.72f);
            if(match>best){best=match;person=i;}
        }
        if(person<0 || vehicle.score<.125f)continue;
        auto& p=objects[person];
        if(vehicle.score<.20f && p.score<.50f)continue;
        vehicle.box=vehicle.box|p.box;
        vehicle.score=std::min(.98f,std::max(vehicle.score,.62f*vehicle.score+.58f*p.score));
        paired[person]=true;
    }
    vector<Detection> out;
    for(size_t i=0;i<objects.size();i++)if(!paired[i])out.push_back(objects[i]);
    return out;
}

class Detector {
    ncnn::Net model;
    int longEdge;

    // Reject a common roadside false positive only when at least two separate
    // bright panels are enclosed by red rims. A single red item is insufficient.
    static bool stackedSigns(const cv::Mat& rgba, const Rect& box, cv::Size bounds) {
        if(box.height<box.width*1.45f || box.height<20 || box.width<7)return false;
        float sx=float(rgba.cols)/bounds.width,sy=float(rgba.rows)/bounds.height;
        cv::Rect roi=Rect((box.x-.1f*box.width)*sx,box.y*sy,1.2f*box.width*sx,box.height*sy)
            & Rect(0,0,rgba.cols,rgba.rows);
        if(roi.width<10 || roi.height<23)return false;
        cv::Mat sample;
        cv::resize(rgba(roi),sample,{32,72},0,0,cv::INTER_LINEAR);
        int bands=0,first=-1,last=-10,rows=0;
        for(int y=1;y<71;++y) {
            auto* p=sample.ptr<cv::Vec4b>(y);
            int left=32,right=-1,bright=0;
            for(int x=0;x<32;++x) {
                const int r=p[x][0],g=p[x][1],b=p[x][2];
                if(r>=83 && r>g+30 && r>b+13 && r>g*1.29f){
                    left=std::min(left,x);right=x;
                }
            }
            if(right-left<11 || left>12 || right<19 || std::abs(left+right-31)>10)continue;
            for(int x=left+1;x<right;++x){
                const int r=p[x][0],g=p[x][1],b=p[x][2];
                if(g>110 && b>100 && r>100 && std::abs(r-g)<46 && std::abs(b-g)<55)++bright;
            }
            if(bright*100<(right-left)*29)continue;
            if(y-last>3)rows=0;
            last=y;
            if(++rows>=4 && (first<0 || y-first>=15)) {
                if(first<0){first=y;bands=1;}
                else if(rows<=6 && bands==1)return true;
            }
        }
        return false;
    }
public:
    Detector(int profile, bool gpu, const std::string& dir) : longEdge(profile==1 ? 416 : (profile==2 ? 640 : 512)) {
        #if defined(__ANDROID__) && defined(__aarch64__)
        model.opt.num_threads = 3;
#else
        model.opt.num_threads = 1;
#endif
        model.opt.openmp_blocktime = 0;
        model.opt.use_vulkan_compute = gpu;
        model.opt.use_fp16_arithmetic = false;
        model.register_custom_layer("YoloV5Focus", Focus_layer_creator);
        const std::string base = dir + (profile==1 ? "/yolox-nano" : "/yolox-tiny");
        if (model.load_param((base+".param").c_str()) || model.load_model((base+".bin").c_str()))
            throw std::runtime_error("Could not load detection model");
    }
    vector<Detection> detect(const cv::Mat& rgba, cv::Size bounds) const {
        const float ratio = float(longEdge)/std::max(rgba.cols,rgba.rows);
        const int w = std::lround(rgba.cols*ratio), h = std::lround(rgba.rows*ratio);
        const int pw = (w+31)&~31, ph = (h+31)&~31;
        const int xPad = (pw-w)/2, yPad = (ph-h)/2;
        ncnn::Mat resized = ncnn::Mat::from_pixels_resize(rgba.data,ncnn::Mat::PIXEL_RGBA2RGB,
                             rgba.cols,rgba.rows,int(rgba.step),w,h);
        ncnn::Mat input;
        ncnn::copy_make_border(resized,input,yPad,ph-h-yPad,xPad,pw-w-xPad,ncnn::BORDER_CONSTANT,114.f,model.opt);
        constexpr float means[] = {123.675f,116.28f,103.53f};
        constexpr float scale[] = {1.f/58.395f,1.f/57.12f,1.f/57.375f};
        input.substract_mean_normalize(means,scale);
        ncnn::Extractor runner=model.create_extractor();
        ncnn::Mat output;
        if (runner.input("images",input) || runner.extract("output",output) || output.w!=85 ||
            output.h!=(pw/32)*(ph/32)*21 || output.elempack!=1)
            throw std::runtime_error("Unexpected detector output");
        const float sx=float(bounds.width)/w, sy=float(bounds.height)/h;
        const Rect screen(0,0,bounds.width,bounds.height);
        vector<Detection> candidates;
        int row=0;
        for (int stride: {8,16,32}) {
            for (int y=0;y<ph/stride;++y) for (int x=0;x<pw/stride;++x,++row) {
                const float* pred=output.row(row);
                if (!(pred[4]>.075f)) continue;
                int label=0;
                for(int i=1;i<80;++i) if(pred[i+5]>pred[5+label]) label=i;
                if(label!=0 && label!=1 && label!=2 && label!=3 && label!=5 && label!=7) continue;
                const float score=pred[4]*pred[5+label];
                if (!(score>=((label==1||label==3)?.08f:.11f))) continue;
                const float cx=((x+pred[0])*stride-xPad)*sx;
                const float cy=((y+pred[1])*stride-yPad)*sy;
                const float bw=std::exp(pred[2])*stride*sx;
                const float bh=std::exp(pred[3])*stride*sy;
                if(!std::isfinite(cx+cy+bw+bh)) continue;
                Rect box = Rect(cx-bw/2,cy-bh/2,bw,bh)&screen;
                if(box.width>=3 && box.height>=6) candidates.push_back({box,score,label});
            }
        }
        std::sort(candidates.begin(),candidates.end(),[](const auto& a,const auto& b){return a.score>b.score;});
        vector<Detection> selected;
        for (auto& det:candidates) {
            bool duplicate=false;
            for(auto& kept:selected) {
                if (det.person()==kept.person() && det.bike()==kept.bike() && overlap(det.box,kept.box)>.50f) {duplicate=true;break;}
            }
            if(!duplicate && det.person()){
                float sx=float(rgba.cols)/bounds.width,sy=float(rgba.rows)/bounds.height;
                cv::Rect crop=Rect(det.box.x*sx,det.box.y*sy,det.box.width*sx,det.box.height*sy)&Rect(0,0,rgba.cols,rgba.rows);
                if(stackedSigns(rgba,det.box,bounds) || constructionDelineator(rgba,crop))continue;
            }
            if (!duplicate) selected.push_back(det);
            if (selected.size()>=48) break;
        }
#ifdef ROADVIEW_COLLECT_RAW
        // The visual gate must not label its own future training data.
        return selected;
#else
        const float rx=float(rgba.cols)/bounds.width,ry=float(rgba.rows)/bounds.height;
        for(auto& d:selected){
            if(d.bike() || d.person() || d.score<.20f)continue;
            cv::Rect crop(cv::Point(cvRound(d.box.x*rx),cvRound(d.box.y*ry)),
                          cv::Point(cvRound(d.box.br().x*rx),cvRound(d.box.br().y*ry)));
            crop&=cv::Rect(0,0,rgba.cols,rgba.rows);
            if(crop.width<20 || crop.height<15)continue;
            if(d.score<.55f)d.score=gateScore(d.score,vehicleProbability(rgba,crop));
            if(crop.x>1 && crop.br().x<rgba.cols-1 && crop.width<crop.height*2.2f && d.score>.25f)
                d.front=frontView(rgba,crop);
        }
        return riders(std::move(selected));
#endif
    }
};
} // namespace rv
