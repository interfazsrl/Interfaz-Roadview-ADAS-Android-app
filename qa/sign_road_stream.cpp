// Offline QA uses the exact Android detector and timeline, not a teacher model.
// Every highlight below comes from SignModel::detect on this input frame.
#include "signs.h"
#include <opencv2/imgcodecs.hpp>
#include <iostream>
#include <iomanip>
#include <chrono>
#include <cstdint>
#include <sys/socket.h>
#include <netinet/in.h>
#include <unistd.h>

static const char* names[]={"None","Speed","Give way","Priority","STOP","No overtaking","End overtaking ban",
    "Railway","Crossing ahead","Pedestrian crossing","End speed","End priority","End restrictions","Radar","Curve left","Curve right"};

static void signs(const rv::vector<rv::Sign>& found) {
    std::cout << '['; bool first=true;
    for (const auto& s:found) {
        if(!first)std::cout << ','; first=false;
        std::cout << "{\"kind\":" << int(s.kind) << ",\"label\":" << s.label
          << ",\"value\":" << s.value << ",\"confidence\":" << s.confidence
          << ",\"box\":[" << s.box.x << ',' << s.box.y << ',' << s.box.width << ',' << s.box.height << "]}";
    }
    std::cout << ']';
}
int main(int argc,char** argv) {
    if(argc!=3)return 2;
    int listener=socket(AF_INET,SOCK_STREAM,0),one=1;
    setsockopt(listener,SOL_SOCKET,SO_REUSEADDR,&one,sizeof(one));
    sockaddr_in address{};address.sin_family=AF_INET;address.sin_addr.s_addr=htonl(INADDR_LOOPBACK);address.sin_port=htons(std::stoi(argv[2]));
    if(bind(listener,(sockaddr*)&address,sizeof(address)) || listen(listener,1))return 3;
    int peer=accept(listener,nullptr,nullptr);close(listener);if(peer<0)return 4;
    dup2(peer,STDIN_FILENO);dup2(peer,STDOUT_FILENO);close(peer);
    cv::setNumThreads(1); setenv("KMP_AFFINITY","disabled",1);setenv("OMP_WAIT_POLICY","PASSIVE",1);
    ncnn::create_gpu_instance(); int result=0;
    try {
        rv::Detector cars(1,true,argv[1]);rv::SignModel model(argv[1],true);rv::SignTimeline timeline;
        uint32_t previous=UINT32_MAX;int64_t last=-1;
        std::cout << std::fixed << std::setprecision(6);
        while(true) {
            // Little endian: source ID, timestamp in milliseconds, JPEG length.
            uint32_t source,length;int64_t time;
            if(!std::cin.read((char*)&source,4))break;
            if(!std::cin.read((char*)&time,8) || !std::cin.read((char*)&length,4) || length>20000000)throw std::runtime_error("Invalid packet");
            std::vector<uchar> jpeg(length);if(!std::cin.read((char*)jpeg.data(),length))throw std::runtime_error("Truncated JPEG");
            if(source!=previous || time<=last || time-last>4500){model.reset();timeline.reset();}
            previous=source;last=time;
            auto bgr=cv::imdecode(jpeg,cv::IMREAD_COLOR);cv::Mat rgba;
            if(bgr.empty())throw std::runtime_error("Unreadable frame");
            cv::cvtColor(bgr,rgba,cv::COLOR_BGR2RGBA);
            auto start=std::chrono::steady_clock::now();
            auto vehicles=cars.detect(rgba,{640,360});
            auto found=model.detect(rgba,vehicles,{640,360});
            timeline.observe(found,time);timeline.advance(time,0,false);
            auto badges=timeline.visible(time);
            double ms=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-start).count();
            std::vector<uchar> png;
            if(!found.empty()){
                auto rendered=rgba.clone();
                rv::SignIcons::paint(rendered,badges);
                for(const auto& s:found){
                    cv::Rect box(cvRound(s.box.x*rgba.cols),cvRound(s.box.y*rgba.rows),cvRound(s.box.width*rgba.cols),cvRound(s.box.height*rgba.rows));
                    cv::rectangle(rendered,box,cv::Scalar(0,245,210,255),3,cv::LINE_AA);
                    std::string label=std::string(names[int(s.kind)])+(s.value?" "+std::to_string(s.value):"")+" / "+std::to_string(int(s.confidence*100))+"%";
                    int y=std::clamp(box.y-8,20,rgba.rows-10);
                    cv::putText(rendered,label,{std::clamp(box.x,0,std::max(0,rgba.cols-230)),y},cv::FONT_HERSHEY_SIMPLEX,.55,{0,0,0,255},4,cv::LINE_AA);
                    cv::putText(rendered,label,{std::clamp(box.x,0,std::max(0,rgba.cols-230)),y},cv::FONT_HERSHEY_SIMPLEX,.55,{0,245,210,255},1,cv::LINE_AA);
                }
                char stamp[32];snprintf(stamp,sizeof(stamp),"%02d:%02d:%02d.%03d",int(time/3600000),int(time/60000%60),int(time/1000%60),int(time%1000));
                cv::putText(rendered,"RoadView 0.4.6 | Android detector QA | source "+std::to_string(source)+" | "+stamp,{12,rgba.rows-16},cv::FONT_HERSHEY_SIMPLEX,.52,{255,255,255,255},1,cv::LINE_AA);
                cv::cvtColor(rendered,bgr,cv::COLOR_RGBA2BGR);cv::imencode(".png",bgr,png,{cv::IMWRITE_PNG_COMPRESSION,1});
            }
            std::cout << "{\"source\":"<<source<<",\"time_ms\":"<<time<<",\"ms\":"<<ms<<",\"signs\":";
            signs(found);std::cout<<",\"badges\":";signs(badges);
            std::cout<<",\"png_bytes\":"<<png.size()<<"}\n";
            if(!png.empty())std::cout.write((char*)png.data(),png.size());
            std::cout.flush();
        }
    }catch(const std::exception& e){std::cerr<<e.what()<<'\n';result=1;}
    ncnn::destroy_gpu_instance();return result;
}
