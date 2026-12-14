#define ROADVIEW_LANE_QA 1
#include "lanes.h"
#include <fstream>
#include <iostream>
#include <sys/socket.h>
#include <netinet/in.h>
#include <unistd.h>
using namespace rv;
int main(int argc,char** argv){
    if(argc<3 || argc>4)return 2;
    FILE* input=stdin;FILE* output=stdout;int server=-1,client=-1;
    if(argc==4){
        server=socket(AF_INET,SOCK_STREAM,0);int yes=1;setsockopt(server,SOL_SOCKET,SO_REUSEADDR,&yes,sizeof(yes));
        sockaddr_in address{};address.sin_family=AF_INET;address.sin_addr.s_addr=htonl(INADDR_LOOPBACK);address.sin_port=htons(atoi(argv[3]));
        if(bind(server,(sockaddr*)&address,sizeof(address)) || listen(server,1))return 3;
        client=accept(server,nullptr,nullptr);if(client<0)return 4;
        input=fdopen(dup(client),"rb");output=fdopen(dup(client),"wb");
    }
    cv::setNumThreads(1);
    double fps=std::stod(argv[2]);
    Lanes lanes;cv::Mat bgr(360,640,CV_8UC3),rgba,gray;
    std::ofstream out(std::string("qa/")+argv[1]+".csv");
    out<<"frame,seconds,left_style,left_observed,left_top,left_bottom,left_support,left_curb,left_runs,left_run,left_reason,left_candidates,right_style,right_observed,right_top,right_bottom,right_support,right_curb,right_runs,right_run,right_reason,right_candidates\n";
    int frame=0;
    while(fread(bgr.data,1,bgr.total()*3,input)==bgr.total()*3){
        cv::cvtColor(bgr,rgba,cv::COLOR_BGR2RGBA);cv::cvtColor(bgr,gray,cv::COLOR_BGR2GRAY);
        lanes.draw(rgba,gray,{},std::llround(frame*1000/fps));
        out<<frame<<","<<frame/fps;
        for(int k=0;k<2;k++){
            const auto& p=lanes.boundary(k);
            out<<","<<int(lanes.displayStyle(k))<<","<<int(p.style)<<","<<p.top<<","<<p.bottom<<","<<p.support<<","<<int(p.curb)<<","<<p.strokes.size()<<","<<(p.strokes.empty()?0:p.strokes.front().first-p.strokes.front().second)<<","<<lanes.reason(k)<<","<<lanes.candidates(k);
        }
        out<<"\n";
        cv::cvtColor(rgba,bgr,cv::COLOR_RGBA2BGR);fwrite(bgr.data,1,bgr.total()*3,output);fflush(output);frame++;
    }
    std::cerr<<"Processed every frame: "<<frame<<" at "<<fps<<" fps\n";
    if(client>=0){fclose(input);fclose(output);close(client);close(server);}
}
