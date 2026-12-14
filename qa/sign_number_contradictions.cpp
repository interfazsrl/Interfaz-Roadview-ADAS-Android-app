// Inspect numeric contradictions in existing detector boxes. No new boxes.
#include "signs.h"
#include <opencv2/imgcodecs.hpp>
#include <fstream>
#include <iostream>
int main(int argc,char** argv){
    if(argc!=3)return 2;
    cv::setNumThreads(1);rv::SpeedReader reader(argv[1]);
    std::ifstream input(argv[2]);int id;std::string path;rv::Rect box;
    while(input>>id>>path>>box.x>>box.y>>box.width>>box.height){
        cv::Mat im=cv::imread(path),rgba;if(im.empty())return 3;
        cv::cvtColor(im,rgba,cv::COLOR_BGR2RGBA);
        std::cout<<id<<' '<<reader.number(rgba,box)<<std::endl;
    }
}
