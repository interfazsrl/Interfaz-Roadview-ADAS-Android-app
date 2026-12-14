#include "road_damage.h"
#include <fstream>
#include <iostream>
#include <chrono>
#include <sys/socket.h>
#include <netinet/in.h>
#include <unistd.h>
using namespace rv;
int main(int argc,char** argv){
    if(argc!=4)return 2;cv::setNumThreads(1);
    ncnn::create_gpu_instance();if(ncnn::get_gpu_count()<1)return 3;
    RoadDamageModel model(argv[1],true);RoadDamageDisplay display;
    int server=socket(AF_INET,SOCK_STREAM,0),yes=1;setsockopt(server,SOL_SOCKET,SO_REUSEADDR,&yes,sizeof(yes));
    sockaddr_in address{};address.sin_family=AF_INET;address.sin_addr.s_addr=htonl(INADDR_LOOPBACK);address.sin_port=htons(atoi(argv[3]));
    if(bind(server,(sockaddr*)&address,sizeof(address)) || listen(server,1))return 4;
    int client=accept(server,nullptr,nullptr);if(client<0)return 5;
    FILE* input=fdopen(dup(client),"rb");FILE* output=fdopen(dup(client),"wb");
    cv::Mat bgr(720,1280,CV_8UC3),rgba,small,gray,view;
    std::ofstream csv(argv[2]);csv<<"frame,ms,displayed,inference_ms,label,score,x,y,w,h\n";
    int frame=0;while(fread(bgr.data,1,bgr.total()*3,input)==bgr.total()*3){
        int64_t time=std::llround(frame*1000./30);
        cv::cvtColor(bgr,rgba,cv::COLOR_BGR2RGBA);cv::resize(rgba,view,{640,360});
        cv::cvtColor(view,gray,cv::COLOR_RGBA2GRAY);display.advance(gray,time);
        vector<RoadDamage> found;double ms=0;
        if(frame%4==0){auto begin=std::chrono::steady_clock::now();found=model.detect(rgba,{},gray.size(),.48f);
            ms=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-begin).count();
            display.observe(found,gray,gray,time,time);}
        int count=display.draw(view,gray.size(),262144,{});
        if(found.empty())csv<<frame<<","<<time<<","<<count<<","<<ms<<",-1,0,0,0,0,0\n";
        for(auto& d:found)csv<<frame<<","<<time<<","<<count<<","<<ms<<","<<d.label<<","<<d.score<<","<<d.box.x<<","<<d.box.y<<","<<d.box.width<<","<<d.box.height<<"\n";
        cv::cvtColor(view,small,cv::COLOR_RGBA2BGR);fwrite(small.data,1,small.total()*3,output);fflush(output);++frame;
    }
    std::cerr<<"Processed "<<frame<<" frames at 30 source frames/s, inference every 133 source ms\n";
    fclose(input);fclose(output);close(client);close(server);
}
