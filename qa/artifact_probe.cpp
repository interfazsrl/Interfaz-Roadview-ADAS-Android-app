#include "roadside_artifacts.h"
#include <opencv2/imgcodecs.hpp>
#include <iostream>
int main(int argc,char** argv){
    for(int i=1;i<argc;i++){
        cv::Mat bgr=cv::imread(argv[i]),rgba;if(bgr.empty())return 2;
        cv::cvtColor(bgr,rgba,cv::COLOR_BGR2RGBA);
        std::cout<<argv[i]<<" "<<rv::constructionDelineator(rgba,{0,0,rgba.cols,rgba.rows})<<"\n";
    }
}
