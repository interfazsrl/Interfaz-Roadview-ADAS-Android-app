#pragma once
#include <opencv2/imgproc.hpp>
#include <algorithm>
#include <cmath>

namespace rv {
// Repeated diagonal bands on a tall, flat panel. Color alone never rejects a
// pedestrian: high-visibility clothing without the panel geometry remains valid.
inline bool constructionDelineator(const cv::Mat& rgba,const cv::Rect& crop){
    if(crop.width<10 || crop.height<24)return false;
    cv::Mat rgb,hsv,mask;
    float scale=std::min(96.f/crop.width,192.f/crop.height);
    cv::resize(rgba(crop),rgb,{std::max(1,cvRound(crop.width*scale)),std::max(1,cvRound(crop.height*scale))});
    cv::cvtColor(rgb,rgb,cv::COLOR_RGBA2RGB);
    cv::cvtColor(rgb,hsv,cv::COLOR_RGB2HSV);
    mask=cv::Mat::zeros(hsv.size(),CV_8U);
    for(int y=0;y<hsv.rows;y++)for(int x=0;x<hsv.cols;x++){
        auto p=hsv.at<cv::Vec3b>(y,x);
        if(p[2]>85 && p[1]>100 && (p[0]<38 || p[0]>167))mask.at<uchar>(y,x)=255;
    }
    cv::morphologyEx(mask,mask,cv::MORPH_CLOSE,cv::Mat::ones(3,3,CV_8U));
    std::vector<std::vector<cv::Point>> contours;
    cv::findContours(mask,contours,cv::RETR_LIST,cv::CHAIN_APPROX_SIMPLE);
    // Red/white panels have disconnected red stripes. Join nearby stripes in
    // the proposal mask only, without merging the white catalog/background.
    for(int length:{21,41}){
        cv::Mat joined;cv::morphologyEx(mask,joined,cv::MORPH_CLOSE,cv::Mat::ones(length,3,CV_8U));
        std::vector<std::vector<cv::Point>> bands;cv::findContours(joined,bands,cv::RETR_LIST,cv::CHAIN_APPROX_SIMPLE);
        contours.insert(contours.end(),bands.begin(),bands.end());
    }
    for(const auto& contour:contours){
        auto r=cv::boundingRect(contour);
        if(r.height<65 || r.width<12 || r.height<float(r.width)*1.8f || r.width>78 || cv::contourArea(contour)<r.area()*.52f)continue;
        cv::Mat red=cv::Mat::zeros(r.size(),CV_8U);int redCount=0,otherCount=0;
        for(int y=0;y<r.height;y++)for(int x=0;x<r.width;x++){
            auto p=hsv.at<cv::Vec3b>(r.y+y,r.x+x);
            bool isRed=(p[0]<12 || p[0]>167) && p[1]>105 && p[2]>80;
            red.at<uchar>(y,x)=isRed?255:0;redCount+=isRed;
            otherCount+=p[2]>115 && ((p[0]>=15 && p[0]<38 && p[1]>90) || p[1]<60);
        }
        if(redCount<r.area()*.22f || otherCount<r.area()*.22f)continue;
        cv::Mat edges;cv::Canny(red,edges,70,130);
        std::vector<cv::Vec4i> lines;cv::HoughLinesP(edges,lines,1,CV_PI/180,12,r.width*.50,3);
        for(int sign:{-1,1}){
            std::vector<float> intercepts;
            for(auto l:lines){
                float dx=l[2]-l[0],dy=l[3]-l[1];
                if(std::abs(dx)<r.width*.48f || sign*dy/dx<.30f || sign*dy/dx>2.3f)continue;
                float intercept=l[1]+(r.width*.5f-l[0])*dy/dx;
                bool separate=true;for(float old:intercepts)if(std::abs(old-intercept)<r.height*.12f)separate=false;
                if(separate)intercepts.push_back(intercept);
            }
            if(intercepts.size()>=3)return true;
        }
    }
    return false;
}
}
