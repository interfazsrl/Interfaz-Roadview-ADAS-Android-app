#include "signs.h"
#include <cassert>
#include <iostream>
using namespace rv;
int main(){
 cv::setNumThreads(1);cv::Mat rgba(360,640,CV_8UC4),gray;
 CrossingPass pass;int frame=0,t=1000,events=0;
 while(std::cin.read((char*)rgba.data,rgba.total()*4)){
  cv::cvtColor(rgba,gray,cv::COLOR_RGBA2GRAY);cv::GaussianBlur(gray,gray,{3,3},.65);
  if(frame==150){
   for(int i=0;i<150;i++){assert(!pass.update(gray,rgba,t));t+=33;}
   cv::Mat black=cv::Mat::zeros(gray.size(),CV_8U),blank=cv::Mat::zeros(rgba.size(),CV_8UC4);
   for(int i=0;i<6;i++){assert(!pass.update(black,blank,t));t+=33;}
  }
  bool passed=pass.update(gray,rgba,t);
  if(passed){assert(frame>=160 && frame<=170);events++;}
  t+=33;frame++;
 }
 assert(events==1 && frame==210);
 // Delayed async results captured before passage must not resurrect the badge.
 SignTimeline state;Sign crossing{SignKind::Crossing,0,108,.9f,{.88f,.3f,.1f,.1f}};
 Sign warning{SignKind::Pedestrian,0,15,.9f,{.88f,.3f,.1f,.1f}};
 state.observe({crossing,warning},100);state.observe({crossing,warning},300);
 assert(state.visible(300).size()==2);
 for(int ms=400;ms<5000;ms+=100)state.advance(ms,.02f,true);
 assert(state.visible(5000).size()==2); // Roadside sign loss alone is not crossing passage.
 state.passedCrossing(5100);assert(state.visible(5100).empty());
 state.observe({crossing,warning},4800);state.observe({crossing,warning},5000);
 assert(state.visible(5200).empty());
 state.observe({crossing},6000);state.observe({crossing},6200);
 assert(state.visible(6200).size()==1);
 std::cout<<"Crossing passage: one event after zebra, stationary and occlusion retained, stale results rejected, next crossing supported\n";
}
