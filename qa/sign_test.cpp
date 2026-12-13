#include "signs.h"
#include <cassert>
#include <fstream>
#include <iostream>
using namespace rv;
int main() {
    int value=-1;
    assert(signKind(47,value)==SignKind::None); // weight restriction
    assert(signKind(46,value)==SignKind::None); // height restriction
    assert(signKind(59,value)==SignKind::Speed && value==40);
    Sign speed{SignKind::Speed,70,62,.93f,{.4f,.55f,.03f,.05f}};
    vector<Detection> truck={{Rect(200,150,180,180),.9f,7}};
    assert(attachedToVehicle(speed,truck,{640,360}));
    speed.box.y=.18f;assert(!attachedToVehicle(speed,truck,{640,360}));
    SignTimeline state;
    Sign yield{SignKind::Yield,0,34,.91f,{.88f,.30f,.08f,.1f}};
    state.observe({yield},0);assert(state.visible(0).empty());
    state.observe({yield},700);assert(state.visible(700).size()==1);
    // Standing at the junction must not clear the sign merely because seconds pass.
    for(int t=1800;t<31000;t+=100)state.advance(t,0,false);
    assert(state.visible(31000).size()==1);
    // Travel through the open intersection, then regain the lane corridor.
    for(int t=31000;t<31600;t+=100)state.advance(t,.04f,false);
    state.advance(31700,.01f,true);assert(state.visible(31700).empty());
    state.reset();state.observe({speed},0);state.observe({speed},700);
    Sign end{SignKind::EndSpeed,0,70,.94f,{.8f,.3f,.1f,.1f}};
    state.observe({end},1400);state.observe({end},2100);
    for(auto& s:state.visible(2100))assert(s.kind!=SignKind::Speed);
    vector<Sign> gallery;
    for(auto k:{SignKind::Speed,SignKind::Yield,SignKind::Priority,SignKind::Stop,SignKind::NoPassing,SignKind::EndPassing,SignKind::Railway,SignKind::Pedestrian,SignKind::Crossing}){
        Sign s;s.kind=k;s.value=70;gallery.push_back(s);
    }
    cv::Mat im(156,9*116,CV_8UC4,cv::Scalar(8,15,20,255));
    for(int n=0;n<9;n++){
        auto icon=SignIcons::icon(gallery[n],96);
        for(int y=0;y<96;y++)for(int x=0;x<96;x++){
            auto p=icon.at<cv::Vec4b>(y,x);if(p[3])im.at<cv::Vec4b>(y+28,x+n*116+10)=p;
        }
    }
    std::ofstream out("qa/sign-gallery.ppm",std::ios::binary);
    out<<"P6\n"<<im.cols<<" "<<im.rows<<"\n255\n";
    for(int y=0;y<im.rows;y++)for(int x=0;x<im.cols;x++)out.write((char*)im.ptr<cv::Vec4b>(y)+x*4,3);
    std::cout<<"Sign semantics, truck-sticker rejection, confirmation and intersection lifetime tests passed\n";
}
