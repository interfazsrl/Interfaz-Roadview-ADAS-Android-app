#include "lane_departure.h"
#include "lane_display.h"
#include <cassert>
#include <iostream>
using namespace rv;
int main(){
 LaneDeparture d;
 // Starting outside, a lost line, or a discontinuous geometry jump is not a crossing.
 for(int t=0;t<400;t+=33)d.observe(0,true,-.03f,t);
 assert(d.opacity(0,400)<0);
 d.reset();for(int t=0;t<=200;t+=40)d.observe(0,true,.06f,t);
 d.observe(0,true,-.1f,240);d.observe(0,true,-.1f,400);assert(d.opacity(0,400)<0);
 d.reset();for(int t=0;t<=200;t+=40)d.observe(0,true,.06f,t);
 for(int t=240;t<600;t+=40)d.observe(0,false,0,t);
 d.observe(0,true,-.03f,600);assert(d.opacity(0,600)<0);
 // A measured inside-to-outside crossing arms only the crossed side.
 d.reset();for(int t=0;t<=200;t+=40)d.observe(0,true,.06f,t);
 d.observe(0,true,.02f,240);d.observe(0,true,-.01f,280);
 d.observe(0,true,-.02f,320);d.observe(0,true,-.03f,360);
 assert(d.opacity(0,360)>.999f && d.opacity(1,360)<0);
 assert(d.opacity(0,460)<.001f && d.opacity(0,560)>.999f);
 assert(d.opacity(0,2359)>=0 && d.opacity(0,2360)<0);
 // Remaining outside does not repeatedly trigger a new event.
 for(int t=400;t<3000;t+=40)d.observe(0,true,-.03f,t);
 assert(d.opacity(0,3000)<0);
 d.reset();assert(d.opacity(0,360)<0);
 LaneCurve p;p.top=200;p.bottom=349;p.support=40;p.slope=1;p.knots={{66.5f,349},{290,200}};
 cv::Mat normal(360,640,CV_8UC4,cv::Scalar(40,40,40,255)),lit=normal.clone(),off=normal.clone();
 LaneDisplay::draw(normal,p,{},640,360,-1,180,LaneCurve::Dashed);
 LaneDisplay::draw(lit,p,{},640,360,-1,180,LaneCurve::Dashed,-1,.48f,1);
 LaneDisplay::draw(off,p,{},640,360,-1,180,LaneCurve::Dashed,-1,.48f,0);
 int red=0,neutral=0;for(int y=200;y<280;y++)for(int x=60;x<240;x++){
  auto a=lit.at<cv::Vec4b>(y,x),b=off.at<cv::Vec4b>(y,x);
  red+=a[0]>a[1]+35;neutral+=b[0]>b[1]+35;
 }
 assert(red>100 && neutral==0);
 std::cout<<"Crossing validation, one-sided 5 Hz / 2 s pulse, expiry, reset and red panel rendering passed\n";
}
