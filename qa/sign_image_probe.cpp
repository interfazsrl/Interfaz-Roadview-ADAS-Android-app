// Offline image evaluation. Repeated scans are explicitly not a live-video test.
#include "signs.h"
#include <opencv2/imgcodecs.hpp>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <memory>
#include <chrono>

int main(int argc,char** argv){
    if(argc!=4){std::cerr<<"sign_image_probe MODEL_DIR MANIFEST MODE\n";return 2;}
    setenv("KMP_AFFINITY","disabled",1);setenv("OMP_WAIT_POLICY","PASSIVE",1);
    cv::setNumThreads(1);ncnn::create_gpu_instance();int result=0;
    try{
        rv::Detector cars(1,true,argv[1]);
        std::ifstream input(argv[2]);if(!input)throw std::runtime_error("Missing manifest");
        bool series=std::string(argv[3])=="series";
        int group,id,previous=-1;std::string path;
        std::unique_ptr<rv::SignModel> model;
        std::cout<<std::fixed<<std::setprecision(6);
        while(input>>group>>id>>path){
            if(!series || group!=previous)model=std::make_unique<rv::SignModel>(argv[1],true);
            previous=group;
            cv::Mat bgr=cv::imread(path),rgba;
            if(bgr.empty())throw std::runtime_error("Unreadable image");
            cv::cvtColor(bgr,rgba,cv::COLOR_BGR2RGBA);
            const cv::Size bounds(640,360);
            auto vehicles=cars.detect(rgba,bounds);
            for(int pass=1;pass<=(series?1:8);++pass){
                auto started=std::chrono::steady_clock::now();
                auto found=model->detect(rgba,vehicles,bounds);
                double ms=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-started).count();
                std::cout<<"{\"id\":"<<id<<",\"group\":"<<group<<",\"pass\":"<<pass
                         <<",\"mode\":\""<<(series?"series":"isolated")<<"\",\"ms\":"<<ms<<",\"signs\":[";
                bool first=true;
                for(auto& d:found){
                    if(!first)std::cout<<",";first=false;
                    std::cout<<"{\"kind\":"<<int(d.kind)<<",\"value\":"<<d.value<<",\"label\":"<<d.label
                             <<",\"confidence\":"<<d.confidence<<",\"box\":["<<d.box.x<<","<<d.box.y<<","<<d.box.width<<","<<d.box.height<<"]}";
                }
                std::cout<<"]}"<<std::endl;
            }
        }
    }catch(const std::exception& e){std::cerr<<e.what()<<"\n";result=1;}
    ncnn::destroy_gpu_instance();return result;
}
