#pragma once
#include "facing_weights.h"
#include <opencv2/imgproc.hpp>
#include <algorithm>
#include <cmath>
namespace rv {
// Estimate view (front vs rear) on the detector thread, independent of which
// side of the image the vehicle occupies. See training/direction.py.
inline float frontView(const cv::Mat& rgba,const cv::Rect& box) {
    cv::Mat thumb;
    cv::resize(rgba(box),thumb,{32,24});
    float luma[768],red[768],sum=0,sq=0;
    for(int i=0;i<768;i++){
        auto v=thumb.ptr<cv::Vec4b>()[i];
        float y=.299f*v[0]+.587f*v[1]+.114f*v[2];
        luma[i]=y;sum+=y;sq+=y*y;
        red[i]=std::clamp((v[0]-std::max(v[1],v[2])-12)/75.f,0.f,1.f);
    }
    float mean=sum/768,norm=1.f/std::sqrt(std::max(400.f,sq/768-mean*mean));
    float desc[108]{};
    for(int i=0;i<768;i++){
        int row=i/32,x=i%32;
        int c=row/4*4+std::min(x,31-x)/4;
        int band=row/2;
        float y=(luma[i]-mean)*norm;
        float bright=std::clamp(y-1.2f,0.f,1.f);
        desc[c]+=y/32;desc[24+c]+=red[i]/32;desc[48+c]+=bright/32;
        desc[72+band]+=red[i]/64;desc[84+band]+=bright/64;desc[96+band]+=y/64;
    }
    float z=facingBias;
    for(int i=0;i<108;++i)z+=desc[i]*facingWeights[i];
    return 1.f/(1.f+std::exp(-z));
}
} // namespace rv
