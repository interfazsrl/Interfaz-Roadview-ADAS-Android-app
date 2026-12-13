#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
namespace rv {
// Side aspect and transverse motion are different observations. A broadside
// vehicle is never promoted to a longitudinal track by the front/rear model.
struct Roadside {
    int64_t last=-1,span=0;
    float distance=0,travel=0;
    bool still=false;
    void expire(int64_t now){
        if(last>=0 && now-last>165)*this={};
    }
    void measure(float x,float width,float dx,float ref,int64_t dt,int64_t now){
        expire(now);
        if(std::abs(x-.5f)<.20f || width<21 || dt<1 || dt>150){
            *this={};return;
        }
        float err=(dx-ref)/width;
        if(std::abs(err)>.034f){*this={};return;}
        last=now;distance+=err;travel+=std::abs(err);span+=dt;
        if(std::abs(distance)>.055f || travel>.16f){*this={};return;}
        if(span>=460){
            still=std::abs(distance)<.035f && travel<.12f;
            span=0;distance=travel=0;
        }
    }
};
struct Lateral {
    enum Kind { None, Side, Crossing, Still };
    Kind kind=None;
    int votes=0,exitVotes=0;
    int64_t lastGood=-1;
    float displacement=0,path=0,elapsed=0;
    int samples=0;
    void clearWindow(){displacement=path=elapsed=0;samples=0;}
    void aspect(float ratio, bool usable,bool heavy){
        if(!usable){*this={};return;}
        const float onset=heavy?1.91f:1.97f;
        if(ratio>=onset){
            exitVotes=0;votes=std::min(4,votes+1);
            if(kind==None)kind=Side;
        }else if(ratio<1.74f){
            if(++exitVotes>=2)*this={};
        }else if(kind==None)votes=0;
    }
    void expire(int64_t now){
        if(kind!=None && lastGood>=0 && now-lastGood>180){
            clearWindow();kind=Side;lastGood=-1;
        }
    }
    // Residual is measured against nearby background at contact depth.
    // No reliable background, no movement label. Integrate displacement
    // over elapsed time, independent of detector scheduling.
    void measure(float residual,float width,float centerX,int64_t dt,int64_t now){
        if(kind==None || dt<1 || dt>180 || width<10)return;
        expire(now);lastGood=now;
        const float dx=residual/std::max(22.f,width);
        displacement+=dx;path+=std::abs(dx);elapsed+=dt;++samples;
        const float travel=std::abs(displacement);
        if(votes>=2 && samples>=3 && elapsed>=85 &&
           travel>std::max(.056f,elapsed*.00025f) && travel>.70f*path){
            kind=Crossing;clearWindow();return;
        }
        if(kind==Still && travel>.035f)kind=Side;
        if(elapsed>=390 && samples>=5){
            // "Still" is a roadside hypothesis. A stopped vehicle in the
            // middle of an intersection remains an unresolved side view.
            if(std::abs(centerX-.5f)>.20f && votes>=2 && travel<.042f && path<.115f)
                kind=Still;
            else kind=Side;
            clearWindow();
        }
    }
    int mask() const {return kind==Crossing?8192:kind==Still?16384:32768;}
    const char* label() const {return kind==Crossing?"CROSSING":kind==Still?"STILL":"SIDE";}
};
} // namespace rv
