#include "road_damage.h"
#include <cassert>
#include <iostream>
using namespace rv;
int main(){
    cv::setNumThreads(1);RoadDamageDisplay display;
    cv::Mat gray(360,640,CV_8U),out(360,640,CV_8UC4,cv::Scalar(45,45,45,255));
    cv::randu(gray,30,160);
    RoadDamage hole{Rect(280,270,70,30),.8f,3},rough{Rect(130,250,70,40),.8f,2};
    display.advance(gray,0);display.observe({hole,rough},gray,gray,0,0);
    assert(display.draw(out,gray.size(),262144,{})==1);
    assert(display.draw(out,gray.size(),524288,{})==0);
    assert(display.draw(out,gray.size(),0,{})==0);
    cv::Mat translated;cv::Mat shift=(cv::Mat_<double>(2,3)<<1,0,3,0,1,6);
    cv::warpAffine(gray,translated,shift,gray.size());display.advance(translated,33);
    assert(display.draw(out,gray.size(),262144|524288,{})==1);
    display.advance(translated,700);assert(display.draw(out,gray.size(),262144|524288,{})==0);
    display.observe({hole},gray,gray,2000,0);assert(display.draw(out,gray.size(),262144,{})==0);
    display.reset();assert(display.draw(out,gray.size(),262144|524288,{})==0);
    // A delayed result must travel through exposure history, not lag behind.
    cv::Mat original,moving;cv::GaussianBlur(gray,original,{5,5},0);RoadDamage delayed{Rect(280,190,70,30),.8f,3};
    display.advance(original,0);
    for(int step=1;step<=8;step++){
        cv::Mat transform=(cv::Mat_<double>(2,3)<<1,0,0,0,1,12*step);
        cv::warpAffine(original,moving,transform,original.size());display.advance(moving,33*step);
    }
    display.observe({delayed},original,moving,0,264);
    out.setTo(cv::Scalar(45,45,45,255));assert(display.draw(out,gray.size(),262144,{})==1);
    // Warning center moves by 96 pixels; it must not stay at the source hole.
    assert(cv::mean(out(cv::Rect(300,286,30,30)))[0]>55 && out.at<cv::Vec4b>(204,315)[0]==45);
    display.advance(moving,700);assert(display.draw(out,gray.size(),262144,{})==0);
    display.reset();RoadDamage tentative{Rect(280,190,70,30),.5f,3};
    display.advance(original,0);display.advance(original,200);display.advance(original,400);
    display.observe({tentative},original,original,0,400);
    assert(display.draw(out,gray.size(),262144,{})==0);
    display.advance(original,600);display.advance(original,800);
    // The old icon must remain hidden, but a second delayed observation can
    // confirm the continuously tracked hole without starting from one hit again.
    assert(display.draw(out,gray.size(),262144,{})==0);
    display.observe({tentative},original,original,400,800);
    assert(display.draw(out,gray.size(),262144,{})==1);
    display.advance(original,1000);display.advance(original,1100);
    assert(display.draw(out,gray.size(),262144,{})==0);
    std::cout<<"Potholes only, excluded rough asphalt, motion, expiry, future-result rejection and reset passed\n";
}
