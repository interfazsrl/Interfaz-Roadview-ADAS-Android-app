#include "signs.h"
#include "lanes.h"
#include <cassert>
#include <fstream>
#include <iostream>
using namespace rv;
int main() {
    int value=-1;
    assert(signKind(47,value)==SignKind::None); // weight restriction
    assert(signKind(46,value)==SignKind::None); // height restriction
    assert(signKind(175,value)==SignKind::None); // minimum spacing is not an overtaking ban
    assert(signKind(59,value)==SignKind::Speed && value==40);
    for(int label:{0,1,2,3})assert(signKind(label,value)==SignKind::None);
    assert(signKind(160,value)==SignKind::CurveRight);
    assert(signKind(161,value)==SignKind::CurveLeft);
    assert(signKind(23,value)==SignKind::Priority);
    assert(signKind(15,value)==SignKind::Pedestrian);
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
    auto has=[&](SignKind k,int number=-1,int64_t t=0){for(auto& s:state.visible(t))if(s.kind==k && (number<0 || number==s.value))return true;return false;};
    auto confirm=[&](SignKind k,int number,int64_t t){Sign s{k,number,-1,.95f,{.8f,.3f,.1f,.1f}};state.observe({s},t);state.observe({s},t+200);};
    state.reset();confirm(SignKind::Speed,90,0);confirm(SignKind::Speed,50,1000);
    confirm(SignKind::EndSpeed,50,2000);
    assert(has(SignKind::Speed,90,2200));assert(!has(SignKind::Speed,50,2200));
    // Repeated observations of one end marker cannot pop the history repeatedly,
    // restart its five-second lifetime, or erase the restored speed.
    for(int t=2400;t<7500;t+=200){confirm(SignKind::EndSpeed,50,t);state.advance(t+200,0,true);}
    assert(has(SignKind::Speed,90,7700));assert(!has(SignKind::EndSpeed,-1,7700));
    state.reset();confirm(SignKind::Speed,30,0);confirm(SignKind::Speed,50,1000);
    confirm(SignKind::EndSpeed,50,2000);assert(!has(SignKind::Speed,-1,2200));
    state.reset();confirm(SignKind::Speed,70,0);confirm(SignKind::EndSpeed,50,1000);
    assert(!has(SignKind::Speed,-1,1200)); // mismatched history must not invent a limit
    state.reset();confirm(SignKind::Radar,0,0);
    for(int t=400;t<10000;t+=200)confirm(SignKind::Radar,0,t);
    state.advance(10199,0,true);assert(has(SignKind::Radar,-1,10199));
    state.advance(10200,0,true);assert(!has(SignKind::Radar,-1,10200));
    confirm(SignKind::Radar,0,10300); // same still-visible panel must stay retired
    state.advance(10500,0,true);assert(!has(SignKind::Radar,-1,10500));
    state.reset();confirm(SignKind::CurveRight,0,0);
    state.advance(2199,0,true,-1);assert(has(SignKind::CurveRight,-1,2199));
    state.advance(2200,0,true,-1);assert(!has(SignKind::CurveRight,-1,2200)); // two-second unseen fallback
    state.reset();confirm(SignKind::CurveRight,0,0);
    state.advance(1100,.03f,true,1);
    for(int t=1200;t<1500;t+=100)state.advance(t,0,true,0);
    assert(has(SignKind::CurveRight,-1,1500)); // stationary is not geometric passage
    for(int t=1600;t<2600;t+=100)state.advance(t,.03f,true,0);
    assert(!has(SignKind::CurveRight,-1,2600));
    state.reset();confirm(SignKind::CurveLeft,0,0);confirm(SignKind::CurveLeft,0,1000);
    state.advance(3199,0,true,-1);assert(has(SignKind::CurveLeft,-1,3199));
    state.advance(3200,0,true,-1);assert(!has(SignKind::CurveLeft,-1,3200));
    state.reset();confirm(SignKind::CurveLeft,0,0);confirm(SignKind::CurveRight,0,500);
    assert(has(SignKind::CurveRight) && !has(SignKind::CurveLeft));
    confirm(SignKind::CurveLeft,0,1000);
    assert(has(SignKind::CurveLeft) && !has(SignKind::CurveRight));
    // Every local reminder has an expiry fallback, even when passage geometry fails.
    for(auto k:{SignKind::Stop,SignKind::Railway,SignKind::Pedestrian,SignKind::Crossing}){
        int ttl=(k==SignKind::Pedestrian || k==SignKind::Crossing)?5000:10000;
        state.reset();confirm(k,0,0);state.advance(ttl+199,0,true);
        assert(has(k,-1,ttl+199));state.advance(ttl+200,0,true);assert(!has(k,-1,ttl+200));
    }
    // Give way and priority count moving source time only, reset on re-observation.
    for(auto k:{SignKind::Yield,SignKind::Priority}){
        state.reset();Sign local{k,0,-1,.95f,{.4f,.25f,.025f,.03f}};
        state.observe({local},0);state.observe({local},200);state.advance(200,0,true);
        for(int t=300;t<=5200;t+=100)state.advance(t,.0002f,true);
        for(int t=5300;t<=10000;t+=100)state.advance(t,0,true);
        assert(has(k,-1,10000));
        state.observe({local},10000);state.observe({local},10200);state.advance(10200,0,true);
        for(int t=10300;t<20200;t+=100)state.advance(t,.0002f,true);
        assert(has(k,-1,20100));state.advance(20200,.0002f,true);assert(!has(k,-1,20200));
    }
    state.reset();confirm(SignKind::Yield,0,0);confirm(SignKind::Priority,0,0);
    state.passedCrossing(1000);assert(!has(SignKind::Yield) && !has(SignKind::Priority));
    confirm(SignKind::Priority,0,300);assert(!has(SignKind::Priority)); // stale worker result
    confirm(SignKind::Priority,0,1100);assert(!has(SignKind::Priority)); // retired old track
    confirm(SignKind::Priority,0,7000);assert(has(SignKind::Priority,-1,7200)); // genuinely new sighting
    state.reset();confirm(SignKind::Railway,0,0);state.passedRailway(1000);
    confirm(SignKind::Railway,0,500);assert(!has(SignKind::Railway));
    state.reset();
    Sign immediate{SignKind::Railway,0,28,.95f,Rect(.90f,.35f,.07f,.10f)};
    state.observe({immediate},0);state.observe({immediate},200);
    state.advance(1500,0,true); // lost at the side, but the camera is stationary
    state.advance(1600,0,true);assert(has(SignKind::Railway,-1,1600));
    for(int t=1700;t<2300;t+=100)state.advance(t,.09f,true);
    assert(!has(SignKind::Railway,-1,2300));
    state.reset();immediate.label=26; // advance warning is not the tracks
    state.observe({immediate},0);state.observe({immediate},200);
    for(int t=1500;t<3500;t+=100)state.advance(t,.09f,true);
    assert(has(SignKind::Railway,-1,3500));
    cv::Mat chevron(100,100,CV_8UC4,cv::Scalar(255,255,255,255));
    vector<vector<cv::Point>> arrow={{{15,10},{38,10},{85,50},{38,90},{15,90},{62,50}}};
    cv::fillPoly(chevron,arrow,cv::Scalar(245,15,20,255));
    Sign direction{SignKind::CurveLeft,0,161,.8f,Rect(0,0,1,1)};
    refineChevronDirection(chevron,direction);assert(direction.kind==SignKind::CurveRight && direction.label==160);
    cv::Mat repeated(100,300,CV_8UC4,cv::Scalar(255,255,255,255));
    for(int n=0;n<3;n++)chevron.copyTo(repeated(cv::Rect(n*100,0,100,100)));
    assert(refineChevronDirection(repeated,direction) && direction.kind==SignKind::CurveRight);
    cv::flip(repeated,repeated,1);
    assert(refineChevronDirection(repeated,direction) && direction.kind==SignKind::CurveLeft);
    cv::Mat ambiguous(100,100,CV_8UC4,cv::Scalar(255,255,255,255));
    cv::circle(ambiguous,{50,50},40,{245,15,20,255},8);
    assert(!refineChevronDirection(ambiguous,direction)); // a red circle is not a chevron
    cv::flip(chevron,chevron,1);refineChevronDirection(chevron,direction);
    assert(direction.kind==SignKind::CurveLeft && direction.label==161);
    direction.kind=SignKind::NoPassing;direction.label=53;
    refineChevronDirection(chevron,direction);assert(direction.kind==SignKind::NoPassing); // no new sign from color
    state.reset();
    for(int t=0;t<=5000;t+=100)state.leftMarking(true,false,LaneCurve::Solid,true,t);
    assert(!has(SignKind::NoPassing));state.leftMarking(true,false,LaneCurve::Solid,true,5100);
    assert(has(SignKind::NoPassing));
    for(int t=5200;t<7200;t+=100)state.leftMarking(true,false,LaneCurve::Dashed,false,t);
    assert(has(SignKind::NoPassing));state.leftMarking(true,false,LaneCurve::Dashed,false,7200);
    assert(!has(SignKind::NoPassing));
    for(int t=15400;t<=20500;t+=100)state.leftMarking(true,false,LaneCurve::Solid,true,t);
    assert(has(SignKind::NoPassing)); // five seconds of solid can re-arm the display
    state.reset();
    for(int t=0;t<8000;t+=100)state.leftMarking(true,true,LaneCurve::Solid,true,t);
    assert(!has(SignKind::NoPassing)); // curb / road edge
    for(int t=8000;t<16000;t+=100)state.leftMarking(true,false,LaneCurve::Solid,false,t);
    assert(!has(SignKind::NoPassing)); // no evidence of another lane
    state.reset();confirm(SignKind::NoPassing,0,0);
    for(int t=300;t<2300;t+=100)state.leftMarking(true,false,LaneCurve::Dashed,false,t);
    assert(has(SignKind::NoPassing));state.leftMarking(true,false,LaneCurve::Dashed,false,2300);
    assert(!has(SignKind::NoPassing));
    confirm(SignKind::NoPassing,0,1900);assert(!has(SignKind::NoPassing)); // late worker result
    confirm(SignKind::NoPassing,0,11000);assert(has(SignKind::NoPassing)); // newly observed sign
    confirm(SignKind::EndPassing,0,12000);assert(!has(SignKind::NoPassing));
    state.reset();
    for(int t=0;t<5000;t+=100)state.leftMarking(true,false,LaneCurve::Solid,true,t);
    state.leftMarking(false,false,LaneCurve::Unknown,true,5000);
    for(int t=5100;t<10100;t+=100)state.leftMarking(true,false,LaneCurve::Solid,true,t);
    assert(!has(SignKind::NoPassing)); // loss breaks the interval
    state.leftMarking(true,false,LaneCurve::Solid,true,9000); // reverse seek cannot count forward time
    assert(!has(SignKind::NoPassing));
    auto lane=[](float near,float mid,float far){LaneCurve p;p.support=20;p.roadScore=.9f;
        p.top=210;p.bottom=350;p.knots={{near,350},{mid,280},{far,210}};return p;};
    auto left=lane(220,280,310),right=lane(440,390,350),outer=lane(0,170,270);
    assert(Lanes::laneAcrossLeft(outer,left,right,360));
    left.curb=true;assert(!Lanes::laneAcrossLeft(outer,left,right,360));left.curb=false;
    auto shoulder=lane(200,270,305);assert(!Lanes::laneAcrossLeft(shoulder,left,right,360));
    auto curvedLeft=lane(230,300,330),curvedRight=lane(450,410,370),curvedOuter=lane(10,190,290);
    assert(Lanes::laneAcrossLeft(curvedOuter,curvedLeft,curvedRight,360));
    state.reset();confirm(SignKind::Speed,50,0);confirm(SignKind::NoPassing,0,500);
    state.advance(400000,0,true);
    assert(has(SignKind::Speed,50,400000) && has(SignKind::NoPassing,-1,400000));
    confirm(SignKind::EndAll,0,400200);
    assert(!has(SignKind::Speed) && !has(SignKind::NoPassing));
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
