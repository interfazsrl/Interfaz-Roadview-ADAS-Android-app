#define ROADVIEW_LANE_QA 1
#include "lanes.h"
#include <iostream>
#include <cassert>
using namespace rv;
int main(){
 cv::setNumThreads(1);
 for(int direction:{-1,1}){
  Lanes l;int warned=0,other=0;
  for(int n=0;n<145;n++){
   int shift=direction*std::max(0,n-20)*3;
   cv::Mat gray(360,640,CV_8UC1,cv::Scalar(65)),rgba;
   for(int sign:{-1,1})for(int y=201;y<=349;y++){
    int x=cvRound(320+shift+sign*(y-180)*1.5f);
    if(x>=3 && x<637)cv::line(gray,{x-3,y},{x+3,y},230);
   }
   cv::cvtColor(gray,rgba,cv::COLOR_GRAY2RGBA);l.draw(rgba,gray,{},n*33,false);
   int side=direction>0?0:1;
   warned+=l.departureOpacity(side,n*33)>=0;other+=l.departureOpacity(1-side,n*33)>=0;
  }
  std::cout<<"direction="<<direction<<" warning_frames="<<warned<<" other="<<other<<std::endl;
  assert(warned>0 && other==0);
 }
}
