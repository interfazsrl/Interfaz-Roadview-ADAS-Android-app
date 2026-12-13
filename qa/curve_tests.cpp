#include "lanes.h"
#include <cassert>
#include <iostream>
using namespace rv;
int main() {
    cv::setNumThreads(1);
    for(int dir:{-1,1}) for(int dash:{0,1}) {
        Lanes model;
        cv::Mat gray(360,640,CV_8UC1,cv::Scalar(69)),rgba;
        auto truth=[&](int side,float y) {
            float f=(349-y)/149;
            return 320+dir*105*f*f*f+side*(247-230*f);
        };
        for(int side:{-1,1})for(int y=200;y<=349;++y){
            if(dash && side<0 && ((y>=246 && y<=261)||(y>=300 && y<=319)))continue;
            int x=cvRound(truth(side,y)),radius=cvRound(1.7+.042*(y-200));
            cv::line(gray,{x-radius,y},{x+radius,y},{230},1);
        }
        cv::cvtColor(gray,rgba,cv::COLOR_GRAY2RGBA);
        int n=0;
        for(int i=0;i<4;i++)n=model.draw(rgba,gray,{},33*i,false);
        float err=0,peak=0;int count=0;
        for(int k=0;k<2;k++){
            auto& l=model.boundary(k);
            std::cout<<"side "<<k<<" y "<<l.top<<".."<<l.bottom<<std::endl;
            for(int y=210;y<=345;y+=3)if(y>=l.top && y<=l.bottom){
                float d=std::abs(truth(2*k-1,y)-l.at(y));err+=d;peak=std::max(peak,d);count++;
            }
        }
        std::cout<<"turn="<<dir<<" dashed="<<dash<<" n="<<n<<" pts="<<count<<" MAE="<<err/std::max(1,count)<<" peak="<<peak<<std::endl;
        assert(n==2 && count>=80 && err/count<1.5 && peak<5.0);
        assert(model.boundary(0).top<=226 && model.boundary(1).top<=226);
        Track a;a.label=2;a.visible=true;a.hits=4;a.direction=1;a.id=6;
        int x=cvRound(truth(0,222));a.box={float(x-15),198,30,24};
        auto b=a;b.id=8;b.box={float(x-dir*100-15),198,30,24};
        for(int i=4;i<10;i++){a.seen=b.seen=i*33;model.draw(rgba,gray,{a,b},i*33,false);}
        assert(model.target()==6);
        gray.setTo(60);cv::line(gray,{112,274},{292,145},{220},7);
        cv::cvtColor(gray,rgba,cv::COLOR_GRAY2RGBA);
        for(int i=10;i<19;i++)n=model.draw(rgba,gray,{},i*33,false);
        assert(n==0 && model.target()<0);
    }
}
