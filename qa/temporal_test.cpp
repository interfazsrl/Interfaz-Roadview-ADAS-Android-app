#define ROADVIEW_LANE_QA 1
#include "lanes.h"
#include <cassert>
#include <iostream>
using namespace rv;
int main(){
 cv::setNumThreads(1);
 for(int fps:{15,30,60}){
  Lanes lanes;int wrong=0,green=0,red=0,changes=0;int last=0;
  for(int frame=0;frame<fps*9;frame++){
   int now=frame*1000/fps;
   bool solid=now>=4000;
   cv::Mat gray(360,640,CV_8UC1,cv::Scalar(65)),rgba;
   for(int sign:{-1,1})for(int y=201;y<=349;y++){
    // Gaps move through the image without changing the boundary identity.
    int phase=(y+now/18)%62;
    if(sign<0 && !solid && phase<24)continue;
    // A brief imperfect observation must not change a solid road marking.
    if(sign>0 && now%1800<90 && y>265 && y<285)continue;
    int x=cvRound(320+sign*(y-180)*1.5f);
    cv::line(gray,{x-4,y},{x+4,y},230);
   }
   cv::cvtColor(gray,rgba,cv::COLOR_GRAY2RGBA);
   lanes.draw(rgba,gray,{},now,true,false);
   int type=lanes.displayStyle(0);
   if(type && last && type!=last)changes++;
   if(type)last=type;
   if(now>900 && now<3900){green++;wrong+=type!=LaneCurve::Dashed;}
   if(now>6500){red++;wrong+=type!=LaneCurve::Solid;}
   if(now>1000)wrong+=lanes.displayStyle(1)!=LaneCurve::Solid;
  }
  std::cout<<fps<<"fps: errors="<<wrong<<" transitions="<<changes<<"\n";
  assert(wrong==0 && green>0 && red>0 && changes==1);
 }
}
