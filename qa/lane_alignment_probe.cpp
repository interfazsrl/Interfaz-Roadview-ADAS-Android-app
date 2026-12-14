#define ROADVIEW_LANE_QA 1
#include "lanes.h"
#include <opencv2/imgcodecs.hpp>
#include <iostream>
#include <fstream>
using namespace rv;
int main(int argc,char** argv){
    cv::setNumThreads(1);if(argc!=2)return 2;
    std::ifstream input(argv[1]);std::string file;
    while(std::getline(input,file)){
        cv::Mat im=cv::imread(file),gray,rgba;
        if(im.empty())return 3;
        cv::resize(im,im,{640,360});cv::cvtColor(im,gray,cv::COLOR_BGR2GRAY);
        Lanes lanes;
        for(int i=0;i<5;i++){cv::cvtColor(im,rgba,cv::COLOR_BGR2RGBA);lanes.draw(rgba,gray,{},i*33);}
        LaneCurve paths[2]={lanes.boundary(0),lanes.boundary(1)};
        if(lanes.paired())LaneDisplay::coupleTips(paths[0],paths[1],360,.48f);
        for(int k=0;k<2;k++){
            auto& p=paths[k];std::cout<<file<<","<<k<<","<<p.support<<","<<p.top;
            for(int y=200;y<=320;y+=5)std::cout<<","<<p.at(y);
            std::cout<<"\n";
        }
        cv::cvtColor(rgba,im,cv::COLOR_RGBA2BGR);cv::imwrite(file+".render.jpg",im);
    }
}
