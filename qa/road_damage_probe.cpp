#include "road_damage.h"
#include <opencv2/imgcodecs.hpp>
#include <fstream>
#include <iostream>
#include <chrono>
using namespace rv;
int main(int argc,char** argv){
    if(argc!=3)return 2;cv::setNumThreads(1);
    ncnn::create_gpu_instance();if(ncnn::get_gpu_count()<1)return 3;
    RoadDamageModel model(argv[1],true);std::ifstream input(argv[2]);std::string path;
    while(std::getline(input,path)){
        if(!path.empty() && path.back()=='\r')path.pop_back();
        cv::Mat im=cv::imread(path),rgba,gray;if(im.empty())return 4;
        cv::cvtColor(im,rgba,cv::COLOR_BGR2RGBA);cv::Mat small;cv::resize(im,small,{640,360});cv::cvtColor(small,gray,cv::COLOR_BGR2GRAY);
        auto start=std::chrono::steady_clock::now();auto found=model.detect(rgba,{},gray.size(),.48f);
        float ms=std::chrono::duration<float,std::milli>(std::chrono::steady_clock::now()-start).count();
        std::cout<<path<<","<<ms<<","<<found.size();
        for(auto& d:found)std::cout<<","<<d.label<<","<<d.score<<","<<d.box.x<<","<<d.box.y<<","<<d.box.width<<","<<d.box.height;
        std::cout<<"\n";
        RoadDamageDisplay display;display.advance(gray,0);display.observe(found,gray,gray,0,0);display.observe(found,gray,gray,1,1);
        display.draw(rgba,gray.size(),262144|524288,{});
        cv::cvtColor(rgba,im,cv::COLOR_RGBA2BGR);cv::imwrite(path+".native.jpg",im);
    }
}
