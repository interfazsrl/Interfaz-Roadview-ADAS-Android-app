#define ROADVIEW_STYLE_QA 1
#include "signs.h"
#include "lanes.h"
#include <cassert>
#include <iostream>
using namespace rv;
int main(){
    cv::setNumThreads(1);
    SignTimeline state;int seconds[16]={0,0,10,10,10,0,3,10,4,4,5,3,3,10,2,2};
    state.configure(65535&~(1<<int(SignKind::EndPassing)),seconds,16);
    auto confirm=[&](SignKind k,int64_t t){Sign s{k,0,-1,.9f,Rect(.8f,.3f,.04f,.05f)};state.observe({s},t);state.observe({s},t+200);};
    confirm(SignKind::NoPassing,0);confirm(SignKind::EndPassing,500);
    assert(state.visible(700).empty()); // hidden end event still clears the ban
    confirm(SignKind::Crossing,1000);state.advance(5199,0,true);assert(state.visible(5199).size()==1);
    state.advance(5200,0,true);assert(state.visible(5200).empty());
    state.reset();confirm(SignKind::NoPassing,0);
    for(int t=300;t<=2300;t+=100)state.leftMarking(true,false,LaneCurve::Dashed,false,t);
    assert(state.visible(2300).empty());
    Track oncoming;oncoming.visible=true;oncoming.label=2;oncoming.direction=-1;oncoming.box=Rect(0,0,640,360);
    assert(displayOccluders({oncoming},31|256).empty());
    assert(displayOccluders({oncoming},31|512).size()==1);
    LaneCurve a,b;a.support=b.support=30;a.top=205;b.top=215;a.bottom=b.bottom=350;
    a.knots={{90,350},{230,275},{270,205}};b.knots={{570,350},{470,275},{360,215}};
    auto beforeA=a,beforeB=b;LaneDisplay::coupleTips(a,b,360,.48f);
    assert(a.top==b.top && a.top==215);
    assert(std::abs(a.at(350)-beforeA.at(350))<.01f);
    assert(std::abs(b.at(350)-beforeB.at(350))<.01f);
    assert(std::abs((a.at(215)+b.at(215))-(beforeA.at(215)+beforeB.at(215)))<.01f);
    cv::Mat near(360,640,CV_8UC4,cv::Scalar(40,40,40,255)),far=near.clone(),crossed=near.clone();
    LaneDisplay::draw(near,a,{},640,360,-1,205,LaneCurve::Dashed,1,.48f,-1,1);
    LaneDisplay::draw(far,a,{},640,360,-1,205,LaneCurve::Dashed,1,.48f,-1,0);
    LaneDisplay::draw(crossed,a,{},640,360,-1,205,LaneCurve::Dashed,1,.48f,1,0);
    int warm=0,green=0,red=0;
    for(int y=0;y<360;y++)for(int x=0;x<640;x++){
        auto n=near.at<cv::Vec4b>(y,x),f=far.at<cv::Vec4b>(y,x),c=crossed.at<cv::Vec4b>(y,x);
        warm+=n[0]>f[0]+15 && f[1]>n[1]+15;green+=f[1]>f[0]+25;red+=c[0]>c[1]+40;
    }
    assert(warm>100 && green>100 && red>100);
    Lanes lanes;bool solid=false,dashed=false;
    for(int frame=0;frame<180;frame++){
        cv::Mat gray(360,640,CV_8UC1,cv::Scalar(65)),rgba;
        for(int side:{-1,1})for(int y=201;y<=349;y++){
            if(frame>=60 && side==-1 && y>=261 && y<=278)continue;
            int x=cvRound(320+side*(y-180)*1.5f);
            cv::line(gray,{x-3,y},{x+3,y},230);
        }
        cv::cvtColor(gray,rgba,cv::COLOR_GRAY2RGBA);lanes.draw(rgba,gray,{},frame*33,false);
        if(frame==59)solid=lanes.stableStyle(0)==LaneCurve::Solid;
        if(frame>80 && lanes.stableStyle(0)==LaneCurve::Dashed)dashed=true;
        if(frame%30==0)std::cerr<<"frame="<<frame<<" known="<<lanes.knownBoundary(0)<<" edge="<<lanes.physicalEdge(0)<<" style="<<lanes.stableStyle(0)<<"\n";
    }
    std::cout<<"style transition solid="<<solid<<" dashed="<<dashed<<std::endl;
    assert(solid && dashed);
    std::cout<<"Display filtering, shared lane tips, proximity/red crossing, sign visibility/TTL and long-gap transition passed\n";
}
