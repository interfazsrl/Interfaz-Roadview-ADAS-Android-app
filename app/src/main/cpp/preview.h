#pragma once
#include <opencv2/core.hpp>
#include <algorithm>
#include <cmath>
#include <cstdint>

namespace rv {
// A cc4 camera provider may return a valid-sized frame with empty chroma.
// In RGBA those pixels have clipped red and blue, even in a dark exposure.
class CameraHealth {
    uint64_t previous=0;
    bool seen=false;
    static bool green(const cv::Vec4b& p){
        return p[0]<=14 && p[2]<=14 && p[1]>=95;
    }
    static bool blankLine(const cv::Mat& pixels,bool horizontal,int pos){
        int length=horizontal?pixels.cols:pixels.rows;
        const auto* start=horizontal?pixels.ptr<cv::Vec4b>(pos):pixels.ptr<cv::Vec4b>()+pos;
        size_t stride=horizontal?1:pixels.step/sizeof(cv::Vec4b);
        for(int i=0;i<48;i++){
            if(!green(start[(size_t((2*i+1)*length)/96)*stride]))return false;
        }
        return true;
    }
public:
    static constexpr int Invalid=-3, Duplicate=-4;
    // Drop only solid, edge-connected green padding. Reject large or interior
    // gaps instead of magnifying a fragment of the camera image.
    int inspect(cv::Mat& image){
        int left=0,top=0,right=image.cols,bottom=image.rows;
        while(top<image.rows/4 && blankLine(image,true,top))++top;
        while(bottom>image.rows*3/4 && blankLine(image,true,bottom-1))--bottom;
        if(bottom-top<image.rows*4/5)return Invalid;
        cv::Mat rows=image.rowRange(top,bottom);
        while(left<image.cols/4 && blankLine(rows,false,left))++left;
        while(right>image.cols*3/4 && blankLine(rows,false,right-1))--right;
        if(right-left<image.cols*4/5)return Invalid;
        cv::Mat clean=rows.colRange(left,right);
        uint64_t key=uint64_t(clean.cols)*65536+clean.rows;
        int bad=0;
        for(int j=0;j<24;j++){
            const auto* row=clean.ptr<cv::Vec4b>((2*j+1)*clean.rows/48);
            for(int i=0;i<40;i++){
                const auto& p=row[(2*i+1)*clean.cols/80];
                bad+=green(p);
                key=(key*1099511628211ULL)^(p[0]|(p[1]<<8)|(p[2]<<16));
            }
        }
        if(bad>24*40*9/10)return Invalid;
        if(seen && key==previous)return Duplicate;
        previous=key;seen=true;
        image=clean;
        return 1;
    }
};

// Keep sign badges inside the visible part of a center-cropped preview.
inline cv::Rect visiblePreview(cv::Size frame,float aspect){
    if(!(aspect>0 && std::isfinite(aspect)))return {0,0,frame.width,frame.height};
    int w=std::clamp(cvRound(frame.height*aspect),1,frame.width);
    int h=std::clamp(cvRound(frame.width/aspect),1,frame.height);
    return {(frame.width-w)/2,(frame.height-h)/2,w,h};
}
}
