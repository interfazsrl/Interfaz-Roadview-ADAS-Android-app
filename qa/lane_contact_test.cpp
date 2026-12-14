#include "lane_contact.h"
#include "lane_display.h"
#include <cassert>
#include <iostream>
using namespace rv;
int main(){
    cv::setNumThreads(1);
    LaneCurve l,r;l.support=r.support=40;l.top=r.top=202;l.bottom=r.bottom=349;
    l.strokes=r.strokes={{349,202}};
    cv::Mat gray(360,640,CV_8U,cv::Scalar(65));
    auto left=[](float y){float d=y-202;return 302-.45f*d-.006f*d*d;};
    auto right=[](float y){float d=y-202;return 337+.90f*d+.0025f*d*d;};
    for(int y=349;y>=202;y-=2){l.knots.push_back({left(y),float(y)});r.knots.push_back({right(y),float(y)});}
    auto originalL=l,originalR=r;LaneDisplay::coupleTips(l,r,360,.48f);
    for(int y=204;y<=349;y++){
        assert(std::abs(l.at(y)-originalL.at(y))<.01);
        assert(std::abs(r.at(y)-originalR.at(y))<.01);
    }
    // Both lanes bend right, with far paint measured away from the straight
    // perspective projection. Pairing must not move either contact sideways.
    for(int y=202;y<350;y++)cv::line(gray,{cvRound(left(y))-2,y},{cvRound(left(y))+2,y},230);
    auto shifted=originalL;
    for(auto& p:shifted.knots)if(p.y<260)p.x+=4;
    float before=std::abs(shifted.at(220)-left(220));
    LaneContact::refine(shifted,gray,{},.48f);
    assert(std::abs(shifted.at(220)-left(220))<before*.4f);
    assert(std::abs(shifted.at(330)-originalL.at(330))<.01);
    assert(shifted.top>=202 && shifted.top<210);
    std::cout<<"Measured curved contacts preserved; far alignment corrected; near geometry unchanged\n";
}
