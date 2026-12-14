#include "signs.h"
#include <opencv2/imgcodecs.hpp>
#include <iostream>
int main(int argc,char** argv){
    cv::Mat im=cv::imread(argv[1]),rgba;if(im.empty())return 2;cv::cvtColor(im,rgba,cv::COLOR_BGR2RGBA);
    auto regions=rv::SignRegions::propose(rgba,{},im.size());
    for(size_t i=0;i<regions.size();i++){auto r=regions[i];std::cout<<i<<" "<<r.x<<" "<<r.y<<" "<<r.width<<" "<<r.height<<"\n";}
}
