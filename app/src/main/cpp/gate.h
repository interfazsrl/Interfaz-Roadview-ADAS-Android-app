#pragma once
#include "road_weights.h"
#include <opencv2/imgproc.hpp>
#include <cmath>
#include <algorithm>
namespace rv {
// A small learned second opinion for low-confidence cars, trucks and buses.
// Keep the resize, channel order and features in sync with training/train.py.
inline float vehicleProbability(const cv::Mat& rgba,cv::Rect box){
    cv::Mat gray,patch;
    cv::cvtColor(rgba(box),gray,cv::COLOR_RGBA2GRAY);
    cv::resize(gray,patch,{32,24},0,0,cv::INTER_LINEAR);
    float means[48]{},squares[48]{},grad[4][48]{},sum=0,q=0;
    for(int y=0;y<24;++y){
        const uchar* row=patch.ptr(y);
        const uchar* below=patch.ptr(std::min(23,y+1));
        for(int x=0;x<32;++x){
            int cell=(y>>2)*8+(x>>2);
            float v=row[x],dx=row[std::min(31,x+1)]-v,dy=below[x]-v;
            means[cell]+=v;squares[cell]+=v*v;sum+=v;q+=v*v;
            grad[0][cell]+=std::abs(dx);grad[1][cell]+=std::abs(dy);
            grad[2][cell]+=std::abs(dx+dy);grad[3][cell]+=std::abs(dx-dy);
        }
    }
    float mean=sum/768;
    float norm=1/std::sqrt(std::max(256.f,q/768-mean*mean));
    float z=gateBias;
    for(int i=0;i<48;++i){
        float m=means[i]/16;
        z+=(m-mean)*norm*gateWeights[i];
        z+=std::sqrt(std::max(0.f,squares[i]/16-m*m))*norm*gateWeights[48+i];
        for(int c=0;c<4;++c)z+=norm*grad[c][i]*gateWeights[(c+2)*48+i]/16;
    }
    return 1.f/(1.f+std::exp(-z));
}
inline float gateScore(float score,float p) {
    if(score<.55f && p<.19f)return score*.45f;
    if(score>=.23f && score<.45f && p>.88f)return score+.09f;
    return score;
}
} // namespace rv
